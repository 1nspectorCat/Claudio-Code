package app.claudiocode

import android.media.MediaPlayer
import android.os.Looper
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import java.time.Duration
import java.util.ArrayDeque

/** Audit 24.12, on the real service: a part of a reply whose sound was not heard must not vanish. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackLossTest {
    private val server = MockWebServer()
    @Volatile private var audioCode = 200
    @Volatile private var delayMs = 0L
    private lateinit var ctl: ServiceController<BridgeService>
    private val svc get() = ctl.get()

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.path!!.startsWith("/audio")) MockResponse().setResponseCode(audioCode).setBody("OggS")
                    .setHeadersDelay(delayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                else MockResponse().setResponseCode(404)
        }
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("cfg", 0).edit().clear()
            .putString("url", server.url("/").toString().trimEnd('/')).putString("token", "t")
            .putBoolean("announceProj", false).putBoolean("voiceCues", false).putBoolean("handsFree", false).commit()
        app.getSharedPreferences("bridge", 0).edit().clear().putString("lastSession", "X").putString("lastProj", "x").commit()
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(5000, 0) }
        ctl = Robolectric.buildService(BridgeService::class.java).create()
        set("answeredCurrent", true)   // no pause "reply to X first" before another session's part
    }

    @After fun stop() { ctl.destroy(); server.shutdown(); Cfg.token = ""; ShadowMediaPlayer.resetStaticState() }

    private fun field(name: String) = BridgeService::class.java.getDeclaredField(name).apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST") private fun <T> get(name: String) = field(name).get(svc) as T
    private fun set(name: String, v: Any?) = field(name).set(svc, v)
    private fun prefs() = RuntimeEnvironment.getApplication().getSharedPreferences("bridge", 0)
    private val held get() = get<ArrayDeque<JSONObject>>("heldQueue").map { it.optString("audio") }
    private val heard get() = get<Set<String>>("playedAudio")

    private fun part(n: Int = 1) = JSONObject().put("type", "voice").put("session", "Y").put("proj", "y")
        .put("audio", "/audio/y$n.ogg").put("ts", 1000L * n).put("part", n).put("parts", n).put("msgid", "m$n")

    private fun play(o: JSONObject) {
        get<ArrayDeque<JSONObject>>("playQueue").addLast(o)
        BridgeService::class.java.getDeclaredMethod("kickPlayback").apply { isAccessible = true }.invoke(svc)
    }

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 12000
        while (!ok()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20)
        }
    }

    /** "1 of 2" counts messages, not their parts; one message alone shows nothing. */
    @Test fun counterShowsHowManyMessagesWait() {
        fun p(m: String, n: Int, of: Int) = JSONObject().put("type", "voice").put("session", "Y").put("proj", "y")
            .put("audio", "/audio/$m$n.ogg").put("ts", 1000L).put("part", n).put("parts", of).put("msgid", m)
        BridgeService.running = true   // onDestroy takes it back
        fun label(): String {
            val act = Robolectric.buildActivity(MainActivity::class.java).create()
            MainActivity::class.java.getDeclaredMethod("paint").apply { isAccessible = true }.invoke(act.get())
            val v = MainActivity::class.java.getDeclaredField("playerLabel").apply { isAccessible = true }.get(act.get()) as android.widget.TextView
            return v.text.toString().also { act.destroy() }
        }
        val q = get<ArrayDeque<JSONObject>>("playQueue")
        q.addLast(p("a", 1, 2)); q.addLast(p("a", 2, 2))
        assertEquals("", svc.queueCount())
        play(p("b", 1, 1))
        until("the first message plays") { svc.isPlaying() && q.size == 2 }
        assertEquals(tr("1 из 2", "1 of 2"), svc.queueCount())
        assertTrue(label(), label().endsWith(tr("1 из 2", "1 of 2")))
        q.addLast(p("c", 1, 1))
        assertEquals(tr("1 из 3", "1 of 3"), svc.queueCount())
        svc.stopPlayback()
        assertEquals("", svc.queueCount())
        play(p("d", 1, 1))
        until("a message alone plays") { svc.isPlaying() && q.isEmpty() && get<Any?>("loading") == null }
        assertEquals("", svc.queueCount())
        q.addLast(p("e", 1, 1))
        BridgeService::class.java.getDeclaredMethod("playNext").apply { isAccessible = true }.invoke(svc)
        until("the next one plays") { svc.isPlaying() && q.isEmpty() && get<Any?>("loading") == null }
        assertEquals(tr("2 из 2", "2 of 2"), svc.queueCount())
        svc.playFrom("Y", "y", listOf("/audio/f1.ogg" to 1000L, "/audio/f2.ogg" to 1000L, "/audio/g1.ogg" to 2000L))   // "play from here": two messages
        until("the feed plays") { svc.isPlaying() && q.size == 2 && get<Any?>("loading") == null }
        assertEquals(tr("1 из 2", "1 of 2"), svc.queueCount())
    }

    @Test fun pickedPartThatDidNotDownloadWaitsAgain() {
        audioCode = 503
        get<ArrayDeque<JSONObject>>("heldQueue").addLast(part())
        svc.playHeldFor("Y")
        until("three attempts") { server.requestCount >= 3 && !get<Boolean>("playing") }
        assertEquals(listOf("/audio/y1.ogg"), held)
    }

    @Test fun sessionThatWasNotHeardDoesNotTakeTheReply() {
        audioCode = 503
        play(part())
        until("part kept") { held.isNotEmpty() }
        assertEquals("X", get<String?>("lastSession"))
        assertEquals("X", prefs().getString("lastSession", ""))
        assertEquals("x", get<String?>("lastProj"))
    }

    @Test fun stopBeforeTheFirstSoundKeepsTheReplyWhereItWas() {
        audioCode = 503
        play(part())
        svc.stopPlayback()
        assertEquals("X", get<String?>("lastSession"))
    }

    @Test fun partThePlayerCouldNotOpenIsKeptOnceAndNotForever() {
        ShadowMediaPlayer.setMediaInfoProvider { null }
        play(part())
        until("player refused") { held.isNotEmpty() || heard.isNotEmpty() }
        assertEquals(listOf("/audio/y1.ogg"), held)
        assertTrue(heard.isEmpty())
        assertEquals("X", get<String?>("lastSession"))   // nothing sounded, the reply still goes to X
        svc.playHeld()
        until("second refusal") { heard.isNotEmpty() }
        assertTrue(held.isEmpty())
    }

    @Test fun partIsHeardAtItsEndNotAtItsDownload() {
        play(part())
        until("player started") { get<MediaPlayer?>("player") != null }
        assertFalse("/audio/y1.ogg" in heard)
        assertEquals(0L, prefs().getLong("lastPlayedTs", 0L))
        assertEquals("Y", get<String?>("lastSession"))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
        assertTrue("/audio/y1.ogg" in heard)
        assertEquals(1000L, prefs().getLong("lastPlayedTs", 0L))
        assertEquals(1000L, prefs().getLong("heard_Y", 0L))
    }

    @Test fun partStoppedByTheOwnerDoesNotComeBack() {
        play(part())
        until("player started") { get<MediaPlayer?>("player") != null }
        svc.stopPlayback()
        assertTrue("/audio/y1.ogg" in heard)
    }

    @Test fun skippedMessageStaysSkippedAfterRestart() {
        get<ArrayDeque<JSONObject>>("heldQueue").addLast(part())
        svc.dropHeldFor("Y")
        ctl.destroy()
        ctl = Robolectric.buildService(BridgeService::class.java).create()
        assertTrue("Y|m1" in get<ArrayDeque<String>>("skippedMsgIds"))
    }

    /** Parts 1..3 of one message. */
    private fun message() = (1..3).map { part(it).put("parts", 3).put("msgid", "m") }

    @Test fun stoppedMessageDoesNotComeBackInParts() {
        get<ArrayDeque<JSONObject>>("playQueue").addAll(message().drop(1))
        get<ArrayDeque<JSONObject>>("playQueue").addFirst(message().first())
        BridgeService::class.java.getDeclaredMethod("kickPlayback").apply { isAccessible = true }.invoke(svc)
        until("player started") { get<MediaPlayer?>("player") != null }
        svc.stopPlayback()
        assertEquals(setOf("/audio/y1.ogg", "/audio/y2.ogg", "/audio/y3.ogg"), heard)
        assertEquals(3000L, prefs().getLong("lastPlayedTs", 0L))
    }

    @Test fun messageStoppedWhileDownloadingDoesNotComeBack() {
        delayMs = 2000
        play(part())
        svc.stopPlayback()
        assertTrue("/audio/y1.ogg" in heard)
    }

    @Test fun keptPartDoesNotWaitForItsTail() {
        audioCode = 503
        play(message().first())
        until("part kept") { held.isNotEmpty() }
        val o = get<ArrayDeque<JSONObject>>("heldQueue").first()
        assertEquals(o.getInt("part"), o.getInt("parts"))
    }

    @Test fun roundStepThatDidNotSoundIsKeptAndTheRoundGoesOn() {
        audioCode = 503
        set("roundSid", "Y")
        play(part().put("round", true))
        until("part kept") { held.isNotEmpty() }
        assertFalse(get<ArrayDeque<JSONObject>>("heldQueue").first().has("round"))
        until("round went on") { get<String?>("roundSid") == null }
    }

    @Test fun roundStepFromHistoryIsKept() {
        audioCode = 503
        set("roundSid", "Y")
        svc.playFrom("Y", "y", listOf("/audio/y1.ogg" to 1000L), keepTarget = false, round = true)
        until("part kept") { held.isNotEmpty() }
        assertFalse(get<ArrayDeque<JSONObject>>("heldQueue").first().has("sel"))
    }

    @Test fun longBacklogDoesNotPushPartsOut() {
        audioCode = 503
        for (n in 2..36) get<ArrayDeque<JSONObject>>("heldQueue").addLast(part(n))
        play(part())
        until("part kept") { "/audio/y1.ogg" in held }
    }

    @Test fun nextPartWaitsForTheOneStillDownloading() {
        delayMs = 1000
        play(part(1))
        set("playing", false)   // headphones dropped out and came back
        play(part(2))
        until("first part heard") {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); "/audio/y1.ogg" in heard
        }
        until("second part heard") {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); "/audio/y2.ogg" in heard
        }
        assertEquals(listOf("/audio/y1.ogg", "/audio/y2.ogg"), heard.toList())
    }

    @Test fun roundStepThePlayerRefusedMovesTheRoundOn() {
        ShadowMediaPlayer.setMediaInfoProvider { null }
        set("roundSid", "Y")
        play(part().put("round", true))
        until("round went on") { get<String?>("roundSid") == null }
        assertEquals(listOf("/audio/y1.ogg"), held)
    }

    @Test fun tailOfAStoppedMessageStaysSilent() {
        play(message().first())
        until("player started") { get<MediaPlayer?>("player") != null }
        svc.stopPlayback()
        BridgeService::class.java.getDeclaredMethod("handleEvent", String::class.java).apply { isAccessible = true }.invoke(svc, message()[1].toString())
        assertTrue(get<ArrayDeque<JSONObject>>("playQueue").isEmpty())
        assertFalse(get<Boolean>("playing"))
    }

    @Test fun stopWhileTheRoundStepDownloadsEndsTheRound() {
        delayMs = 2000
        set("roundSid", "Y")
        play(part().put("round", true))
        svc.stopPlayback()
        assertEquals(null, get<String?>("roundSid"))
    }

    @Test fun openingAnotherMessageKeepsTheTailOfTheInterruptedOne() {
        play(message().first())
        until("player started") { get<MediaPlayer?>("player") != null }
        svc.playFrom("X", "x", listOf("/audio/x1.ogg" to 5L))
        BridgeService::class.java.getDeclaredMethod("handleEvent", String::class.java).apply { isAccessible = true }.invoke(svc, message()[1].toString())
        assertTrue(get<ArrayDeque<JSONObject>>("playQueue").any { it.optString("session") == "Y" })
    }

    @Test fun replayThePlayerRefusedGivesTheReplyBack() {
        ShadowMediaPlayer.setMediaInfoProvider { null }
        svc.playFrom("Y", "y", listOf("/audio/y1.ogg" to 1000L, "/audio/y2.ogg" to 2000L))
        until("both refused") { !get<Boolean>("playing") && get<Any?>("loading") == null && get<ArrayDeque<JSONObject>>("playQueue").isEmpty() }
        assertEquals("X", get<String?>("lastSession"))
        assertEquals("X", prefs().getString("lastSession", ""))
    }

    /** Voice cues are off here: the text of the message is not read aloud either, so nothing was heard. */
    @Test fun replayWithTextButNoSoundGivesTheReplyBack() {
        ShadowMediaPlayer.setMediaInfoProvider { null }
        svc.playFrom("Y", "y", listOf("/audio/y1.ogg" to 1000L), "the text")
        until("refused") { !get<Boolean>("playing") && get<Any?>("loading") == null && get<ArrayDeque<JSONObject>>("playQueue").isEmpty() }
        assertEquals("X", get<String?>("lastSession"))
    }

    @Test fun replayThatSoundedTakesTheReply() {
        svc.playFrom("Y", "y", listOf("/audio/y1.ogg" to 1000L))
        until("player started") { get<MediaPlayer?>("player") != null }
        assertEquals("Y", get<String?>("lastSession"))
        assertEquals(1, get<Int>("chosenOk"))
    }

    @Test fun partTheRelayNoLongerHasIsNotOfferedAgain() {
        audioCode = 404
        play(part())
        until("gone") { server.requestCount >= 1 && !get<Boolean>("playing") && get<Any?>("loading") == null }
        assertTrue(prefs().getString("playedAudio", "")!!.contains("/audio/y1.ogg"))   // survives a restart
        val now = System.currentTimeMillis()
        set("lastEventTs", 0L)
        val hello = JSONObject().put("type", "hello").put("now", now)
            .put("recent", org.json.JSONArray().put(part().put("ts", now - 1000)).put(part(2).put("ts", now - 900)))
        BridgeService::class.java.getDeclaredMethod("handleEvent", String::class.java).apply { isAccessible = true }.invoke(svc, hello.toString())
        assertEquals(listOf("/audio/y2.ogg"), held)
    }
}
