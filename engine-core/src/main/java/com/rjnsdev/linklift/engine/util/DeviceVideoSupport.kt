package com.rjnsdev.linklift.engine.util

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import com.rjnsdev.linklift.engine.model.MediaFormat
import java.util.Locale

/**
 * Whether this device has a decoder for a video format.
 *
 * Sites offer qualities many phones can't show: for example, a phone whose hardware VP9 decoder is
 * 8-bit only falls back to Android's software decoder for HDR, which stops at 2048x2048. Such a
 * download is complete and correct, but no player that uses the system decoders can open it
 * (RajnishOne/linklift#119).
 *
 * The answer comes from what the decoders declare. Some handle more than they declare, so treat
 * "no" as "may not play": prefer other formats and tell the user, but don't block the download.
 */
object DeviceVideoSupport {

    /** One decoder on the device, reduced to what the check needs. */
    class Decoder(
        val mimeType: String,
        val profiles: Set<Int>,
        val supportsSize: (width: Int, height: Int) -> Boolean,
    )

    // Null when the list can't be read; everything is then treated as playable.
    private val deviceDecoders: List<Decoder>? by lazy { runCatching { readDeviceDecoders() }.getOrNull() }

    /** Returns [formats] with [MediaFormat.isPlayableOnDevice] filled in for this device. */
    fun mark(formats: List<MediaFormat>): List<MediaFormat> {
        val decoders = deviceDecoders ?: return formats
        return formats.map { it.copy(isPlayableOnDevice = canPlay(it, decoders)) }
    }

    /** True unless the codec is known and none of [decoders] declares support for the format. */
    fun canPlay(format: MediaFormat, decoders: List<Decoder>): Boolean {
        if (format.isAudioOnly) return true
        val mimeType = mimeTypeOf(format.vcodec) ?: return true
        val tenBitProfiles = TEN_BIT_PROFILES[mimeType]
        val width = format.width
        val height = format.height
        return decoders.any { decoder ->
            decoder.mimeType.equals(mimeType, ignoreCase = true) &&
                (!format.isHdr || tenBitProfiles == null || decoder.profiles.any { it in tenBitProfiles }) &&
                (width == null || height == null || decoder.supportsSize(width, height))
        }
    }

    private fun mimeTypeOf(vcodec: String?): String? =
        when (vcodec?.lowercase(Locale.ROOT)?.substringBefore('.')) {
            "avc1", "avc3", "h264" -> "video/avc"
            "hev1", "hvc1", "hevc", "h265" -> "video/hevc"
            "vp8", "vp08" -> "video/x-vnd.on2.vp8"
            "vp9", "vp09" -> "video/x-vnd.on2.vp9"
            "av1", "av01" -> "video/av01"
            else -> null
        }

    /** HDR streams are 10-bit; any of these profiles means the decoder handles that. */
    private val TEN_BIT_PROFILES = mapOf(
        "video/x-vnd.on2.vp9" to setOf(
            MediaCodecInfo.CodecProfileLevel.VP9Profile2,
            MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR,
            MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus,
        ),
        "video/hevc" to setOf(
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10,
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10,
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus,
        ),
        "video/av01" to setOf(
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10,
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10,
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus,
        ),
    )

    private fun readDeviceDecoders(): List<Decoder> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }
            .flatMap { info ->
                info.supportedTypes.filter { it.startsWith("video/", ignoreCase = true) }.mapNotNull { type ->
                    // Some vendor codecs throw when asked for their capabilities.
                    runCatching {
                        val capabilities = info.getCapabilitiesForType(type)
                        val video = capabilities.videoCapabilities
                        Decoder(
                            mimeType = type,
                            profiles = capabilities.profileLevels.map { it.profile }.toSet(),
                            supportsSize = { width, height -> video == null || video.isSizeSupported(width, height) },
                        )
                    }.getOrNull()
                }
            }
}
