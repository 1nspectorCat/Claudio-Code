package app.claudiocode

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.media.MediaPlayer
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.util.DataSource
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

/** Lays out the real main screen. With SHOT_OUT set it also saves the pictures there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    private lateinit var activity: MainActivity
    private lateinit var svc: BridgeService
    private val now = System.currentTimeMillis()

    private fun field(o: Any, name: String) = o.javaClass.getDeclaredField(name).apply { isAccessible = true }
    private fun set(name: String, v: Any?) = field(svc, name).set(svc, v)
    private fun view(name: String) = field(activity, name).get(activity) as View
    private fun call(name: String, vararg a: Any?): Any? =
        MainActivity::class.java.declaredMethods.first { it.name == name && it.parameterCount == a.size }
            .apply { isAccessible = true }.invoke(activity, *a)

    @Before fun start() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("cfg", 0).edit().clear().putString("token", "demo").putString("replyTarget", "s1").commit()
        for ((i, p) in listOf("s1" to "shop-backend", "s2" to "mobile-app", "s3" to "landing-page").withIndex())
            SessionBook.seen(app, p.first, p.second, now - (i * 7L + 1) * 60_000)
        @Suppress("UNCHECKED_CAST") (field(Feed, "map").get(Feed) as MutableMap<String, *>).clear()
        Feed.userSent(app, "s1", tr("Узнай, почему у старых клиентов не проходит оплата", "Find out why checkout fails for returning customers"), false, now - 1500_000)
        activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        svc = Robolectric.buildService(BridgeService::class.java).get()
        BridgeService.instance = svc
        BridgeService.running = true
        set("wsUp", true); set("lastSession", "s1"); set("lastProj", "shop-backend")
        val text = tr("Нашёл. В корзине оставался просроченный ключ, поэтому оплата не проходила. Исправил, все 48 тестов прошли. Выкатить на пробный сервер?",
            "Found it. The cart kept an expired session token, so checkout failed for returning customers. Fixed, and all 48 tests pass. Should I deploy it to staging?")
        val evs = JSONArray().put(JSONObject().put("msgid", "m1").put("ts", now - 40_000).put("proj", "shop-backend")
            .put("part", 1).put("text", text).put("bytes", 9000))
        val msgs = call("parseHistory", JSONObject().put("events", evs).toString())
        field(activity, "feedSid").set(activity, "s1")
        call("renderFeed", call("buildRows", "s1", msgs), false, true)
        val src = DataSource.toDataSource("demo")
        ShadowMediaPlayer.addMediaInfo(src, ShadowMediaPlayer.MediaInfo(9000, 0))
        set("player", MediaPlayer().apply { setDataSource("demo"); prepare(); seekTo(2500) })
    }

    @After fun stop() { BridgeService.running = false; BridgeService.instance = null; Cfg.token = ""; Cfg.pickedSids = "" }

    private fun state(playing: Boolean = false, listening: Boolean = false, held: Boolean = false) {
        set("playing", playing); set("listening", listening); set("dictHold", held)
        set("draft", StringBuilder(if (listening || held) "yes" else ""))
    }

    private fun show(name: String) {
        call("paint")
        val root = view("rootFrame")
        val m = activity.resources.displayMetrics
        repeat(2) {
            root.measure(View.MeasureSpec.makeMeasureSpec(m.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(m.heightPixels, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, m.widthPixels, m.heightPixels)
            (view("feedScroll") as ScrollView).let { it.scrollTo(0, it.getChildAt(0).height) }
        }
        val out = System.getenv("SHOT_OUT") ?: return
        val bmp = Bitmap.createBitmap(m.widthPixels, m.heightPixels, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val file = "${if (Lang.en) "en" else "ru"}_${activity.resources.configuration.run { "$screenWidthDp-$fontScale" }}_$name.png"
        File(out, file).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun rect(v: View) = Rect(0, 0, v.width, v.height).also { (view("rootFrame") as ViewGroup).offsetDescendantRectToMyCoords(v, it) }

    /** Everything a thumb needs is on the screen, tall enough, and nothing in the row under the circle is cut off. */
    private fun fits(where: String, feed: Int = 60) {
        val dp = activity.resources.displayMetrics.density
        val root = view("rootFrame")
        assertTrue("$where: dock below the screen", rect(view("dockPause")).bottom <= root.height)
        assertTrue("$where: no room for the conversation", view("feedScroll").height >= feed * dp)
        for (n in listOf("cancelBtn", "talkBtn", "replyAllBtn", "dockPause", "muteBtn", "voiceBtn")) {
            val v = view(n)
            if (v.visibility != View.VISIBLE) continue
            val r = rect(v)
            assertTrue("$where: $n is ${v.height / dp}dp high", v.height >= 47 * dp)
            assertTrue("$where: $n leaves the screen $r", r.left >= 0 && r.right <= root.width)
            if (v is TextView) assertTrue("$where: $n text is cut", v.layout.height <= v.height && v.lineCount <= 2)
        }
        for (n in listOf("circleBig", "circleSub")) {
            val t = view(n) as TextView
            assertTrue("$where: $n leaves the circle", rect(t).top >= rect(view("circle")).top && rect(t).bottom <= rect(view("circle")).bottom)
        }
    }

    private fun insets(top: Int, bottom: Int, keyboard: Int = 0) {
        val dp = activity.resources.displayMetrics.density
        val t = WindowInsetsCompat.Type.ime()
        fun px(l: Int, b: Int) = Insets.of(0, (l * dp).toInt(), 0, (b * dp).toInt())
        ViewCompat.dispatchApplyWindowInsets(view("rootFrame"), WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.systemBars(), px(top, bottom))
            .setInsets(t, px(0, keyboard)).setVisible(t, keyboard > 0).build())
    }

    /** No word of any state label is broken in the middle. */
    private fun wordsWhole(where: String) {
        val t = view("circleBig") as TextView
        for (s in listOf("на связи", "слушаю", "выключена", "микрофон спит", "жду наушники", "ответить", "listening", "waiting for headphones")) {
            t.text = s; show("7_word")
            t.text = s
            view("rootFrame").let { r -> r.measure(View.MeasureSpec.makeMeasureSpec(r.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(r.height, View.MeasureSpec.EXACTLY)); r.layout(0, 0, r.width, r.height) }
            for (i in 0 until t.lineCount - 1) assertTrue("$where: \"$s\" is broken", s[t.layout.getLineEnd(i) - 1] == ' ')
            assertTrue("$where: \"$s\" leaves the circle", rect(t).top >= rect(view("circle")).top && rect(t).bottom <= rect(view("circle")).bottom)
        }
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi") fun landscapeKeepsTheDock() {
        insets(24, 24)
        state(); show("land_idle"); fits("landscape idle", 40)
        state(playing = true); show("land_playing"); fits("landscape playing", 0)
        state(playing = true, held = true); show("land_held"); fits("landscape, held", 0)
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi") fun keyboardKeepsTheDock() {
        insets(24, 24, 306)
        state(); show("kb_idle"); fits("keyboard idle", 100)
        state(playing = true); show("kb_playing"); fits("keyboard, playing", 60)
        insets(24, 24)
        state(playing = true); show("kb_closed"); fits("keyboard closed")
        assertEquals("player strip came back", View.VISIBLE, view("playerStrip").visibility)
    }

    @Test fun bigCircleWords() = wordsWhole("big")
    @Test @Config(qualifiers = "w360dp-h640dp-xxhdpi") fun smallCircleWords() = wordsWhole("small")
    @Test @Config(fontScale = 1.3f) fun largeFontCircleWords() = wordsWhole("large font")
    @Test @Config(qualifiers = "w891dp-h411dp-land-xxhdpi") fun tinyCircleWords() { insets(24, 24); wordsWhole("tiny") }

    @Test @Config(qualifiers = "w360dp-h800dp-xxhdpi") fun roundCounterIsVisible() {
        SessionBook.seen(activity, "s1", "a-very-long-project-name-that-never-ends", now)
        set("roundSid", "s1"); set("roundTotal", 3)
        state(playing = true, held = true); show("8_round")
        val b = view("replyAllBtn") as TextView
        assertEquals(View.VISIBLE, b.visibility)
        val shown = b.text.subSequence(0, b.layout.getLineEnd(b.lineCount - 1) - b.layout.getEllipsisCount(b.lineCount - 1))
        assertTrue("counter is cut: $shown", b.lineCount <= 2 && "/3" in shown)
        assertTrue("row leaves the screen", rect(b).right <= view("rootFrame").width && rect(view("cancelBtn")).left >= 0)
    }

    @Test fun brokenConfigDoesNotShowTheKey() {
        val cb = activity.getSystemService(android.content.ClipboardManager::class.java)
        cb.setPrimaryClip(android.content.ClipData.newPlainText("", "{\"token\":\"topsecret"))
        call("pasteConfig")
        assertTrue("no message", ShadowToast.getTextOfLatestToast() != null)
        assertTrue("the key is on the screen", "topsecret" !in ShadowToast.getTextOfLatestToast())
    }

    @Test fun micIconKnowsTheRadioIsOff() {
        state(); show("1_idle"); val on = view("muteBtn").contentDescription
        BridgeService.running = false; call("paint")
        assertTrue(view("muteBtn").contentDescription != on)
    }

    private fun allStates() {
        state(); show("1_idle"); fits("idle")
        val top = rect(view("circle")).top
        state(listening = true); show("3_listening"); fits("listening")
        assertEquals("the circle moved when cancel appeared", top, rect(view("circle")).top)
        state(playing = true); show("2_playing"); fits("playing")
        assertEquals("the circle moved when the player appeared", top, rect(view("circle")).top)
        state(playing = true, held = true); show("4_playing_held"); fits("playing, dictation held")
        state()
        call("rebuildSheet"); view("sheetOverlay").visibility = View.VISIBLE; show("5_channels")
        view("sheetOverlay").visibility = View.GONE
        view("settingsOverlay").visibility = View.VISIBLE; show("6_settings")
        view("settingsOverlay").visibility = View.GONE
        view("onboardOverlay").visibility = View.VISIBLE; show("7_setup")
    }

    @Test fun bigPhone() = allStates()

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun smallPhone() = allStates()

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi", fontScale = 1.3f) fun largeSystemFont() = allStates()

    @Test fun playingDoesNotLookLikeListening() {
        fun colour() = (view("circleBig") as TextView).currentTextColor
        state(playing = true); call("paint"); val playing = colour()
        state(listening = true); call("paint")
        assertNotEquals(playing, colour())
    }

    @Test fun longChannelNameKeepsTheIcons() {
        SessionBook.seen(activity, "s1", "a-very-long-project-name-that-never-ends", now)
        Cfg.pickedSids = "s1,s2,s3"
        state(); show("8_long_name"); fits("long name")
        assertTrue("the number of active channels is lost", (view("chipSub") as TextView).text.startsWith("3 "))
    }

    @Test fun startWithoutSetupSaysSoOnTheScreen() {
        Cfg.token = ""
        val label = tr("начать разговор", "start talking")
        fun find(v: View): View? = if (v is TextView && v.text.toString() == label) v
            else if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) } else null
        find(view("onboardOverlay"))!!.performClick()
        assertTrue(ShadowToast.getTextOfLatestToast().orEmpty().contains(tr("сначала настрой", "set up the relay first")))
    }

    // 29.12: the first picked channel was a session closed in September: it is gone from the book
    private fun radioOff(last: String?) {
        BridgeService.running = false; BridgeService.instance = null
        Cfg.replyTarget = ""; Cfg.pickedSids = "dead0000,s2"
        activity.getSharedPreferences("bridge", 0).edit().putString("lastSession", last).commit()
    }
    @Test fun beforeStartTheScreenShowsTheLastPlayedChannel() { radioOff("s2")
        Cfg.pickedSids = "dead0000,s1,s2"; assertEquals("s2", call("currentSid")) }
    @Test fun beforeStartAChannelOutsideThePickedSetIsNotShown() { radioOff("s1"); assertEquals("s2", call("currentSid")) }
    @Test fun beforeStartADeadPickedChannelIsNotShown() { radioOff(null); assertEquals("s2", call("currentSid")) }

    @Test fun typedTextFollowsTheAddresseeAtOnce() {
        field(activity, "feedSid").set(activity, "dead0000")
        call("paint")
        assertTrue((view("textEdit") as TextView).hint.toString(), "shop-backend" in (view("textEdit") as TextView).hint)
        assertEquals("s1", field(activity, "feedSid").get(activity))
    }

    @Test fun channelListKnowsThePickedOnesBeforeStart() {
        radioOff(null); call("rebuildSheet")
        val head = ((view("sheetList") as ViewGroup).getChildAt(0) as TextView).text.toString()
        assertTrue(head, "mobile-app" in head)
    }

    @Test fun unknownAddresseeIsNotCalledByAnotherName() {
        Cfg.replyTarget = "dead0000"
        assertEquals("dead0000", svc.replyTargetName())
    }

    @Test fun droppingAChannelNeverHandsTheVoiceToADeadOne() {
        Cfg.pickedSids = "dead0000,s2,s1"; Cfg.replyTarget = "s1"
        svc.togglePicked("s1")
        assertEquals("s2", Cfg.replyTarget)
    }

    @Test fun inputRowButtonsAreNotCut() {
        state(); show("input_row")
        val row = view("textEdit").parent as ViewGroup
        for (i in 0 until row.childCount) assertTrue("child $i top ${row.getChildAt(i).top}", row.getChildAt(i).top >= 0)
    }
}
