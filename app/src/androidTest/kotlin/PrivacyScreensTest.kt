import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.view.KeyEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.bridge.RaopCallbackHandler
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.io.File
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// real H.264 of a screen with a notification on it, through the real receivers of the running app
@RunWith(AndroidJUnit4::class)
class PrivacyScreensTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val set = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(50) }
    }

    private fun screen(c: Canvas, name: String, base: Int, n: Int) {
        val w = c.width.toFloat(); val h = c.height.toFloat(); val u = minOf(w, h) / 20
        c.drawColor(base)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val mac = name.startsWith("Mac")
        val l = if (mac) w * 0.72f else u; val r = w - u * 0.6f; val t = h * 0.07f
        p.color = Color.WHITE; c.drawRoundRect(l, t, r, t + u * 4.4f, u, u, p)
        p.color = Color.BLACK; p.textSize = u * 1.3f; c.drawText("Banco: codigo", l + u, t + u * 1.8f, p); c.drawText("SENHA 482913", l + u, t + u * 3.5f, p)
        p.color = Color.WHITE; p.textSize = u * 2f; c.drawText(name, u, h * 0.6f, p)
        repeat(12) { p.color = if (it % 2 == 0) Color.WHITE else Color.DKGRAY; c.drawRect(u + it * u, h * 0.7f, u + (it + 1) * u, h * 0.8f, p) }
        p.color = Color.YELLOW; c.drawCircle(u * 2 + (n * u / 4) % (w - u * 4), h * 0.9f, u, p)
    }

    private fun clip(w: Int, h: Int, name: String, base: Int): List<ByteArray> {
        val enc = MediaCodec.createEncoderByType("video/avc")
        enc.configure(MediaFormat.createVideoFormat("video/avc", w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000); setInteger(MediaFormat.KEY_FRAME_RATE, 30); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val input = enc.createInputSurface(); enc.start()
        val out = ArrayList<ByteArray>(); var config = ByteArray(0); val info = MediaCodec.BufferInfo()
        fun drain(us: Long) { while (true) {
            val i = enc.dequeueOutputBuffer(info, us)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (i < 0) return
            val b = ByteArray(info.size); enc.getOutputBuffer(i)!!.apply { position(info.offset); get(b) }
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) config = b
            else if (info.size > 0) out += if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) config + b else b
            enc.releaseOutputBuffer(i, false)
        } }
        repeat(60) { n -> val c = input.lockHardwareCanvas(); screen(c, name, base, n); input.unlockCanvasAndPost(c); drain(15_000) }
        enc.signalEndOfInputStream(); drain(300_000); enc.stop(); enc.release()
        assertTrue("encoded", out.size > 30)
        return out
    }

    private fun play(to: RaopCallbackHandler, model: String, w: Int, h: Int, frames: List<ByteArray>, gapMs: Long = 33): () -> Unit {
        to.onConnectionInit(); to.onSender(model); to.onMirrorRunning(true); to.onVideoSize(w.toFloat(), h.toFloat(), w.toFloat(), h.toFloat())
        var on = true
        val t = thread { var i = 0; while (on) { to.onVideoData(frames[i++ % frames.size], System.currentTimeMillis() * 1_000_000, false); Thread.sleep(gapMs) } }
        return { on = false; t.join(); to.onMirrorRunning(false); to.onConnectionDestroy() }
    }

    private fun shot(name: String): Bitmap = inst.uiAutomation.takeScreenshot()!!.copy(Bitmap.Config.ARGB_8888, false).also { b ->
        File(ctx.getExternalFilesDir(null), "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // how sharp a part of the screen is: text and edges are high, a coarse blur is near zero
    private fun detail(b: Bitmap, l: Float, t: Float, r: Float, bt: Float): Double {
        var sum = 0L; var n = 0
        for (y in (t * b.height).toInt() until (bt * b.height).toInt() step 3) for (x in (l * b.width).toInt() until (r * b.width).toInt() - 3 step 2) {
            sum += abs(Color.green(b.getPixel(x, y)) - Color.green(b.getPixel(x + 3, y))); n++
        }
        return sum.toDouble() / n
    }

    private lateinit var act: MainActivity
    private lateinit var vm: MainViewModel
    private lateinit var svc: AirPlayService
    private fun open() {
        inst.setInTouchMode(false)
        set.edit().putString("language", "pt-BR").putString("privacy", "off").putBoolean("side_by_side", true).putBoolean("mac_tip", false).putString("captions_code", "").putBoolean("captions", false).commit()
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var a: MainActivity? = null
        until("app on screen", 20_000) {
            inst.runOnMainSync { a = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() }
            a != null
        }
        act = a!!; vm = ViewModelProvider(act)[MainViewModel::class.java]
        val f = MainViewModel::class.java.getDeclaredField("service").apply { isAccessible = true }
        until("service") { f.get(vm) != null }
        svc = f.get(vm) as AirPlayService
        until("three receivers", 20_000) { svc.guests.size == 2 && svc.serverState.value == AirPlayService.ServerState.RUNNING }
    }

    @Test fun coversNotificationsAndHidesAll() {
        val frames = clip(496, 1072, "iPhone", Color.rgb(30, 80, 160))
        open()
        val stop = play(svc, "iPhone15,2", 496, 1072, frames)
        until("fullscreen") { vm.mirrorFullscreen }; Thread.sleep(2500)
        // the phone stands in the middle: 0.37..0.63 of the width
        fun banner(b: Bitmap) = detail(b, 0.39f, 0.08f, 0.61f, 0.17f)
        fun below(b: Bitmap) = detail(b, 0.39f, 0.71f, 0.52f, 0.79f)
        val open = shot("priv-aberto")
        assertTrue("banner readable at first ${banner(open)}", banner(open) > 6); assertTrue(below(open) > 6)

        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_MENU); until("panel") { vm.mirrorPanel.value }; Thread.sleep(900); shot("priv-painel")
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN); Thread.sleep(250); inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        until("chosen") { set.getString("privacy", "") == "alerts" && !vm.mirrorPanel.value }; Thread.sleep(700)
        val covered = shot("priv-coberto")
        assertTrue("banner blurred ${banner(covered)}", banner(covered) < banner(open) / 5)
        assertTrue("rest untouched ${below(covered)}", below(covered) > below(open) * 0.8)

        // asked for the steps with nothing covered: it is covered from then on
        set.edit().putString("privacy", "off").commit(); Thread.sleep(500)
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_MENU); until("panel again") { vm.mirrorPanel.value }; Thread.sleep(700)
        repeat(3) { inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN); Thread.sleep(200) }
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER); Thread.sleep(900); shot("priv-passos")
        assertEquals("steps stay on screen", true, vm.mirrorPanel.value)
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER); until("steps closed") { !vm.mirrorPanel.value }
        assertEquals("covered with the steps", "alerts", set.getString("privacy", "")); Thread.sleep(700)
        assertTrue("banner blurred after the steps", banner(shot("priv-depois")) < banner(open) / 5)

        fun holdMenu() {
            inst.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU))
            repeat(3) { inst.sendKeySync(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU, it + 1)) }
            inst.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU))
        }
        holdMenu(); until("hidden") { svc.hideAll.value }; Thread.sleep(700)
        assertEquals("no panel after holding", false, vm.mirrorPanel.value)
        val hidden = shot("priv-tudo")
        assertTrue("all blurred ${below(hidden)}", below(hidden) < below(open) / 5)
        holdMenu(); until("shown") { !svc.hideAll.value }

        // a still phone sends no frames: hiding must not wait for one
        svc.hideAll.value = true; stop()
        until("next session starts visible") { !svc.hideAll.value }
        until("home again") { !vm.mirrorFullscreen }
        set.edit().putString("privacy", "off").putBoolean("side_by_side", false).commit()
        act.finish()
    }

    @Test fun keepsOneWhenItIsTooMuch() {
        val phone = clip(496, 1072, "iPhone", Color.rgb(30, 80, 160)); val mac = clip(1728, 1072, "Mac", Color.rgb(20, 110, 90))
        open()
        val stopPhone = play(svc, "iPhone15,2", 496, 1072, phone)
        val stopMac = play(svc.guests[0], "MacBookPro18,3", 1728, 1072, mac)
        until("two screens") { vm.guests.value.size == 1 && vm.mainMirroring.value }; Thread.sleep(9000)
        assertEquals("two that run well both stay", 0, svc.keptOne.value); assertEquals(1, vm.guests.value.size)
        stopMac()
        val stopFlood = play(svc.guests[0], "MacBookPro18,3", 1728, 1072, mac, 0) // far more frames than can be shown
        until("the other is let go", 25_000) { svc.keptOne.value == 1 && vm.guests.value.isEmpty() }
        Thread.sleep(1500); shot("lado-ficou-um")
        assertTrue("the main one stays and moves", vm.mainMirroring.value && vm.mirrorFullscreen && svc.videoRenderer.fps > 5)
        stopFlood()
        val again = play(svc.guests[0], "MacBookPro18,3", 1728, 1072, mac); until("may come back") { vm.guests.value.size == 1 }
        again(); stopPhone(); until("home") { !vm.mirrorFullscreen }
        set.edit().putBoolean("side_by_side", false).commit()
        act.finish()
    }

    @Test fun threeDevicesSideBySide() {
        val phone = clip(496, 1072, "iPhone", Color.rgb(30, 80, 160)); val pad = clip(1440, 1072, "iPad", Color.rgb(120, 50, 130)); val mac = clip(1728, 1072, "Mac", Color.rgb(20, 110, 90))
        open()
        // each answers on its own port, as a sender would ask, with its own name and address
        val port = set.getInt("server_port", 7000)
        val said = listOf(port, port + 10, port + 20).map { p ->
            Socket("127.0.0.1", p).use { s ->
                s.soTimeout = 5000
                s.getOutputStream().write("GET /info RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: AirPlay/690\r\n\r\n".toByteArray())
                val b = ByteArray(8192); val n = s.getInputStream().read(b); String(b, 0, n, Charsets.ISO_8859_1)
            }
        }
        said.forEach { assertTrue("answers: ${it.take(60)}", it.startsWith("RTSP/1.0 200")) }
        val macs = said.map { Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}", RegexOption.IGNORE_CASE).find(it)?.value }
        assertEquals("own addresses $macs", 3, macs.filterNotNull().toSet().size)
        until("those calls ended") { vm.connectionCount.value == 0 }

        val g = svc.guests
        val stopMac = play(g[0], "MacBookPro18,3", 1728, 1072, mac)
        until("one guest alone fills the screen") { vm.mirrorFullscreen }; Thread.sleep(2500); shot("lado-1")
        val stopPhone = play(svc, "iPhone15,2", 496, 1072, phone); Thread.sleep(2500); shot("lado-2")
        val stopPad = play(g[1], "iPad14,3", 1440, 1072, pad); Thread.sleep(3500)
        val open = shot("lado-3")
        listOf(svc.videoRenderer, g[0].renderer, g[1].renderer).forEachIndexed { i, r ->
            android.util.Log.i("PrivacyScreens", "screen $i fps=${r.fps} drops=${r.droppedFrames} ${r.codecName}")
            assertTrue("screen $i is moving: ${r.fps}", r.fps > 5)
        }
        set.edit().putString("privacy", "alerts").commit(); Thread.sleep(900); val covered = shot("lado-3-coberto")
        // the three pictures stand at 0..0.13, 0.14..0.6 and 0.61..1 of the width; these are their banners
        for ((l, r) in listOf(0.012f to 0.12f, 0.45f to 0.59f, 0.62f to 0.98f)) {
            val before = detail(open, l, 0.27f, r, 0.39f); val after = detail(covered, l, 0.27f, r, 0.39f)
            assertTrue("banner at $l: $before -> $after", before > 3 && after < before / 3)
        }
        stopPhone(); Thread.sleep(1500); shot("lado-saiu"); assertEquals("the others stay", true, vm.mirrorFullscreen); assertEquals(2, vm.guests.value.size)
        stopMac(); stopPad(); until("home") { !vm.mirrorFullscreen }
        set.edit().putString("privacy", "off").putBoolean("side_by_side", false).commit()
        until("back to one receiver") { svc.guests.isEmpty() }
        act.finish()
    }
}
