package jr.brian.commandpannel.privileged

import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import jr.brian.commandpannel.R
import java.nio.ByteBuffer
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Bitrate preset for the Replay Buffer, as a fraction of the normal Screen Record bitrate. */
enum class ReplayBitratePreset(val key: String, @StringRes val labelRes: Int, val bitRateScale: Float) {
    HIGH("high", R.string.replay_quality_high, 1.0f),
    BALANCED("balanced", R.string.replay_quality_balanced, 0.5f),
    LOW("low", R.string.replay_quality_low, 0.25f);

    companion object {
        val DEFAULT = BALANCED

        fun fromKey(key: String?): ReplayBitratePreset = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/**
 * Fixed-capacity in-memory ring of encoded audio/video packets for the Replay Buffer.
 *
 * - Packet bytes live in a logical arena of [capacityBytes] backed by direct [ByteBuffer] chunks of
 *   [chunkBytes]. A chunk is allocated only when a packet is first written into it and released once
 *   every packet in it is evicted, so resident memory follows the live data (real bitrate x
 *   (window + slack)) plus about two chunks; [capacityBytes] is only the ceiling. One released chunk
 *   is kept as a spare and reused, so a steady stream stops allocating once warmed up. A small index
 *   holds offset, size, timestamp, and flags.
 * - A packet that fits in a chunk never crosses a chunk boundary (it moves to the next chunk
 *   instead); a packet larger than a chunk starts on a chunk boundary and spans whole chunks.
 * - Packets are evicted from the head when they are older than `window + slack` relative to the
 *   newest timestamp, or when a new packet does not fit in the arena (byte cap). Writes sweep the
 *   whole logical arena before wrapping, so the byte cap only evicts when the capacity is really
 *   used up (for example after a bitrate spike), never just because the live data sits low.
 * - [slice] cuts a playable clip of the last `window`: it starts at the latest video keyframe at
 *   or before `newest - window` (so the clip is never shorter than the window when enough is
 *   buffered), falling back to the first keyframe after it, drops audio before that keyframe,
 *   and rebases every timestamp so the clip starts at 0.
 * - A [Slice.Clip] doesn't copy the clip: its packets point straight into the chunks, which the
 *   clip pins until [Slice.Clip.release]. While a chunk is pinned the ring never writes into it
 *   again: a fully evicted pinned chunk is detached (dropped from the ring, never made the spare),
 *   and a write into a pinned chunk that still holds live packets first gives the ring its own
 *   copy of that chunk (copy on write). So a save costs at most a couple of chunk copies plus the
 *   chunks evicted while it is written, not a second copy of the clip. Only packets larger than a
 *   chunk are copied, each into its own buffer.
 *
 * Thread-safe; capture never stops while a clip is written.
 * Codec config (CSD) is not stored here: encoders report it via their output `MediaFormat`.
 */
class ReplayRingBuffer(
    val capacityBytes: Int,
    @Volatile var windowUs: Long,
    private val slackUs: Long = DEFAULT_SLACK_US,
    chunkBytes: Int = DEFAULT_CHUNK_BYTES,
    /** Allocates backing memory; tests swap in one that runs out (#154). */
    private val allocate: (Int) -> ByteBuffer = ByteBuffer::allocateDirect,
) {

    companion object {
        /** Extra history kept beyond the window so a keyframe at or before the window start exists (I-frame interval is 1 s). */
        const val DEFAULT_SLACK_US = 2_000_000L

        /** Backing chunk size: small enough that unused capacity costs little, large enough that few packets move. */
        const val DEFAULT_CHUNK_BYTES = 4 * 1024 * 1024
    }

    private class Entry(
        val offset: Int,
        val size: Int,
        val ptsUs: Long,
        val flags: Int,
        val isVideo: Boolean,
        val isKeyFrame: Boolean
    )

    /** One clip packet: its bytes are [buffer] at [offset] until [size]; [buffer]'s position and limit are not used. */
    class Packet(
        val isVideo: Boolean,
        val buffer: ByteBuffer,
        val offset: Int,
        val size: Int,
        val ptsUs: Long,
        val flags: Int,
        val isKeyFrame: Boolean
    )

    enum class SliceError { EMPTY, NO_KEYFRAME }

    sealed class Slice {
        /**
         * Packets in original interleaved order. Their buffers stay valid until [release], which
         * must be called once the clip is written (extra calls are ignored).
         */
        class Clip internal constructor(
            val packets: List<Packet>,
            val durationUs: Long,
            private val onRelease: () -> Unit
        ) : Slice() {
            private val released = AtomicBoolean(false)
            val hasAudio: Boolean get() = packets.any { !it.isVideo }

            fun release() {
                if (released.compareAndSet(false, true)) onRelease()
            }
        }

        data class Failure(val error: SliceError) : Slice()
    }

    /** Effective chunk size, never larger than the arena. */
    val chunkBytes: Int = chunkBytes.coerceIn(1, capacityBytes.coerceAtLeast(1))

    private val lock = Any()
    private val chunkCount = ((capacityBytes.coerceAtLeast(0).toLong() + this.chunkBytes - 1) / this.chunkBytes).toInt()
    private val chunks = arrayOfNulls<ByteBuffer>(chunkCount)
    private val chunkRefs = IntArray(chunkCount)
    private var spareChunk: ByteBuffer? = null
    private val entries = ArrayDeque<Entry>()
    private var usedBytes: Long = 0L
    private var newestPtsUs: Long = Long.MIN_VALUE
    private var peakAllocatedBytes: Long = 0L

    /** Chunk buffers that live clips point into, with how many clips pin each (by identity). */
    private val pins = IdentityHashMap<ByteBuffer, Int>()

    /** Bytes of oversized-packet copies held by clips not yet released. */
    private var sliceCopyBytes: Long = 0L

    /**
     * Appends one encoded packet. Returns `false` (and stores nothing) when the packet alone is
     * larger than the arena. Throws [OutOfMemoryError] when a chunk can't be allocated (#154); the
     * packet is then not stored, the chunks it had taken are given back, and the ring stays usable.
     */
    fun append(
        isVideo: Boolean,
        src: ByteBuffer,
        offset: Int,
        size: Int,
        ptsUs: Long,
        flags: Int,
        isKeyFrame: Boolean
    ): Boolean {
        if (size <= 0 || size > capacityBytes) return false
        synchronized(lock) {
            var position = allocateLocked(size)
            while (position < 0) {
                evictHeadLocked()
                position = allocateLocked(size)
            }
            val source = src.duplicate()
            source.limit(offset + size)
            source.position(offset)
            var taken = 0
            try {
                forEachPiece(position, size) { chunk, chunkOffset, length ->
                    val view = acquireChunkLocked(chunk).duplicate()
                    taken++
                    view.position(chunkOffset)
                    source.limit(source.position() + length)
                    view.put(source)
                }
            } catch (e: OutOfMemoryError) {
                // Give back the chunks this packet already took, so no chunk is held for a packet that isn't stored.
                var undo = taken
                forEachPiece(position, size) { chunk, _, _ ->
                    if (undo-- > 0) releaseChunkRefLocked(chunk)
                }
                throw e
            }
            entries.addLast(Entry(position, size, ptsUs, flags, isVideo, isKeyFrame))
            usedBytes += size
            if (ptsUs > newestPtsUs) newestPtsUs = ptsUs
            val oldestAllowed = newestPtsUs - (windowUs + slackUs)
            while (entries.size > 1 && entries.first().ptsUs < oldestAllowed) {
                evictHeadLocked()
            }
            val allocated = allocatedBytesLocked()
            if (allocated > peakAllocatedBytes) peakAllocatedBytes = allocated
            return true
        }
    }

    /** Returns an arena offset where [size] bytes fit, or -1 if the head must be evicted. */
    private fun allocateLocked(size: Int): Int {
        if (entries.isEmpty()) return 0
        val head = entries.first().offset
        val last = entries.last()
        val tailEnd = place(last.offset + last.size, size)
        return if (last.offset >= head) {
            // Not wrapped: free space after the tail, then before the head
            when {
                tailEnd.toLong() + size <= capacityBytes -> tailEnd
                head >= size -> 0
                else -> -1
            }
        } else {
            // Wrapped: the only free gap is between the tail and the head
            if (tailEnd.toLong() + size <= head) tailEnd else -1
        }
    }

    /**
     * Moves [position] forward so a packet of [size] bytes does not cross a chunk boundary: to the
     * next chunk when it would, or to a chunk boundary when the packet is larger than a chunk.
     */
    private fun place(position: Int, size: Int): Int {
        val withinChunk = position % chunkBytes
        if (withinChunk == 0) return position
        val chunkEnd = minOf((position - withinChunk).toLong() + chunkBytes, capacityBytes.toLong())
        if (size > chunkBytes) return chunkEnd.toInt()
        return if (position.toLong() + size <= chunkEnd) position else chunkEnd.toInt()
    }

    private inline fun forEachPiece(position: Int, size: Int, action: (chunk: Int, chunkOffset: Int, length: Int) -> Unit) {
        var cursor = position
        var remaining = size
        while (remaining > 0) {
            val chunk = cursor / chunkBytes
            val chunkOffset = cursor - chunk * chunkBytes
            val length = minOf(remaining, chunkBytes - chunkOffset)
            action(chunk, chunkOffset, length)
            cursor += length
            remaining -= length
        }
    }

    private fun chunkLength(chunk: Int): Int =
        minOf(chunkBytes.toLong(), capacityBytes.toLong() - chunk.toLong() * chunkBytes).toInt()

    /**
     * Returns chunk [chunk]'s backing buffer for a write, allocating it (or reusing the spare) on first use, and
     * counts one more packet in it. A chunk a clip has pinned is never written: the ring switches to its own copy.
     */
    private fun acquireChunkLocked(chunk: Int): ByteBuffer {
        val existing = chunks[chunk]
        val buffer = when {
            existing == null -> newChunkLocked(chunk).also { chunks[chunk] = it }
            pins.containsKey(existing) -> {
                // Copy on write: the clip keeps the original, the ring carries on in a copy with the same live bytes.
                val copy = newChunkLocked(chunk)
                val src = existing.duplicate()
                src.clear()
                copy.duplicate().put(src)
                chunks[chunk] = copy
                copy
            }
            else -> existing
        }
        chunkRefs[chunk]++
        return buffer
    }

    private fun newChunkLocked(chunk: Int): ByteBuffer {
        // Debug builds: a script can make the next new chunk fail, even one the spare would cover (#154).
        ReplayDebugFaults.throwIfCaptureFault()
        val length = chunkLength(chunk)
        val spare = spareChunk
        // The spare is never pinned (see evictHeadLocked and release); the check keeps a clip safe regardless.
        return if (spare != null && spare.capacity() == length && !pins.containsKey(spare)) {
            spareChunk = null
            spare
        } else {
            allocate(length)
        }
    }

    private fun evictHeadLocked() {
        val removed = entries.removeFirst()
        usedBytes -= removed.size
        forEachPiece(removed.offset, removed.size) { chunk, _, _ -> releaseChunkRefLocked(chunk) }
    }

    /** Drops one packet's hold on [chunk], and the chunk itself once no packet is in it. */
    private fun releaseChunkRefLocked(chunk: Int) {
        if (--chunkRefs[chunk] == 0) {
            val released = chunks[chunk]
            chunks[chunk] = null
            // Keep one full-size chunk to reuse; drop the rest so memory shrinks after a spike. A pinned chunk is
            // only detached: the clip still reads it, and the next write to this slot gets a fresh chunk.
            if (released != null && !pins.containsKey(released)) offerSpareLocked(released)
        }
    }

    private fun offerSpareLocked(buffer: ByteBuffer) {
        if (spareChunk == null && buffer.capacity() == chunkBytes) spareChunk = buffer
    }

    private fun isInRingLocked(buffer: ByteBuffer): Boolean = chunks.any { it === buffer }

    private fun allocatedBytesLocked(): Long =
        chunks.sumOf { it?.capacity()?.toLong() ?: 0L } + (spareChunk?.capacity()?.toLong() ?: 0L)

    private fun sliceHeldBytesLocked(): Long =
        pins.keys.sumOf { if (isInRingLocked(it)) 0L else it.capacity().toLong() } + sliceCopyBytes

    /**
     * Drops the ring's packets and memory. Clips cut before keep their pinned chunks (the ring forgets them) and
     * stay valid until they are released.
     */
    fun clear() {
        synchronized(lock) {
            entries.clear()
            chunks.fill(null)
            chunkRefs.fill(0)
            spareChunk = null
            peakAllocatedBytes = 0L
            usedBytes = 0L
            newestPtsUs = Long.MIN_VALUE
        }
    }

    fun usedBytes(): Long = synchronized(lock) { usedBytes }

    /** Backing memory allocated right now: live chunks plus the spare. */
    fun allocatedBytes(): Long = synchronized(lock) { allocatedBytesLocked() }

    /** Most backing memory allocated at once since creation or the last [clear]. */
    fun peakAllocatedBytes(): Long = synchronized(lock) { peakAllocatedBytes }

    /**
     * Memory kept only for clips that aren't released yet: pinned chunks the ring has already let go of (evicted,
     * replaced by a copy on write, or cleared) plus oversized-packet copies. Copies on write the ring now uses are
     * counted in [allocatedBytes].
     */
    fun sliceHeldBytes(): Long = synchronized(lock) { sliceHeldBytesLocked() }

    /** Number of distinct chunks pinned by unreleased clips. */
    @VisibleForTesting
    internal fun pinnedChunkCount(): Int = synchronized(lock) { pins.size }

    /** Whether the ring would write into a chunk a clip still reads: the spare is pinned (must never happen). */
    @VisibleForTesting
    internal fun spareIsPinned(): Boolean = synchronized(lock) { spareChunk?.let { pins.containsKey(it) } ?: false }

    /** Arena offset and size of every buffered packet, oldest first. */
    @VisibleForTesting
    internal fun packetSpans(): List<Pair<Int, Int>> = synchronized(lock) { entries.map { it.offset to it.size } }

    fun packetCount(): Int = synchronized(lock) { entries.size }

    /** Span of buffered video, newest minus oldest video timestamp. */
    fun bufferedDurationUs(): Long = synchronized(lock) {
        val oldest = entries.firstOrNull { it.isVideo } ?: return 0L
        val newest = entries.lastOrNull { it.isVideo } ?: return 0L
        (newest.ptsUs - oldest.ptsUs).coerceAtLeast(0L)
    }

    /** How much of the window a save would cover now (#153): the buffered video span, capped at [windowUs]. */
    fun fill(): ReplayFill = ReplayFill.of(bufferedDurationUs(), windowUs)

    /**
     * Cuts a clip of the last [windowUs] without copying it: the packets point into the ring's chunks, which stay
     * pinned until [Slice.Clip.release]. The caller must release the clip once it is written, success or not.
     * Throws [OutOfMemoryError] when a packet larger than a chunk can't be copied; nothing is pinned then (#154).
     */
    fun slice(windowUs: Long = this.windowUs): Slice {
        synchronized(lock) {
            // Debug builds: a script can make the next save run out of memory here (#154). Nothing is pinned yet.
            ReplayDebugFaults.throwIfSaveFault()
            val list = entries.toList()
            val newestVideo = list.lastOrNull { it.isVideo } ?: return Slice.Failure(SliceError.EMPTY)
            val windowStart = newestVideo.ptsUs - windowUs
            var keyIndex = -1
            for (i in list.indices) {
                val e = list[i]
                if (e.isVideo && e.isKeyFrame && e.ptsUs <= windowStart) keyIndex = i
            }
            if (keyIndex < 0) {
                keyIndex = list.indexOfFirst { it.isVideo && it.isKeyFrame && it.ptsUs > windowStart }
            }
            if (keyIndex < 0) return Slice.Failure(SliceError.NO_KEYFRAME)
            val basePts = list[keyIndex].ptsUs

            val selected = list.filterIndexed { i, e ->
                if (e.isVideo) i >= keyIndex else e.ptsUs >= basePts
            }
            val packets = ArrayList<Packet>(selected.size)
            // One view per pinned chunk, shared by its packets (the muxer only reads at each packet's offset).
            val views = IdentityHashMap<ByteBuffer, ByteBuffer>()
            var copyBytes = 0L
            for (e in selected) {
                val chunk = e.offset / chunkBytes
                val chunkOffset = e.offset - chunk * chunkBytes
                val packetBuffer: ByteBuffer
                val packetOffset: Int
                if (chunkOffset + e.size <= chunkBytes) {
                    val backing = chunks[chunk]!!
                    packetBuffer = views.getOrPut(backing) { backing.duplicate() }
                    packetOffset = chunkOffset
                } else {
                    // Larger than a chunk: spans chunks, so it gets its own copy.
                    val copy = allocate(e.size)
                    forEachPiece(e.offset, e.size) { c, off, length ->
                        val src = chunks[c]!!.duplicate()
                        src.limit(off + length)
                        src.position(off)
                        copy.put(src)
                    }
                    copy.clear()
                    copyBytes += e.size
                    packetBuffer = copy
                    packetOffset = 0
                }
                packets.add(Packet(e.isVideo, packetBuffer, packetOffset, e.size, e.ptsUs - basePts, e.flags, e.isKeyFrame))
            }
            val pinned = views.keys.toList()
            for (backing in pinned) pins[backing] = (pins[backing] ?: 0) + 1
            sliceCopyBytes += copyBytes
            val duration = (selected.maxOf { it.ptsUs } - basePts).coerceAtLeast(0L)
            return Slice.Clip(packets, duration) { release(pinned, copyBytes) }
        }
    }

    private fun release(pinned: List<ByteBuffer>, copyBytes: Long) {
        synchronized(lock) {
            sliceCopyBytes -= copyBytes
            for (backing in pinned) {
                val count = pins[backing] ?: continue
                if (count > 1) {
                    pins[backing] = count - 1
                } else {
                    pins.remove(backing)
                    // A chunk the ring already let go of can be the spare again now no clip reads it.
                    if (!isInRingLocked(backing)) offerSpareLocked(backing)
                }
            }
        }
    }
}
