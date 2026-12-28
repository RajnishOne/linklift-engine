package com.rjnsdev.linklift.engine.util

import com.rjnsdev.linklift.engine.model.MediaFormat
import com.rjnsdev.linklift.engine.model.MediaKind
import com.rjnsdev.linklift.engine.model.QualityPreset
import com.rjnsdev.linklift.engine.model.VideoFormatPreference
import org.junit.Assert.assertEquals
import org.junit.Test

/** #119: HDR is a separate option and is never chosen for the user over a normal version. */
class HdrFormatChoiceTest {

    private fun video(id: String, height: Int, ext: String, tbr: Int, hdr: Boolean, size: Long) = MediaFormat(
        formatId = id, label = id, mediaUrl = "https://cdn/$id", mimeType = "video/$ext",
        kind = MediaKind.Video, ext = ext, height = height, width = null, fps = null, abr = null,
        tbr = tbr, fileSizeBytes = size, fileSizeApprox = false,
        isAudioOnly = false, isProgressive = false, isVideoOnly = true, isHdr = hdr,
    )

    // The reporter's video (sizes from YouTube): 4048p exists only in HDR.
    private val formats = listOf(
        video("702", 4048, "mp4", 32639, hdr = true, size = 781_067_477),
        video("313", 2024, "webm", 9486, hdr = false, size = 227_002_531),
        video("337", 2024, "webm", 17863, hdr = true, size = 427_472_553),
        video("137", 1012, "mp4", 1734, hdr = false, size = 41_513_029),
        video("699", 1012, "mp4", 2717, hdr = true, size = 65_024_018),
    )

    @Test
    fun presetsPickTheNormalVersion() {
        assertEquals("313", chooseFormatForPreset(formats, QualityPreset.BestQuality)?.formatId)
        assertEquals("137", chooseFormatForPreset(formats, QualityPreset.Res1080p)?.formatId)
        assertEquals("137", chooseFormatForPreset(formats, QualityPreset.SmallestFile)?.formatId)
        assertEquals(
            "137",
            chooseFormatForPreset(formats, QualityPreset.BestQuality, videoPref = VideoFormatPreference.Mp4)?.formatId,
        )
    }

    @Test
    fun hdrIsUsedWhenThereIsNothingElse() {
        val hdrOnly = formats.filter { it.isHdr }
        assertEquals("702", chooseFormatForPreset(hdrOnly, QualityPreset.BestQuality)?.formatId)
        assertEquals("699", chooseFormatForPreset(hdrOnly, QualityPreset.Res1080p)?.formatId)
    }

    @Test
    fun retryKeepsAnHdrPick() {
        assertEquals("699", chooseFormatForRetry(formats, previousFormatId = "699", previousHeight = 1012)?.formatId)
        // Gone: the normal version at that resolution.
        assertEquals("137", chooseFormatForRetry(formats, previousFormatId = "335", previousHeight = 1012)?.formatId)
    }
}
