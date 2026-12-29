package io.github.jqssun.airplay

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.core.content.edit
import io.github.jqssun.airplay.phone.PhoneRemote
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class AirPlayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // first run: announce the name the owner gave the TV
        val prefs = getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(Prefs.SERVER_NAME.key)) {
            val tv = Settings.Global.getString(contentResolver, "device_name")
            if (!tv.isNullOrBlank()) prefs.edit { putString(Prefs.SERVER_NAME.key, tv) }
        }
        PhoneRemote.init(this)
    }
}
