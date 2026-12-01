package jr.brian.commandpannel.privileged

import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import jr.brian.commandpannel.R
import java.nio.ByteBuffer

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
 *
 * Thread-safe; [slice] copies under the lock so capture never stops while a clip is written.
 * Codec config (CSD) is not stored here: encoders report it via their output `MediaFormat`.
 */
class ReplayRingBuffer(
    val capacityBytes: Int,
    @Volatile var windowUs: Long,
    private val slackUs: Long = DEFAULT_SLACK_US,
    chunkBytes: Int = DEFAULT_CHUNK_BYTES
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

    data class Packet(
        val isVideo: Boolean,
        val offset: Int,
        val size: Int,
        val ptsUs: Long,
        val flags: Int,
        val isKeyFrame: Boolean
    )

    enum class SliceError { EMPTY, NO_KEYFRAME }

    sealed class Slice {
        /** Packets in original interleaved order; [data] holds their bytes at each packet's offset. */
        class Clip(val packets: List<Packet>, val data: ByteBuffer, val durationUs: Long) : Slice() {
            val hasAudio: Boolean get() = packets.any { !it.isVideo }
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

    /**
     * Appends one encoded packet. Returns `false` (and stores nothing) when the packet alone is
     * larger than the arena.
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
            forEachPiece(position, size) { chunk, chunkOffset, length ->
                val view = acquireChunkLocked(chunk).duplicate()
                view.position(chunkOffset)
                source.limit(source.position() + length)
                view.put(source)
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

    /** Returns chunk [chunk]'s backing buffer, allocating it (or reusing the spare) on first use, and counts one more packet in it. */
    private fun acquireChunkLocked(chunk: Int): ByteBuffer {
        val buffer = chunks[chunk] ?: run {
            val length = chunkLength(chunk)
            val spare = spareChunk
            val fresh = if (spare != null && spare.capacity() == length) {
                spareChunk = null
                spare
            } else {
                ByteBuffer.allocateDirect(length)
            }
            chunks[chunk] = fresh
            fresh
        }
        chunkRefs[chunk]++
        return buffer
    }

    private fun evictHeadLocked() {
        val removed = entries.removeFirst()
        usedBytes -= removed.size
        forEachPiece(removed.offset, removed.size) { chunk, _, _ ->
            if (--chunkRefs[chunk] == 0) {
                val released = chunks[chunk]
                chunks[chunk] = null
                // Keep one full-size chunk to reuse; drop the rest so memory shrinks after a spike.
                if (spareChunk == null && released != null && released.capacity() == chunkBytes) spareChunk = released
            }
        }
    }

    private fun allocatedBytesLocked(): Long =
        chunks.sumOf { it?.capacity()?.toLong() ?: 0L } + (spareChunk?.capacity()?.toLong() ?: 0L)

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

    fun slice(windowUs: Long = this.windowUs): Slice {
        synchronized(lock) {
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
            val total = selected.sumOf { it.size.toLong() }.toInt()
            val data = ByteBuffer.allocateDirect(total.coerceAtLeast(1))
            val packets = ArrayList<Packet>(selected.size)
            var cursor = 0
            for (e in selected) {
                data.position(cursor)
                forEachPiece(e.offset, e.size) { chunk, chunkOffset, length ->
                    val src = chunks[chunk]!!.duplicate()
                    src.limit(chunkOffset + length)
                    src.position(chunkOffset)
                    data.put(src)
                }
                packets.add(Packet(e.isVideo, cursor, e.size, e.ptsUs - basePts, e.flags, e.isKeyFrame))
                cursor += e.size
            }
            data.clear()
            val duration = (selected.maxOf { it.ptsUs } - basePts).coerceAtLeast(0L)
            return Slice.Clip(packets, data, duration)
        }
    }
}
