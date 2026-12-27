package io.github.jqssun.airplay

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

// "auto" follows the TV; otherwise wraps the context in the chosen language
fun Context.withAppLanguage(): Context {
    val lang = getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)[Prefs.LANGUAGE]
    if (lang == Prefs.AUTO) return this
    val cfg = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
    return createConfigurationContext(cfg)
}
