package com.rjnsdev.linklift.engine.download

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

/**
 * GoogleVideo downloads use `range=` query chunks. When the URL has no `clen`, the expected size
 * comes from extractor metadata (yt-dlp `filesize_approx`), which can be larger than the real
 * file. The downloader then asked for a range past the end and GoogleVideo answered HTTP 400
 * ("Download chunk failed: HTTP 400", e.g. itag 18 of "Me at the zoo").
 */
class GoogleVideoChunkedDownloadTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val requestedRanges = mutableListOf<String>()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** Serves [content] like GoogleVideo: 200 + exact bytes for `range=a-b`, 400 past the end. */
    private fun serveLikeGoogleVideo(content: ByteArray) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.requestUrl?.queryParameter("range")
                    ?: return MockResponse().setResponseCode(400)
                synchronized(requestedRanges) { requestedRanges += range }
                val (start, end) = range.split('-').map { it.toLong() }
                if (start >= content.size) return MockResponse().setResponseCode(400)
                val last = minOf(end, content.size - 1L)
                val slice = content.copyOfRange(start.toInt(), (last + 1).toInt())
                return MockResponse().setResponseCode(200).setBody(Buffer().write(slice))
            }
        }
    }

    private fun googleVideoUrl(extraQuery: String = ""): String =
        server.url("/videoplayback?host=r1---sn-test.googlevideo.com&itag=18$extraQuery").toString()

    private fun download(url: String, expectedSize: Long?): ByteArray = runBlocking {
        val target = tmp.newFile("video.mp4").apply { delete() }
        MediaDownloader(OkHttpClient()).download(url, emptyMap(), target, expectedSize) { _, _ -> }
        target.readBytes()
    }

    @Test(timeout = 20_000)
    fun overestimatedSizeStopsAtTheRealEndOfFile() {
        val content = Random(1).nextBytes(629_172)
        serveLikeGoogleVideo(content)

        val downloaded = download(googleVideoUrl(), expectedSize = 635_110L)

        assertArrayEquals(content, downloaded)
        assertEquals("one chunk, no request past the end", listOf("0-635109"), requestedRanges)
    }

    @Test(timeout = 30_000)
    fun overestimatedSizeAcrossSeveralChunks() {
        val content = Random(2).nextBytes(10 * 1024 * 1024 + 4_321)
        serveLikeGoogleVideo(content)

        val downloaded = download(googleVideoUrl(), expectedSize = content.size + 50_000L)

        assertArrayEquals(content, downloaded)
        assertEquals(2, requestedRanges.size)
    }

    @Test(timeout = 20_000)
    fun unknownSizeStillDownloadsUntilTheShortChunk() {
        val content = Random(3).nextBytes(123_456)
        serveLikeGoogleVideo(content)

        val downloaded = download(googleVideoUrl(), expectedSize = null)

        assertArrayEquals(content, downloaded)
        assertTrue(requestedRanges.none { it.startsWith("123456-") })
    }

    @Test(timeout = 20_000)
    fun exactClenIsUsed() {
        val content = Random(4).nextBytes(200_000)
        serveLikeGoogleVideo(content)

        val downloaded = download(googleVideoUrl("&clen=${content.size}"), expectedSize = 999_999L)

        assertArrayEquals(content, downloaded)
        assertEquals(listOf("0-199999"), requestedRanges)
    }
}
