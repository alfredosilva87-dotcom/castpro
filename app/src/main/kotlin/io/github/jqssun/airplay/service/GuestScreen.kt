package io.github.jqssun.airplay.service

import android.util.Log
import io.github.jqssun.airplay.bridge.LogListener
import io.github.jqssun.airplay.bridge.NativeBridge
import io.github.jqssun.airplay.bridge.RaopCallbackHandler
import io.github.jqssun.airplay.discovery.MdnsService
import io.github.jqssun.airplay.renderer.VideoRenderer

/** One more receiver beside the main one, for another device's picture. Its sound is not played. */
class GuestScreen(private val svc: AirPlayService, val slot: Int) : RaopCallbackHandler, LogListener {
    val renderer = VideoRenderer(svc)
    private var handle = 0L
    @Volatile var connections = 0; private set
    @Volatile var mirroring = false; private set
    @Volatile private var dropped = false // the TV could not keep up: not shown until it mirrors anew
    @Volatile var aspect = 16f / 9f; private set
    @Volatile var model = ""; private set

    class Setup(val name: String, val mac: ByteArray, val port: Int, val width: Int, val height: Int, val fps: Int,
                val nohold: Boolean, val pin: Boolean, val lang: String)

    // what to announce, or null if it could not start
    fun start(s: Setup): MdnsService? {
        val key = svc.filesDir.resolve("airplay-$slot.pem").absolutePath
        handle = NativeBridge.nativeInit(this, s.mac, s.name, key, s.nohold, s.pin)
        if (handle == 0L) return null
        renderer.lipSync.enabled = false // no sound of its own to wait for
        renderer.selectDecoders(s.width, s.height, s.fps, false)
        NativeBridge.nativeSetH265Enabled(handle, false)
        NativeBridge.nativeSetHlsEnabled(handle, false)
        NativeBridge.nativeSetLang(handle, s.lang)
        NativeBridge.nativeSetPlist(handle, "maxFPS", s.fps)
        renderer.setResolution(s.width, s.height)
        NativeBridge.nativeSetDisplaySize(handle, s.width, s.height, s.fps)
        val port = (0 until PORT_TRIES).firstNotNullOfOrNull { n ->
            (s.port + n).takeIf { it <= 65535 }?.let { NativeBridge.nativeStart(handle, it) }?.takeIf { it > 0 }
        }
        if (port == null) { stop(); return null }
        return MdnsService(NativeBridge.nativeGetServerName(handle) ?: s.name, "_airplay._tcp", port,
            NativeBridge.nativeGetAirplayTxtRecords(handle) ?: emptyMap())
    }

    fun stop() {
        if (handle != 0L) { NativeBridge.nativeStop(handle); NativeBridge.nativeDestroy(handle); handle = 0L }
        renderer.release()
        mirroring = false
        connections = 0
    }

    // called from native threads

    override fun onVideoData(data: ByteArray, ntpTimeNs: Long, isH265: Boolean) = renderer.feedFrame(data, ntpTimeNs, isH265)

    override fun onVideoSize(srcW: Float, srcH: Float, w: Float, h: Float) {
        svc.clearPin()
        if (w <= 0 || h <= 0 || dropped) return
        aspect = w / h
        renderer.setResolution(w.toInt(), h.toInt())
        mirroring = true
        svc.applyPrivacy()
        Log.i(TAG, "screen $slot: ${w.toInt()}x${h.toInt()} $model")
    }

    override fun onMirrorRunning(running: Boolean) {
        if (running) { dropped = false; renderer.startSession() } else {
            renderer.stopSession()
            mirroring = false
            svc.onMirrorEnded()
        }
    }

    fun drop() { dropped = true; mirroring = false; renderer.stopSession() }

    override fun onConnectionInit() { synchronized(this) { connections++ }; svc.onGuestConnected() }
    override fun onConnectionDestroy() {
        val left = synchronized(this) { connections = (connections - 1).coerceAtLeast(0); connections }
        if (left == 0) { mirroring = false; svc.onMirrorEnded(); svc.onGuestGone() }
    }

    override fun onSender(model: String) { this.model = model }
    override fun onDisplayPin(pin: String) = svc.onDisplayPin(pin)
    override fun onLog(msg: String) = svc.onLog(msg)
    override fun onClientVolumeQuery() = 1f

    override fun onAudioFormat(ct: Int, spf: Int, usingScreen: Boolean) {}
    override fun onClientVolume(db: Float) {}
    override fun onAudioTeardown() {}
    override fun onConnectionReset(reason: Int) {}
    override fun onMetadata(data: ByteArray) {}
    override fun onCoverArt(data: ByteArray) {}
    override fun onProgress(start: Long, curr: Long, end: Long) {}
    override fun onDacpId(dacpId: String, activeRemote: String) {}
    override fun onVideoPlay(location: String, startPositionSeconds: Float) {}
    override fun onVideoScrub(positionSeconds: Float) {}
    override fun onVideoRate(rate: Float) {}
    override fun onVideoStop() {}
    override fun onVideoSessionPoll() {}

    companion object {
        private const val TAG = "GuestScreen"
        private const val PORT_TRIES = 5
        const val COUNT = 2 // with the main one: three devices

        // each receiver needs an address of its own, the same every time
        fun mac(main: ByteArray, slot: Int) = main.copyOf().also {
            it[0] = (it[0].toInt() or 0x02).toByte()
            it[5] = (it[5].toInt() xor (slot shl 4)).toByte()
        }
    }
}
