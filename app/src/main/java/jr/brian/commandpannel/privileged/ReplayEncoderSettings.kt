package jr.brian.commandpannel.privileged

import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecInfo.EncoderCapabilities

/**
 * Pure choices for the Replay Buffer's H.264 encoder (#150): rate control mode, profile and level.
 * [ReplayCaptureEngine] reads the codec's capabilities and applies these.
 */
internal object ReplayEncoderSettings {

    /** An H.264 level: its [CodecProfileLevel] constant, display name and limits (H.264 spec, Table A-1). */
    data class AvcLevel(val constant: Int, val name: String, val maxMbPerSecond: Long, val maxFrameMbs: Int, val maxKbps: Int)

    /** Levels from 3 up (every replay frame is at least 720p-ish), lowest first. [AvcLevel.maxKbps] is Baseline/Main. */
    val AVC_LEVELS = listOf(
        AvcLevel(CodecProfileLevel.AVCLevel3, "3.0", 40_500, 1_620, 10_000),
        AvcLevel(CodecProfileLevel.AVCLevel31, "3.1", 108_000, 3_600, 14_000),
        AvcLevel(CodecProfileLevel.AVCLevel32, "3.2", 216_000, 5_120, 20_000),
        AvcLevel(CodecProfileLevel.AVCLevel4, "4.0", 245_760, 8_192, 20_000),
        AvcLevel(CodecProfileLevel.AVCLevel41, "4.1", 245_760, 8_192, 50_000),
        AvcLevel(CodecProfileLevel.AVCLevel42, "4.2", 522_240, 8_704, 50_000),
        AvcLevel(CodecProfileLevel.AVCLevel5, "5.0", 589_824, 22_080, 135_000),
        AvcLevel(CodecProfileLevel.AVCLevel51, "5.1", 983_040, 36_864, 240_000),
        AvcLevel(CodecProfileLevel.AVCLevel52, "5.2", 2_073_600, 36_864, 240_000),
    )

    /** High profile allows 1.25x the Baseline/Main bitrate at each level. */
    private const val HIGH_BITRATE_FACTOR = 1.25

    /** The lowest level a High profile stream of [width] x [height] at [fps] and [bitRate] bps fits, or null if none. */
    fun avcHighLevelFor(width: Int, height: Int, fps: Int, bitRate: Int): AvcLevel? {
        val wMbs = (width + 15) / 16
        val hMbs = (height + 15) / 16
        val frameMbs = wMbs * hMbs
        val mbPerSecond = frameMbs.toLong() * fps.coerceAtLeast(1)
        return AVC_LEVELS.firstOrNull { level ->
            frameMbs <= level.maxFrameMbs &&
                // Neither side may exceed sqrt(8 * MaxFS) macroblocks.
                wMbs.toLong() * wMbs <= 8L * level.maxFrameMbs &&
                hMbs.toLong() * hMbs <= 8L * level.maxFrameMbs &&
                mbPerSecond <= level.maxMbPerSecond &&
                bitRate <= level.maxKbps * 1000L * HIGH_BITRATE_FACTOR
        }
    }

    /**
     * The High profile level to ask for, or null to leave the codec's default profile and level: when the stream fits
     * no level, or the codec doesn't advertise High at that level or above. [advertised] is the codec's
     * (profile, max level) pairs, as in `CodecCapabilities.profileLevels`.
     */
    fun pickAvcHighLevel(advertised: List<Pair<Int, Int>>, width: Int, height: Int, fps: Int, bitRate: Int): AvcLevel? {
        val needed = avcHighLevelFor(width, height, fps, bitRate) ?: return null
        // Level constants are increasing bit flags, so a higher level compares greater.
        val supported = advertised.any { (profile, maxLevel) ->
            profile == CodecProfileLevel.AVCProfileHigh && maxLevel >= needed.constant
        }
        return needed.takeIf { supported }
    }

    /** CBR when the encoder has it (so clips really reach the target bitrate), else VBR, else null (codec default). */
    fun pickBitrateMode(cbrSupported: Boolean, vbrSupported: Boolean): Int? = when {
        cbrSupported -> EncoderCapabilities.BITRATE_MODE_CBR
        vbrSupported -> EncoderCapabilities.BITRATE_MODE_VBR
        else -> null
    }

    fun bitrateModeName(mode: Int?): String = when (mode) {
        EncoderCapabilities.BITRATE_MODE_CBR -> "CBR"
        EncoderCapabilities.BITRATE_MODE_VBR -> "VBR"
        EncoderCapabilities.BITRATE_MODE_CQ -> "CQ"
        null -> "default"
        else -> "mode$mode"
    }
}
