import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// a stand-in iPhone: answers mDNS for its control port and records the commands it gets
private class FakePhone(val id: String) : AutoCloseable {
    val got = CopyOnWriteArrayList<String>()
    val http = ServerSocket(0)
    private val mdns = MulticastSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(5353)) }

    init {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.supportsMulticast() && !it.isLoopback }.forEach {
            try { mdns.joinGroup(InetSocketAddress(InetAddress.getByName("224.0.0.251"), 5353), it) } catch (_: Exception) {}
        }
        thread {
            try {
                while (true) http.accept().use { s ->
                    val head = s.getInputStream().bufferedReader().let { r -> generateSequence { r.readLine()?.takeIf { it.isNotEmpty() } }.toList() }
                    got += head[0].split(' ')[1].substringAfterLast('/') + if (head.any { it == "Active-Remote: 4242" }) "" else "!noauth"
                    s.getOutputStream().write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray())
                }
            } catch (_: Exception) {}
        }
        thread {
            val b = ByteArray(9000)
            try {
                while (true) {
                    val p = DatagramPacket(b, b.size); mdns.receive(p)
                    val q = b.copyOf(p.length)
                    if (q[2].toInt() != 0 || p.port == 5353 || "iTunes_Ctrl_$id" !in String(q, Charsets.ISO_8859_1)) continue
                    val port = http.localPort
                    val a = q.copyOfRange(0, 2) + byteArrayOf(0x84.toByte(), 0, 0, 1, 0, 1, 0, 0, 0, 0) + q.copyOfRange(12, q.size) +
                        byteArrayOf(0xC0.toByte(), 12, 0, 33, 0, 1, 0, 0, 0, 10, 0, 8, 0, 0, 0, 0, (port shr 8).toByte(), port.toByte(), 0xC0.toByte(), 12)
                    mdns.send(DatagramPacket(a, a.size, p.socketAddress))
                }
            } catch (_: Exception) {}
        }
    }

    override fun close() { http.close(); mdns.close() }
}

@RunWith(AndroidJUnit4::class)
class RemoteControlTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun until(what: String, ms: Long = 8_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(50) }
    }

    @Test fun remoteReachesThePhoneOnlyWhileMirroring() {
        val ctx = inst.targetContext
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("remote_to_sender", true).commit()
        // not startActivitySync: it waits for an idle screen and the home animation never rests
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var found: MainActivity? = null
        until("app on screen", 15_000) {
            inst.runOnMainSync {
                found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().firstOrNull()
            }
            found != null
        }
        val act = found!!
        val vm = ViewModelProvider(act)[MainViewModel::class.java]
        val field = MainViewModel::class.java.getDeclaredField("service").apply { isAccessible = true }
        until("service bound") { field.get(vm) != null }
        val svc = field.get(vm) as AirPlayService
        FakePhone("ABCDEF0123456789").use { phone ->
            svc.onConnectionInit()
            svc.onDacpId(phone.id, "4242")
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            Thread.sleep(500)
            assertEquals("not mirroring yet", emptyList<String>(), phone.got.toList())

            svc.onMirrorRunning(true); svc.onVideoSize(1920f, 1080f, 1920f, 1080f)
            until("fullscreen") { vm.mirrorFullscreen }
            val keys = listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "playpause", KeyEvent.KEYCODE_DPAD_CENTER to "playpause",
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to "nextitem", KeyEvent.KEYCODE_MEDIA_REWIND to "previtem")
            keys.forEachIndexed { i, (key, _) ->
                inst.sendKeyDownUpSync(key)
                until("answer to key $key") { phone.got.size == i + 1 }
            }
            assertEquals(keys.map { it.second }, phone.got.toList())
            until("hint says answered") { vm.remoteHint.value?.answered == true }

            // held down: one command, not a burst
            inst.sendKeySync(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, 0))
            repeat(5) { inst.sendKeySync(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, it + 1)) }
            inst.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD))
            Thread.sleep(700)
            assertEquals(5, phone.got.size)

            // captions are chosen over the picture, and then the keys do not reach the phone
            val set = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
            fun shot(n: String) = inst.uiAutomation.takeScreenshot()?.let { b -> java.io.File(ctx.getExternalFilesDir(null), "$n.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
            set.edit().putString("privacy", "off").putString("captions_code", "123456").putBoolean("captions", false).putString("captions_lang", "pt-BR").commit()
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_MENU); until("panel") { vm.mirrorPanel.value }; Thread.sleep(900); shot("espelho-painel")
            repeat(6) // past privacy (4) and "no subtitles"
            { inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN); Thread.sleep(200) }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            until("panel closed") { !vm.mirrorPanel.value }
            assertEquals("en-US" to true, set.getString("captions_lang", "") to set.getBoolean("captions", false))
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_MENU); until("panel again") { vm.mirrorPanel.value }; Thread.sleep(500)
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); until("back closes the panel") { !vm.mirrorPanel.value }
            assertEquals("still mirroring", true, vm.mirrorFullscreen)
            assertEquals("nothing went to the phone", 5, phone.got.size)
            set.edit().putString("captions_code", "").putBoolean("captions", false).putString("captions_lang", "pt-BR").commit()

            phone.http.close() // phone gone: say so
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            until("hint says no answer") { vm.remoteHint.value?.answered == false }
            Thread.sleep(200)

            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            until("back leaves fullscreen") { !vm.mirrorFullscreen }
            svc.onMirrorRunning(false)
            svc.onConnectionDestroy()
        }
        act.finish()
    }

    @Test fun aMacIsToldAboutItsVideos() {
        val ctx = inst.targetContext
        val set = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        inst.setInTouchMode(false) // a TV with a remote
        set.edit().putString("captions_code", "").putBoolean("mac_tip", true).putString("language", "pt-BR").commit()
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var act: MainActivity? = null
        until("app on screen", 15_000) {
            inst.runOnMainSync { act = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() }
            act != null
        }
        val vm = ViewModelProvider(act!!)[MainViewModel::class.java]
        val field = MainViewModel::class.java.getDeclaredField("service").apply { isAccessible = true }
        until("service bound") { field.get(vm) != null }
        val svc = field.get(vm) as AirPlayService
        fun mirror(model: String) { svc.onConnectionInit(); svc.onSender(model); svc.onMirrorRunning(true); svc.onVideoSize(1920f, 1080f, 1920f, 1080f); until("fullscreen") { vm.mirrorFullscreen } }
        fun stop() { svc.onMirrorRunning(false); svc.onConnectionDestroy(); until("mirror gone") { !vm.mirrorFullscreen }; Thread.sleep(500) }

        mirror("iPhone15,2"); Thread.sleep(3500)
        assertEquals("not for a phone", false, vm.macTip.value); stop()

        mirror("MacBookPro18,3"); until("tip") { vm.macTip.value }; Thread.sleep(900)
        inst.uiAutomation.takeScreenshot()?.let { b -> java.io.File(ctx.getExternalFilesDir(null), "mac.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); until("closed") { !vm.macTip.value }
        assertEquals("still mirroring", true, vm.mirrorFullscreen); stop()

        mirror("Mac15,6"); until("tip again") { vm.macTip.value }; Thread.sleep(700)
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN); Thread.sleep(200); inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        until("never again") { !vm.macTip.value && !set.getBoolean("mac_tip", true) }; stop()

        mirror("Mac15,6"); Thread.sleep(3500)
        assertEquals("asked not to", false, vm.macTip.value); stop()
        set.edit().putBoolean("mac_tip", true).commit()
        act!!.finish()
    }
}
