package app.claudiocode

import android.os.Looper
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Pentest 25.12: the relay took the order, its answer was lost, the phone repeats: it must be one order. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SendOnceTest {
    private val server = MockWebServer()
    private val said = CopyOnWriteArrayList<JSONObject>()
    @Volatile private var online = false
    private lateinit var ctl: ServiceController<BridgeService>

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.startsWith("/say") -> {
                    said.add(JSONObject(request.body.readUtf8()))
                    if (online) MockResponse().setBody("{\"ok\":true}")
                    else MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                }
                online && request.getHeader("Upgrade") != null -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {})
                else -> MockResponse().setResponseCode(404)
            }
        }
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("cfg", 0).edit().clear()
            .putString("url", server.url("/").toString().trimEnd('/')).putString("token", "t")
            .putBoolean("voiceCues", false).putBoolean("handsFree", false).commit()
        app.getSharedPreferences("bridge", 0).edit().clear().putString("lastSession", "X").putString("lastProj", "x").commit()
        ctl = Robolectric.buildService(BridgeService::class.java).create()
    }

    @After fun stop() { ctl.destroy(); server.shutdown(); Cfg.token = "" }

    // the way the app calls it: only the text, everything else by default (the last bit mask says so)
    private fun send(text: String) {
        val m = BridgeService::class.java.declaredMethods.first { it.name == "send\$default" }
        m.isAccessible = true
        m.invoke(null, ctl.get(), text, 0, 0L, "", *arrayOfNulls<Any?>(m.parameterCount - 7), 0b11110, null)
    }

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 15000
        while (!ok()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200)); Thread.sleep(20)
        }
    }

    @Test fun repeatAndSavedMessageKeepTheirId() {
        send("buy it")
        until("the repeat") { said.size >= 2 }
        until("saved") { (BridgeService::class.java.getDeclaredField("unsent").apply { isAccessible = true }.get(ctl.get()) as Collection<*>).isNotEmpty() }
        val before = said.size
        online = true
        BridgeService::class.java.getDeclaredMethod("connect").apply { isAccessible = true }.invoke(ctl.get())
        until("resent when online") { said.size > before }
        val ids = said.map { it.optString("mid") }
        assertTrue("no id in $said", ids.first().matches(Regex("[A-Za-z0-9_-]{8,64}")))
        assertEquals(1, ids.toSet().size)
        val n = said.size
        send("buy it")
        until("a new order") { said.size > n }
        assertNotEquals("a new order needs its own id", ids.first(), said.last().optString("mid"))
    }

    /** Typed text: the same unsent draft sent again is a repeat; the same words typed anew are a new order. */
    @Test fun typedDraftKeepsItsIdUntilTheFieldIsCleared() {
        val act = Robolectric.buildActivity(MainActivity::class.java).create()
        fun field(n: String) = MainActivity::class.java.getDeclaredField(n).apply { isAccessible = true }
        val box = field("textEdit").get(act.get()) as android.widget.EditText
        field("feedSid").set(act.get(), "X")
        fun tap(): String {
            val before = said.size
            MainActivity::class.java.getDeclaredMethod("sendTyped").apply { isAccessible = true }.invoke(act.get())
            until("typed text sent") { said.size > before && !field("textSending").getBoolean(act.get()) }
            return said.last().getString("mid")
        }
        box.setText("pay it")
        val first = tap()
        assertEquals("the draft stayed in the field: a repeat", first, tap())
        box.setText(""); box.setText("pay it")
        assertNotEquals("typed anew: a new message", first, tap())
        act.destroy()
    }

    /** The screen is rebuilt (rotation, language) with the draft in the field: the next tap is still a repeat. */
    @Test fun typedDraftKeepsItsIdWhenTheScreenIsRebuilt() {
        fun field(n: String) = MainActivity::class.java.getDeclaredField(n).apply { isAccessible = true }
        fun tap(a: MainActivity): String {
            val before = said.size
            MainActivity::class.java.getDeclaredMethod("sendTyped").apply { isAccessible = true }.invoke(a)
            until("typed text sent") { said.size > before && !field("textSending").getBoolean(a) }
            return said.last().getString("mid")
        }
        val old = Robolectric.buildActivity(MainActivity::class.java).create()
        field("feedSid").set(old.get(), "X")
        (field("textEdit").get(old.get()) as android.widget.EditText).setText("pay it")
        val first = tap(old.get())
        val state = android.os.Bundle()
        old.saveInstanceState(state).destroy()
        val new = Robolectric.buildActivity(MainActivity::class.java).create(state)
        assertEquals("pay it", (field("textEdit").get(new.get()) as android.widget.EditText).text.toString())
        field("feedSid").set(new.get(), "X")
        assertEquals("the same draft after a rebuild: a repeat", first, tap(new.get()))
        new.destroy()
    }

    /** A message on its way is not sent yet: a restart now would lose it. */
    @Test fun messageOnItsWayCountsAsUnsent() {
        assertEquals(false, ctl.get().hasUnsentWords())
        online = true
        send("buy it")
        assertEquals("on its way", true, ctl.get().hasUnsentWords())
        until("delivered") { !ctl.get().hasUnsentWords() }
        assertEquals(1, said.size)
        online = false
        send("sell it")
        until("first try failed") { said.size >= 2 }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("waits for the repeat", true, ctl.get().hasUnsentWords())
    }

    /** The channel is removed while its message waits for the repeat: the message is dropped, nothing is left "on its way". */
    @Test fun messageToARemovedChannelIsNotOnItsWay() {
        val app = RuntimeEnvironment.getApplication()
        SessionBook.seen(app, "X", "x", System.currentTimeMillis())
        try {
            send("buy it")
            until("first try failed") { said.size >= 1 }
            SessionBook.setMuted(app, "X", true)
            until("nothing on its way") { !ctl.get().hasUnsentWords() }
            assertEquals("not sent to a removed channel", 1, said.size)
        } finally { SessionBook.setMuted(app, "X", false) }
    }
}
