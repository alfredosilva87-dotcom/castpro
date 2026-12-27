package io.github.jqssun.airplay.audio

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Sends DACP (Digital Audio Control Protocol) commands back to the AirPlay sender.
 * Resolves the sender's control port via mDNS, then sends HTTP GET requests.
 */
class DacpController(ctx: Context) {

    private val nsdManager = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val lan = Lan(ctx)
    private val exec = Executors.newSingleThreadScheduledExecutor()

    @Volatile var dacpId = ""
    @Volatile var activeRemote = ""
    @Volatile private var endpoint: Endpoint? = null

    val ready: Boolean get() = endpoint != null && activeRemote.isNotEmpty()

    fun update(dacpId: String, activeRemote: String) {
        if (dacpId != this.dacpId) endpoint = null
        this.dacpId = dacpId
        this.activeRemote = activeRemote
        if (dacpId.isEmpty() || endpoint != null) return
        _resolve()
        // Before Android 14 NsdService never times out and allows one pending resolve, so a sender
        // that did not answer blocks every later lookup. Ask ourselves if it stays silent.
        try {
            exec.schedule({ _lookup(dacpId) }, NSD_GRACE_MS, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            Log.w(TAG, "DACP lookup not scheduled", e)
        }
    }

    fun play() = _send("/ctrl-int/1/play")
    fun pause() = _send("/ctrl-int/1/pause")
    fun playPause() = _send("/ctrl-int/1/playpause")
    fun nextItem() = _send("/ctrl-int/1/nextitem")
    fun prevItem() = _send("/ctrl-int/1/previtem")
    fun volumeUp() = _send("/ctrl-int/1/volumeup")
    fun volumeDown() = _send("/ctrl-int/1/volumedown")
    fun beginFastForward() = _send("/ctrl-int/1/beginff")
    fun beginRewind() = _send("/ctrl-int/1/beginrew")
    fun playResume() = _send("/ctrl-int/1/playresume")

    fun reset() {
        dacpId = ""
        activeRemote = ""
        endpoint = null
    }

    fun release() {
        reset()
        exec.shutdownNow()
    }

    private fun _resolve() {
        val id = dacpId
        val info = NsdServiceInfo().apply {
            serviceType = "_dacp._tcp"
            serviceName = "iTunes_Ctrl_$id"
        }
        try {
            nsdManager.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, code: Int) {
                    Log.w(TAG, "DACP resolve failed: $code")
                }
                override fun onServiceResolved(si: NsdServiceInfo) {
                    val host = si.host?.hostAddress ?: return
                    if (id != dacpId) return
                    endpoint = Endpoint(host, si.port)
                    Log.i(TAG, "DACP resolved: port ${si.port}")
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "DACP resolve error", e)
        }
    }

    // on exec only
    private fun _lookup(id: String): Endpoint? {
        if (id.isEmpty() || id != dacpId) return null
        endpoint?.let { return it }
        val found = try {
            lan.find("iTunes_Ctrl_$id._dacp._tcp.local")
        } catch (e: IOException) {
            Log.w(TAG, "DACP one-shot query error", e)
            null
        }
        if (id != dacpId) return null
        if (found == null) Log.w(TAG, "DACP one-shot query got no answer")
        else if (endpoint == null) {
            endpoint = found
            Log.i(TAG, "DACP resolved (one-shot): port ${found.port}")
        }
        return endpoint
    }

    private fun _send(path: String): ListenableFuture<Unit> {
        val result = SettableFuture.create<Unit>()
        val id = dacpId
        if (id.isEmpty() || activeRemote.isEmpty()) {
            result.setException(IOException("no dacp sender"))
            return result
        }
        try {
            exec.execute {
                try {
                    var to = _lookup(id) ?: throw IOException("dacp endpoint not resolved")
                    val code = try {
                        _get(to, path)
                    } catch (e: ConnectException) {
                        // the sender moved to another port; nothing was delivered, so asking again is safe
                        if (endpoint == to) endpoint = null
                        to = _lookup(id) ?: throw e
                        _get(to, path)
                    }
                    if (code in 200..299) {
                        result.set(Unit)
                    } else {
                        Log.w(TAG, "DACP $path -> HTTP $code")
                        result.setException(IOException("HTTP $code"))
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "DACP send failed: $path", e)
                    result.setException(e)
                }
            }
        } catch (e: Exception) {
            result.setException(e)
        }
        return result
    }

    private fun _get(to: Endpoint, path: String): Int {
        val host = if (':' in to.host) "[${to.host}]" else to.host
        val url = URL("http://$host:${to.port}$path")
        val conn = (lan.network()?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.setRequestProperty("Active-Remote", activeRemote)
            conn.setRequestProperty("Host", "$host:${to.port}")
            conn.connectTimeout = 2000
            conn.readTimeout = 2000
            val code = conn.responseCode
            try { conn.inputStream.readBytes() } catch (_: Exception) {}
            return code
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TAG = "DacpController"
        private const val NSD_GRACE_MS = 1_500L
    }
}
