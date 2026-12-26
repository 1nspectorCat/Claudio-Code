package app.claudiocode

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Audit 24.12: three ways a message was lost or went to the wrong session without a word. */
class DeliveryTest {
    private val server = MockWebServer()
    private val http = OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS).build()
    private val retries = CopyOnWriteArrayList<String>()
    private val lost = CopyOnWriteArrayList<String>()

    @After fun stop() { server.shutdown() }

    private fun post() {
        val req = Request.Builder().url(server.url("/utt?utt=u1&seq=0"))
            .post(ByteArray(8).toRequestBody("audio/wav".toMediaType())).build()
        Delivery.postSeg(http, req, { _, run -> Thread { Thread.sleep(50); run() }.start() }, { retries.add(it) }, { lost.add(it) })
    }

    private fun settle(requests: Int) {
        val end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end && (server.requestCount < requests || retries.isEmpty() && lost.isEmpty())) Thread.sleep(20)
        Thread.sleep(300)
    }

    @Test fun segmentTheRelayFailedOnIsSentAgain() {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"ok\":true}"))
        post(); settle(2)
        assertEquals(2, server.requestCount)
        assertEquals(1, retries.size)
        assertTrue(lost.isEmpty())
    }

    @Test fun segmentTheRelayRefusedIsReportedLostAndNotRepeated() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("bad token"))
        post(); settle(1)
        assertEquals(1, server.requestCount)
        assertEquals(listOf("HTTP 401"), lost.toList())
    }

    @Test fun segmentThatFailsTwiceIsReportedLost() {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))
        post(); settle(2)
        assertEquals(2, server.requestCount)
        assertEquals(listOf("HTTP 503"), lost.toList())
    }

    @Test fun segmentIsNotRepeatedWhenTheRelayTookIt() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"ok\":true}"))
        post()
        val end = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < end && server.requestCount < 1) Thread.sleep(20)
        Thread.sleep(400)
        assertEquals(1, server.requestCount)
        assertTrue(retries.isEmpty() && lost.isEmpty())
    }

    @Test fun droppedConnectionStillGetsOneRepeat() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setResponseCode(200))
        post(); settle(2)
        assertEquals(1, retries.size)
        assertTrue(lost.isEmpty())
    }

    @Test fun catchUpStartsBelowWhatIsStillWaiting() {
        // played up to 500; 300 arrived earlier and still waits (queued or its download failed)
        assertEquals(299L, Delivery.floor(500L, listOf(300L, 900L)))
    }

    @Test fun catchUpNeverRunsAheadOfWhatWasPlayed() {
        assertEquals(500L, Delivery.floor(500L, emptyList()))
        assertEquals(500L, Delivery.floor(500L, listOf(0L, 700L)))
    }

    @Test fun repeatGoesToTheSessionItWasMeantFor() {
        assertEquals("aaa", Delivery.retryTarget("aaa", "bbb"))
        assertEquals("bbb", Delivery.retryTarget("", "bbb"))
    }

    @Test fun audioDownloadIsRetriedExceptWhenTheFileIsGone() {
        assertTrue(Delivery.audioRetry(0, 0))
        assertTrue(Delivery.audioRetry(503, 2))
        assertFalse(Delivery.audioRetry(404, 0))
        assertFalse(Delivery.audioRetry(0, 3))
    }
}
