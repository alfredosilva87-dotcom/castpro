import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.library.LibraryState
import io.github.jqssun.airplay.library.Trouble
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/*
 * The whole way from the folder on the computer to the screen, with the remote's keys. Needs the
 * helper running with CASTPRO_CODE=123456 and CASTPRO_FOLDER set to the sample videos.
 */
@RunWith(AndroidJUnit4::class)
class LibraryTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private fun until(what: String, ms: Long = 12_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!main(ok)) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(50) }
    }
    private fun <T> main(f: () -> T): T { var r: Result<T>? = null; inst.runOnMainSync { r = runCatching(f) }; return r!!.getOrThrow() }
    private fun key(vararg k: Int) = k.forEach { inst.sendKeyDownUpSync(it); Thread.sleep(250) }
    private fun shot(name: String) = inst.uiAutomation.takeScreenshot()?.let { b ->
        File(ctx.getExternalFilesDir(null), "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // -e outage 1: whoever runs this closes the helper at "close now" and opens it at "open now"
    @Test fun comesBackAfterAnOutage() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("outage") != null)
        val lib = main { io.github.jqssun.airplay.library.Library(ctx, { "123456" }, { (InstrumentationRegistry.getArguments().getString("host") ?: "10.0.2.2:47100") }) }
        main { kotlinx.coroutines.runBlocking { lib.refresh() } }
        assertEquals(LibraryState.READY, lib.view.value.state)
        android.util.Log.i("Outage", "close now"); Thread.sleep(4000)
        main { lib.play(lib.view.value.videos[0]) }
        until("says so", 40_000) { lib.playback.value?.trouble == Trouble.CONNECTION }
        android.util.Log.i("Outage", "open now"); Thread.sleep(4000)
        main { lib.toggle() }
        until("plays") { lib.player!!.isPlaying }
        assertNull(main { lib.playback.value!!.trouble })
        main { lib.stop() }
    }

    @Test fun browseAndWatch() {
        val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs.edit().putString("captions_code", "").putString("captions_host", (InstrumentationRegistry.getArguments().getString("host") ?: "10.0.2.2:47100")).commit()
        ctx.getSharedPreferences("library", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("player", Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "videos.json").delete()
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        var act: MainActivity? = null
        until("app on screen") {
            act = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull(); act != null
        }
        val lib = ViewModelProvider(act!!)[MainViewModel::class.java].library
        val playing = { lib.playback.value?.video?.title }
        Thread.sleep(1500)

        // the code, typed with the remote: wrong first
        key(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        until("asks for the code") { lib.view.value.state == LibraryState.NO_CODE }
        Thread.sleep(500); key(KeyEvent.KEYCODE_DPAD_RIGHT); shot("1-codigo")
        repeat(6) { key(KeyEvent.KEYCODE_DPAD_CENTER) }
        until("wrong code noticed") { lib.view.value.state == LibraryState.WRONG_CODE }
        prefs.edit().putString("captions_code", "123456").commit()
        until("list") { lib.view.value.state == LibraryState.READY && !lib.view.value.offline }
        assertEquals(listOf("Episódio 1", "Episódio 2", "Episódio 10", "em pé", "praia 2025", "quebrado"), main { lib.view.value.videos.map { it.title } })
        Thread.sleep(3500)
        key(KeyEvent.KEYCODE_DPAD_RIGHT); Thread.sleep(500); shot("2-capas")

        // the episodes are one title in order, the others are films
        assertEquals(listOf("Série Teste" to 3, "em pé" to 1, "praia 2025" to 1, "quebrado" to 1), main { lib.view.value.titles.map { it.name to it.episodes.size } })

        // play, subtitles, jump, pause
        main { lib.play(lib.view.value.videos[0]) }
        until("first plays") { lib.player?.isPlaying == true }
        Thread.sleep(2000); shot("3-player")
        assertTrue("subtitle shown", main { lib.player!!.currentCues.cues.any { it.text.toString().contains("ação") } })
        // the panel: while it is open the keys are its own
        key(KeyEvent.KEYCODE_DPAD_DOWN); Thread.sleep(600); shot("3-painel")
        repeat(6) { key(KeyEvent.KEYCODE_DPAD_UP) }; key(KeyEvent.KEYCODE_DPAD_CENTER); Thread.sleep(500)
        assertTrue("subtitles off", main { lib.player!!.currentCues.cues.isEmpty() && lib.subs.value == "off" })
        assertTrue("still playing", main { lib.player!!.isPlaying })
        key(KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BACK)
        assertTrue("back closes only the panel", main { lib.playback.value != null })
        main { lib.setSubs(lib.texts()[0]) }
        key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); until("paused") { !lib.player!!.isPlaying }
        key(KeyEvent.KEYCODE_DPAD_RIGHT); Thread.sleep(900)
        assertTrue("jumped", main { lib.player!!.currentPosition } >= 10_000)
        key(KeyEvent.KEYCODE_DPAD_LEFT); Thread.sleep(900)
        assertTrue("jumped back", main { lib.player!!.currentPosition } < 3_000)
        key(KeyEvent.KEYCODE_DPAD_CENTER); until("goes on") { lib.player!!.isPlaying }

        // to the next by key (mkv), and to the one after by itself
        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        until("second plays") { playing() == "Episódio 2" && lib.player!!.isPlaying }
        until("third by itself", 20_000) { playing() == "Episódio 10" && lib.player!!.isPlaying }
        key(KeyEvent.KEYCODE_MEDIA_REWIND); until("back to the second") { playing() == "Episódio 2" }
        assertTrue("a finished video starts over", main { lib.player!!.currentPosition } < 3_000)
        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); until("third") { playing() == "Episódio 10" && lib.player!!.isPlaying }
        until("page back after the last one", 20_000) { lib.playback.value == null }

        // left half way: comes back at the same place
        val beach = main { lib.view.value.videos.first { it.title == "praia 2025" } }
        main { lib.play(beach) }; until("beach") { lib.player!!.isPlaying && lib.player!!.currentPosition > 0 }
        key(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT); Thread.sleep(1500)
        key(KeyEvent.KEYCODE_BACK); until("left") { lib.playback.value == null }
        val at = main { lib.progress.value.getValue(beach.id).posMs }
        assertTrue("place $at", at in 20_000..26_000)
        Thread.sleep(1500); shot("4-continuar")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        until("the page's focus is on the video that was on") { playing() == "praia 2025" && lib.player!!.currentPosition >= at - 500 }

        // a broken file says so, and upright video is not stretched
        key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); until("broken") { lib.playback.value?.trouble == Trouble.UNREADABLE }
        Thread.sleep(500); shot("5-quebrado")
        key(KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_REWIND)
        until("plays again after the broken one") { lib.player!!.isPlaying }
        main { lib.play(lib.view.value.videos.first { it.title == "em pé" }) }; until("upright") { lib.player!!.isPlaying }
        assertTrue("upright", main { lib.player!!.videoSize.let { it.height > it.width } })
        Thread.sleep(1500); shot("6-em-pe")

        // a phone starts mirroring: it gets the TV
        val vm = ViewModelProvider(act!!)[MainViewModel::class.java]
        val svc = vm.javaClass.getDeclaredField("service").let { it.isAccessible = true; it.get(vm) } as AirPlayService
        main { svc.onConnectionInit(); svc.onMirrorRunning(true); svc.onVideoSize(640f, 368f, 640f, 368f) }
        until("video gives way") { lib.playback.value == null }
        assertNull(main { lib.player })
        main { svc.onMirrorRunning(false); svc.onConnectionDestroy() }
        prefs.edit().putString("captions_code", "").putString("captions_host", "").commit()
        main { act!!.finish() }
    }
}
