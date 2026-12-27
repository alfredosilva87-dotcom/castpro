import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.bridge.NativeBridge
import io.github.jqssun.airplay.renderer.AudioRenderer
import io.github.jqssun.airplay.renderer.VideoRenderer
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/*
 * Sound and picture through the whole app with the real helper on the computer:
 *   CASTPRO_CODE=123456 "mac/CastPro Legendas.app/Contents/MacOS/Legendas"
 *   adb push speech.wav /data/local/tmp/fala.wav   (44.1 kHz stereo)
 */
@RunWith(AndroidJUnit4::class)
class CaptionsTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()

    private fun until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(50) }
    }

    private fun Any.get(name: String): Any? = javaClass.getDeclaredField(name).let { it.isAccessible = true; it.get(this) }

    // ALAC frame that carries its 352 samples uncompressed
    private fun alac(pcm: ShortArray, at: Int): ByteArray {
        val out = ByteArray((23 + 352 * 32 + 3 + 7) / 8); var bit = 0
        fun put(v: Int, n: Int) { for (i in n - 1 downTo 0) { if (v shr i and 1 != 0) out[bit / 8] = (out[bit / 8].toInt() or (0x80 shr bit % 8)).toByte(); bit++ } }
        put(1, 3); put(0, 4); put(0, 12); put(0, 1); put(0, 2); put(1, 1)
        for (i in 0 until 704) put(pcm.getOrElse(at + i) { 0 }.toInt() and 0xFFFF, 16)
        put(7, 3)
        return out
    }

    @Test fun wordsAppearBeforeTheyAreHeard() {
        val wav = File("/data/local/tmp/fala.wav")
        assumeTrue("no speech file", wav.canRead())
        val ctx = inst.targetContext
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("captions", true)
            .putString("captions_lang", args.getString("lang", "en-US")).putString("captions_code", args.getString("code", "123456"))
            .putString("captions_host", args.getString("host", "10.0.2.2:47100")).commit()
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var act: MainActivity? = null
        until("app on screen", 15_000) {
            inst.runOnMainSync { act = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() }
            act != null
        }
        val vm = ViewModelProvider(act!!)[MainViewModel::class.java]
        until("service") { vm.get("service") != null }
        val svc = vm.get("service") as AirPlayService
        val audio = svc.get("audioRenderer") as AudioRenderer
        val video = svc.get("videoRenderer") as VideoRenderer
        until("server") { audio.get("serverHandle") as Long != 0L }
        val handle = audio.get("serverHandle") as Long

        val raw = wav.readBytes()
        val pcm = ShortArray((raw.size - 44) / 2).also { ByteBuffer.wrap(raw, 44, raw.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        val clip = encodeClip(300)
        var stop = false
        val t0 = System.nanoTime() // both clocks from one origin, as the sender's are
        val wall0 = System.currentTimeMillis() * 1_000_000
        fun play(everyNs: Long, count: Long, send: (Long, Long) -> Unit) = thread {
            var i = 0L
            while (!stop && i < count) {
                val left = t0 + i * everyNs - System.nanoTime()
                if (left > 0) Thread.sleep(left / 1_000_000, (left % 1_000_000).toInt())
                send(i, wall0 + i * everyNs); i++
            }
        }
        inst.runOnMainSync { svc.onConnectionInit(); svc.onAudioFormat(2, 352, true); svc.onMirrorRunning(true); svc.onVideoSize(640f, 368f, 640f, 368f) }
        // seconds of silence first, while captions start; then the speech
        val quiet = 10L * 44100 / 352
        val packets = quiet + pcm.size / 704 + 5L * 44100 / 352
        val sound = play(352L * 1_000_000_000 / 44100, packets) { i, pts ->
            NativeBridge.nativeServerAudioDecode(handle, alac(pcm, if (i < quiet) pcm.size else ((i - quiet) * 704).toInt()), 2, pts)
        }
        val picture = play(33_333_333, packets * 352 / 44100 * 30) { i, pts -> video.feedFrame(clip[(i % clip.size).toInt()], pts, false) }

        val seen = LinkedHashSet<String>()
        var worstGap = 0L; var delay = 0L
        val started = System.currentTimeMillis()
        while (sound.isAlive) {
            svc.captions.view.value.text.split(Regex("\\s+")).filter { it.isNotEmpty() }.let(seen::addAll)
            if (System.currentTimeMillis() - started > 14_000) {
                video.lipSync.gapMs()?.let { worstGap = maxOf(worstGap, abs(it)) }
                delay = maxOf(delay, (video.lipSync.soundUs ?: 0) / 1000)
            }
            Thread.sleep(50)
        }
        stop = true; picture.join()
        val state = svc.captions.view.value.state
        val shown = svc.captions.shown; val late = svc.captions.late
        Log.i("CaptionsTest", "state=$state shown=$shown late=$late delay=${delay}ms worstGap=${worstGap}ms dropped=${video.droppedFrames} words=$seen")
        inst.runOnMainSync { svc.onMirrorRunning(false); svc.onConnectionDestroy() }
        until("captions off with the mirror") { svc.captions.view.value.state.name == "OFF" }
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("captions", false).putString("captions_host", "").putString("captions_code", "").commit()
        act!!.finish()
        assertEquals("ON", state.name)
        val want = args.getString("expect", "weather village bridge river brother captain")!!.split(' ')
        val missing = want.filter { w -> seen.none { it.contains(w, ignoreCase = true) } }
        assertTrue("missing $missing in $seen", missing.isEmpty())
        assertTrue("only $shown words shown", shown > pcm.size / 88200) // speech has more than one a second
        assertTrue("$late of $shown words shown after they were heard", late * 20 <= shown)
        assertTrue("sound only ${delay}ms late", delay > 2_000)
        assertTrue("sound and picture ${worstGap}ms apart", worstGap < 120)
    }
}
