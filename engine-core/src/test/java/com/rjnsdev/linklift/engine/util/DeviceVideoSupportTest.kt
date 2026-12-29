package com.rjnsdev.linklift.engine.util

import com.rjnsdev.linklift.engine.model.MediaFormat
import com.rjnsdev.linklift.engine.model.MediaKind
import com.rjnsdev.linklift.engine.model.QualityPreset
import com.rjnsdev.linklift.engine.model.VideoFormatPreference
import com.rjnsdev.linklift.engine.util.DeviceVideoSupport.Decoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #119: a finished download that the phone has no decoder for looks like a broken file. */
class DeviceVideoSupportTest {

    private fun video(id: String, codec: String?, width: Int?, height: Int?, ext: String, hdr: Boolean = false, tbr: Int = 1000) =
        MediaFormat(
            formatId = id, label = id, mediaUrl = "https://cdn/$id", mimeType = "video/$ext",
            kind = MediaKind.Video, ext = ext, height = height, width = width, fps = 24, abr = null,
            tbr = tbr, fileSizeBytes = tbr.toLong(), fileSizeApprox = false,
            isAudioOnly = false, isProgressive = false, isVideoOnly = true, vcodec = codec, isHdr = hdr,
        )

    private fun upTo(max: Int) = { w: Int, h: Int -> w <= max && h <= max }

    // As declared by a MediaTek phone: hardware VP9 is 8-bit only, software VP9 stops at 2048x2048.
    private val phone = listOf(
        Decoder("video/avc", setOf(1, 8), upTo(4096)),
        Decoder("video/x-vnd.on2.vp9", setOf(1), upTo(4096)),
        Decoder("video/x-vnd.on2.vp9", setOf(1, 4, 4096, 16384), upTo(2048)),
    )
    // Android 11 without a hardware VP9 decoder.
    private val softwareOnly = listOf(
        Decoder("video/avc", setOf(1, 8), upTo(4096)),
        Decoder("video/x-vnd.on2.vp9", setOf(1, 4, 4096, 16384), upTo(2048)),
    )

    private val hdr1350 = video("336", "vp9", 2560, 1350, "webm", hdr = true, tbr = 7114)
    private val sdr2024 = video("313", "vp9", 3840, 2024, "webm", tbr = 9486)
    private val hdr1012 = video("335", "vp9", 1920, 1012, "webm", hdr = true, tbr = 2366)
    private val avc1012 = video("137", "avc1", 1920, 1012, "mp4", tbr = 1735)
    private val av1Hdr = video("701", "av01", 3840, 2024, "mp4", hdr = true, tbr = 15998)

    @Test
    fun hdrAboveTheSoftwareDecoderLimitIsNotPlayable() {
        assertFalse(DeviceVideoSupport.canPlay(hdr1350, phone))
        assertTrue(DeviceVideoSupport.canPlay(hdr1012, phone))
        assertTrue(DeviceVideoSupport.canPlay(sdr2024, phone))
    }

    @Test
    fun sizeLimitAppliesToNormalVideoToo() {
        assertFalse(DeviceVideoSupport.canPlay(sdr2024, softwareOnly))
        assertTrue(DeviceVideoSupport.canPlay(avc1012, softwareOnly))
    }

    @Test
    fun codecWithoutDecoderIsNotPlayable() {
        assertFalse(DeviceVideoSupport.canPlay(av1Hdr, phone))
    }

    @Test
    fun unknownDetailsCountAsPlayable() {
        assertTrue(DeviceVideoSupport.canPlay(video("a", null, 3840, 2160, "mp4"), phone))
        assertTrue(DeviceVideoSupport.canPlay(video("b", "newcodec", 3840, 2160, "mp4"), phone))
        assertTrue(DeviceVideoSupport.canPlay(video("c", "vp9", null, null, "webm"), softwareOnly))
    }

    @Test
    fun presetsSkipWhatTheDeviceCannotPlay() {
        fun best(decoders: List<Decoder>, all: List<MediaFormat>, pref: VideoFormatPreference = VideoFormatPreference.Any) =
            chooseFormatForPreset(
                all.map { it.copy(isPlayableOnDevice = DeviceVideoSupport.canPlay(it, decoders)) },
                QualityPreset.BestQuality,
                pref,
            )?.formatId

        val all = listOf(av1Hdr, sdr2024, hdr1350, hdr1012, avc1012)
        assertEquals("313", best(phone, all))
        assertEquals("137", best(softwareOnly, all))
        // A playable HDR version beats a normal one that can't be played.
        assertEquals("335", best(softwareOnly, listOf(sdr2024, hdr1350, hdr1012)))
        // The container preference doesn't bring an unplayable format back.
        assertEquals("137", best(softwareOnly, listOf(sdr2024, avc1012), VideoFormatPreference.Webm))
        // Nothing playable: still offer the best one rather than nothing.
        assertEquals("313", best(softwareOnly, listOf(sdr2024, hdr1350)))
    }
}
