package app.claudiocode

import android.content.Context
import java.util.Locale

// Every string sits at its place of use as a pair tr("рус", "eng"). The language covers the
// interface, speech recognition, spoken cues and voice commands. personal and hubtest start in
// Russian, store starts in English; the user can change it in the settings. Phrases that serve
// as keys (cue cache, startsWith) use the same pairs, so a running service has to be restarted
// after a change.
object Lang {
    @Volatile var en: Boolean = BuildConfig.FLAVOR == "store"
        private set
    val locale: Locale get() = if (en) Locale.ENGLISH else Locale("ru")
    val ttsLocale: Locale get() = if (en) Locale.US else Locale("ru", "RU")
    val recognizerTag: String get() = if (en) "en-US" else "ru-RU"

    fun load(ctx: Context) {
        val byDefault = if (BuildConfig.FLAVOR == "store") "en" else "ru"
        en = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("lang", byDefault) == "en"
    }

    fun choose(ctx: Context, english: Boolean) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString("lang", if (english) "en" else "ru").apply()
        // A cue of a bare project name has the same text, hence the same file, in both languages.
        ctx.cacheDir.listFiles { f -> f.name.startsWith("cue_") }?.forEach { it.delete() }
        en = english
    }
}

fun tr(ru: String, en: String): String = if (Lang.en) en else ru
