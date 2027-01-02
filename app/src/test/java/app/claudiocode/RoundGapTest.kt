package app.claudiocode

import android.os.Looper
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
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

/** Field 24.12 20:10: in a round a live answer was followed back-to-back by the next step, then repeated. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoundGapTest {
    private val server = MockWebServer()
    private val fetched = java.util.Collections.synchronizedList(ArrayList<String>())
    private lateinit var ctl: ServiceController<BridgeService>
    private val svc get() = ctl.get()

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                return when (url.encodedPath) {
                    "/history" -> {
                        val s = url.queryParameter("session")!!
                        MockResponse().setBody(JSONObject().put("events", JSONArray().put(voice(s))).toString())
                    }
                    else -> if (url.encodedPath.startsWith("/audio")) {
                        fetched.add(url.encodedPath); MockResponse().setBody("OggS")
                    } else MockResponse().setResponseCode(404)
                }
            }
        }
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("cfg", 0).edit().clear()
            .putString("url", server.url("/").toString().trimEnd('/')).putString("token", "t")
            .putString("pickedSids", "F,M,V")
            .putBoolean("announceProj", false).putBoolean("voiceCues", false).putBoolean("handsFree", false).commit()
        app.getSharedPreferences("bridge", 0).edit().clear().putString("lastSession", "X").putString("lastProj", "x").commit()
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(5000, 0) }
        ctl = Robolectric.buildService(BridgeService::class.java).create()
    }

    @After fun stop() { ctl.destroy(); server.shutdown(); Cfg.token = ""; Cfg.pickedSids = ""; ShadowMediaPlayer.resetStaticState() }

    private fun field(name: String) = BridgeService::class.java.getDeclaredField(name).apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST") private fun <T> get(name: String) = field(name).get(svc) as T
    private fun set(name: String, v: Any?) = field(name).set(svc, v)
    private fun call(name: String) = BridgeService::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(svc)
    private val speaking get() = if (get<Any?>("player") != null && get<Any?>("loading") == null && get<Boolean>("playing")) get<String?>("lastSession") else null

    private fun voice(s: String) = JSONObject().put("type", "voice").put("session", s).put("proj", s.lowercase())
        .put("audio", "/audio/$s.ogg").put("ts", 1000L).put("part", 1).put("parts", 1).put("msgid", "m$s")

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 12000
        while (!ok()) {
            assertTrue("timed out: $what; fetched=$fetched\n${LogBus.dump()}", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(20)
        }
    }
    private fun toTheEnd() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
    private fun queue(s: String) = get<ArrayDeque<JSONObject>>("playQueue").addLast(voice(s))

    /** Step F is over, V's live answer (not its step) has just sounded, nothing else is queued. */
    private fun liveAnswerInsideRound() {
        set("roundSid", "F"); set("roundStepTs", 1L); set("roundTotal", 2)
        get<ArrayDeque<String>>("roundQueue").addLast("M")
        set("answeredCurrent", true)
        queue("V"); call("kickPlayback")
        until("V sounds") { speaking == "V" }
        toTheEnd()
        assertEquals(null, get<String?>("currentSid"))
    }

    private fun idle(sec: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(sec))

    /** The silence watchdog, which onStartCommand starts on the phone. */
    private fun startWatchdog() { android.os.Handler(Looper.getMainLooper()).postDelayed(get<Runnable>("micSleepCheck"), 30000) }

    /** idleFor moves only the looper clock, the service reads the real one: age its timestamps instead. */
    private fun silence(sec: Long) {
        for (f in listOf("gapSince", "listenStartedAt")) get<Long>(f).let { if (it != 0L) set(f, it - sec * 1000) }
        idle(31)   // one watchdog tick
    }

    private fun gapBeforeM() {
        liveAnswerInsideRound()
        call("roundNext")
        until("M decided") { get<String?>("boundarySid") == "M" || "/audio/M.ogg" in fetched }
        assertEquals("M", get<String?>("boundarySid"))
    }

    @Test fun stepAfterALiveAnswerLeavesTimeToReply() {
        gapBeforeM()
        idle(60)
        assertTrue("/audio/M.ogg" !in fetched)
        svc.roundSkip()   // "next" on the screen lets M in, does not lose it
        until("M sounds") { speaking == "M" }
    }

    /** Buttons only: the microphone never rises, the round must not hang on the gap or lose the step. */
    @Test fun silentGapInARoundLetsTheStepIn() {
        gapBeforeM()
        startWatchdog()
        silence(60)
        assertTrue("/audio/M.ogg" !in fetched)
        silence(40)
        until("M sounds") { speaking == "M" }
    }

    /** Hands-free: the microphone rose, five minutes without a word. */
    @Test fun silentMicrophoneInTheGapLetsTheStepIn() {
        gapBeforeM()
        startWatchdog()
        Cfg.handsFree = true
        set("listenStartedAt", get<Long>("gapSince")); set("listening", true)
        set("lastVoiceTs", System.currentTimeMillis())   // as raising the microphone does
        set("lastPlaybackTs", 0L)
        silence(240)
        assertTrue("/audio/M.ogg" !in fetched)
        silence(70)
        until("M sounds") { speaking == "M" }
    }

    /** "Next" pressed over an open draft: the announced step waits for the dictation, it is not dropped. */
    @Test fun nextWhileDictatingKeepsTheAnnouncedStep() {
        gapBeforeM()
        get<StringBuilder>("draft").append("my answer to V"); set("listening", true)
        svc.roundSkip()
        idle(3)
        assertEquals("M", get<String?>("roundSid"))
        assertTrue("/audio/M.ogg" !in fetched)
        get<StringBuilder>("draft").setLength(0); set("listening", false)   // sent
        until("M sounds") { speaking == "M" }
    }

    @Test fun secondNextDropsTheAnnouncedStep() {
        gapBeforeM()
        get<ArrayDeque<String>>("roundQueue").addLast("V")
        set("boundaryHoldUntil", 0L)   // the first "next" is waiting for a cue to end
        svc.roundSkip()
        until("V sounds") { speaking == "V" }
        toTheEnd()
        assertTrue("fetched=$fetched", "/audio/M.ogg" !in fetched)
    }

    @Test fun oldMessageOpenedOnScreenIsNotTheStep() {
        set("answeredCurrent", true)
        svc.playFrom("M", "m", listOf("/audio/old.ogg" to 1L))
        until("the replay sounds") { get<Any?>("player") != null && get<Any?>("loading") == null && get<Boolean>("playing") }
        svc.startRound()
        toTheEnd()
        until("F sounds") { speaking == "F" }
        toTheEnd()
        svc.roundSkip()
        until("M sounds") { speaking == "M" }
        assertEquals(listOf("/audio/old.ogg", "/audio/F.ogg", "/audio/M.ogg"), fetched.toList())
    }

    @Test fun silenceAfterALiveAnswerIsNotAskedAgain() {
        liveAnswerInsideRound()
        call("roundIdle")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1100))
        until("M sounds") { speaking == "M" }
    }

    private fun replied() { set("answeredCurrent", true); call("kickPlayback") }   // what a confirmed send does

    @Test fun answerQueuedBeforeTheRoundSoundsOnceAsItsStep() {
        set("answeredCurrent", true)
        queue("V")
        svc.startRound()
        until("F sounds") { speaking == "F" }
        toTheEnd()
        replied()
        toTheEnd()
        assertEquals(listOf("/audio/F.ogg"), fetched.toList())   // V waits for its own step
        svc.roundSkip()
        until("M sounds") { speaking == "M" }
        toTheEnd()
        svc.roundSkip()
        until("V sounds") { speaking == "V" }
        toTheEnd()
        svc.roundSkip()
        assertEquals(listOf("/audio/F.ogg", "/audio/M.ogg", "/audio/V.ogg"), fetched.toList())
        assertTrue(!svc.roundActive())
    }

    @Test fun channelSpeakingAtTheStartIsTheFirstStepAndIsNotRepeated() {
        set("answeredCurrent", true)
        queue("V"); call("kickPlayback")
        until("V sounds") { speaking == "V" }
        svc.startRound()
        toTheEnd()
        for (next in listOf("F", "M")) {
            svc.roundSkip()
            until("$next sounds") { speaking == next }
            toTheEnd()
        }
        svc.roundSkip()
        assertTrue(!svc.roundActive())
        assertEquals(listOf("/audio/V.ogg", "/audio/F.ogg", "/audio/M.ogg"), fetched.toList())
    }

    @Test fun roundFromSilenceStartsWithoutAGap() {
        set("answeredCurrent", false)
        svc.startRound()
        until("F sounds") { speaking == "F" }
    }

    /** Field 31.12 15:54: an empty "send" closed the message, the radio kept recording under the closed id, the server deleted 89 s of speech. */
    @Test fun emptyResultOfTheCurrentDictationStartsANewOne() {
        set("uttId", "mybmkm5c"); set("rotateReq", false)
        event(JSONObject().put("type", "utt_empty").put("utt", "mybmkm5b"))
        assertEquals("another message's empty result leaves the current one alone", false, get<Boolean>("rotateReq"))
        event(JSONObject().put("type", "utt_empty").put("utt", "mybmkm5cr").put("orphan", true))
        assertEquals("an empty tail leaves the current one alone", false, get<Boolean>("rotateReq"))
        event(JSONObject().put("type", "utt_empty").put("utt", "mybmkm5c"))
        assertEquals("the closed id is not recorded into any more", true, get<Boolean>("rotateReq"))
    }

    private fun event(o: JSONObject) = BridgeService::class.java.getDeclaredMethod("handleEvent", String::class.java)
        .apply { isAccessible = true }.invoke(svc, o.toString())

    /** V has sounded and nothing waits behind it. */
    private fun vHeardAlone() {
        set("answeredCurrent", true)
        queue("V"); call("kickPlayback")
        until("V sounds") { speaking == "V" }
        toTheEnd()
    }

    private fun mComes() {
        queue("M"); call("kickPlayback")
        until("M decided") { get<String?>("boundarySid") == "M" || "/audio/M.ogg" in fetched }
    }

    @Test fun cancelBeforeTheNextChannelComesIsNotAskedForTwice() {
        vHeardAlone()
        val now = System.currentTimeMillis()
        set("listenStartedAt", now)
        event(JSONObject().put("type", "utt_cmd").put("utt", now.toString(36)).put("session", "V").put("cmd", JSONObject().put("cmd", "sleep")))
        idle(2)
        mComes()
        assertEquals("V was dismissed once, M must play", null, get<String?>("boundarySid"))
        assertTrue("/audio/M.ogg" in fetched)
    }

    /** A silent hands-free recording keeps its id through a reply: the id is older than the reply, the words are not. */
    @Test fun cancelUnderAnIdOpenedBeforeTheReplyStillCounts() {
        vHeardAlone()
        val id = (get<Long>("speakerStartTs") - 1000).toString(36)
        set("uttId", id); set("listenStartedAt", System.currentTimeMillis())
        event(JSONObject().put("type", "utt_cmd").put("utt", id).put("session", "V").put("cmd", JSONObject().put("cmd", "sleep")))
        idle(2)
        mComes()
        assertEquals("V was dismissed once, M must play", null, get<String?>("boundarySid"))
    }

    @Test fun lateCancelOfAnOlderDictationDoesNotDismissTheChannelHeardAfterIt() {
        vHeardAlone()
        val before = get<Long>("speakerStartTs") - 1000   // he spoke before V sounded, the mic has risen again since
        set("listenStartedAt", System.currentTimeMillis())
        event(JSONObject().put("type", "utt_cmd").put("utt", before.toString(36)).put("session", "V").put("cmd", JSONObject().put("cmd", "sleep")))
        idle(2)
        mComes()
        assertEquals("M", get<String?>("boundarySid"))
    }

    @Test fun withoutCancelTheNextChannelStillWaitsForTheReply() {
        vHeardAlone()
        mComes()
        assertEquals("M", get<String?>("boundarySid"))
    }
}
