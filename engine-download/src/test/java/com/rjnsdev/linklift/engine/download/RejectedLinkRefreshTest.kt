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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

/** YouTube sometimes hands out links that its servers reject with HTTP 403: a new link is needed. */
class RejectedLinkRefreshTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val requests = mutableListOf<String>()
    private val refreshed = mutableListOf<String>()

    /** Link name (`sig`) to the content it serves and how many chunks it serves before a 403. */
    private val links = mutableMapOf<String, Pair<ByteArray, Int>>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val sig = url.queryParameter("sig")!!
                val range = url.queryParameter("range")!!
                val (content, allowed) = links.getValue(sig)
                val served = requests.count { it.startsWith("$sig ") }
                requests += "$sig $range"
                if (served >= allowed) return MockResponse().setResponseCode(403)
                val (start, end) = range.split('-').map { it.toLong() }
                val last = minOf(end, content.size - 1L)
                return MockResponse().setBody(Buffer().write(content.copyOfRange(start.toInt(), (last + 1).toInt())))
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun link(sig: String, content: ByteArray, chunksBefore403: Int = Int.MAX_VALUE, lmt: Int = 1): String {
        links[sig] = content to chunksBefore403
        return server.url(
            "/videoplayback?host=r1---sn-test.googlevideo.com&itag=313&clen=${content.size}&lmt=$lmt&sig=$sig",
        ).toString()
    }

    private fun download(url: String, vararg fresh: String?): File {
        val target = tmp.newFile().apply { delete() }
        val next = fresh.iterator()
        runBlocking {
            MediaDownloader(OkHttpClient()).download(
                url, emptyMap(), target,
                refreshSource = { rejected ->
                    refreshed += rejected
                    next.next()?.let { MediaSource(it) }
                },
            ) { _, _ -> }
        }
        return target
    }

    @Test(timeout = 20_000)
    fun rejectedLinkIsReplaced() {
        val content = Random(1).nextBytes(50_000)
        val bad = link("bad", content, chunksBefore403 = 0)

        assertArrayEquals(content, download(bad, link("good", content)).readBytes())
        assertEquals("Told which link failed, once", listOf(bad), refreshed)
    }

    @Test(timeout = 30_000)
    fun sameFileContinuesFromThePartialDownload() {
        val content = Random(2).nextBytes(CHUNK + 1_000)
        val expiring = link("old", content, chunksBefore403 = 1)

        assertArrayEquals(content, download(expiring, link("new", content)).readBytes())
        assertEquals("Only the missing part", listOf("new $CHUNK-${CHUNK + 999}"), requests.filter { it.startsWith("new") })
    }

    @Test(timeout = 30_000)
    fun differentFileStartsOver() {
        val expiring = link("old", Random(3).nextBytes(CHUNK + 1_000), chunksBefore403 = 1)
        val other = Random(4).nextBytes(CHUNK + 1_000)

        assertArrayEquals(other, download(expiring, link("new", other, lmt = 2)).readBytes())
    }

    @Test(timeout = 20_000)
    fun givesUpAfterAFewRejectedLinks() {
        val content = ByteArray(10)
        val bad = List(5) { link("bad$it", content, chunksBefore403 = 0) }
        try {
            download(bad[0], *bad.drop(1).toTypedArray())
            fail("Expected HTTP 403")
        } catch (error: HttpStatusException) {
            assertEquals(403, error.code)
        }
        assertEquals(3, refreshed.size)
    }

    @Test(timeout = 20_000)
    fun originalErrorIsKeptWhenNoNewLinkIsAvailable() {
        try {
            download(link("bad", ByteArray(10), chunksBefore403 = 0), null)
            fail("Expected HTTP 403")
        } catch (error: HttpStatusException) {
            assertTrue(error.message!!.contains("HTTP 403"))
        }
    }

    @Test
    fun unknownDetailsNeverCountAsTheSameFile() {
        val url = "https://r1.googlevideo.com/videoplayback?itag=18&lmt=1"
        assertFalse(MediaDownloader.isSameGoogleVideoFile(url, url))
        assertTrue(MediaDownloader.isSameGoogleVideoFile("$url&clen=5&sig=a", "$url&clen=5&sig=b"))
    }

    private companion object {
        const val CHUNK = 10 * 1024 * 1024
    }
}
