package io.github.jqssun.airplay.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import io.github.jqssun.airplay.BuildConfig
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

sealed interface UpdateState {
    data object Unknown : UpdateState
    data object Checking : UpdateState
    data object Latest : UpdateState
    data object NoAnswer : UpdateState                 // could not ask
    data class Available(val version: String, val failed: Boolean = false) : UpdateState
    data class Downloading(val version: String, val percent: Int) : UpdateState
    data class Confirm(val version: String) : UpdateState // the TV is asking the person
}

// Brings new versions from the project's page. Only ever installs when the person asks; Android
// itself refuses a file that is not signed with the same key as the app already here.
object Updater {
    private const val TAG = "Updater"
    private const val APK = "CastPro.apk"
    private const val EVERY_MS = 12 * 3_600_000L
    private const val MAX_BYTES = 200L * 1024 * 1024

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Unknown)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val busy = Mutex()
    private var checkedAt = 0L

    // quiet: on its own account, now and then; says nothing when it fails
    suspend fun check(quiet: Boolean) {
        if (quiet && checkedAt != 0L && System.currentTimeMillis() - checkedAt < EVERY_MS) return
        if (!busy.tryLock()) return
        try {
            val before = _state.value
            if (!quiet) _state.value = UpdateState.Checking
            val found = withContext(Dispatchers.IO) {
                try { Release.version(_location("${BuildConfig.UPDATE_BASE}/latest")) }
                catch (e: IOException) { Log.w(TAG, "check: ${e.message}"); null }
            }
            _state.value = when {
                found == null -> if (quiet) before else UpdateState.NoAnswer
                Release.newer(found, BuildConfig.VERSION_NAME) -> UpdateState.Available(found)
                else -> UpdateState.Latest
            }
            if (found != null) checkedAt = System.currentTimeMillis()
        } finally { busy.unlock() }
    }

    suspend fun install(ctx: Context) {
        val version = when (val s = _state.value) {
            is UpdateState.Available -> s.version
            is UpdateState.Confirm -> s.version // the question was closed without an answer
            else -> return
        }
        if (!busy.tryLock()) return
        try {
            _state.value = UpdateState.Downloading(version, 0)
            withContext(Dispatchers.IO) { _install(ctx.applicationContext, version) }
        } catch (e: Exception) {
            if (e !is IOException && e !is SecurityException && e !is IllegalStateException) throw e
            Log.w(TAG, "install", e)
            _state.value = UpdateState.Available(version, failed = true)
        } finally { busy.unlock() }
    }

    private fun _install(ctx: Context, version: String) {
        val from = "${BuildConfig.UPDATE_BASE}/download/v$version"
        val sums = _open("$from/SHA256.txt").run { try { inputStream.readBytes().decodeToString() } finally { disconnect() } }
        val expected = Release.sum(sums, APK) ?: throw IOException("no checksum")

        val installer = ctx.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        // the person has just pressed the button; newer systems need no second question
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                val http = _open("$from/$APK")
                try {
                    val size = http.getHeaderField("Content-Length")?.toLongOrNull() ?: -1
                    val sha = MessageDigest.getInstance("SHA-256")
                    session.openWrite(APK, 0, size).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var got = 0L
                        val input = http.inputStream
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); sha.update(buf, 0, n); got += n
                            if (got > MAX_BYTES) throw IOException("too large")
                            if (size > 0) _state.value = UpdateState.Downloading(version, (got * 100 / size).toInt())
                        }
                        session.fsync(out)
                    }
                    if (sha.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) } != expected) throw IOException("damaged on the way")
                } finally { http.disconnect() }
                _state.value = UpdateState.Confirm(version)
                _notes(ctx).edit(commit = true) { putBoolean(REOPEN, true) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    internal fun answered(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
            ctx.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (status == PackageInstaller.STATUS_SUCCESS) return
        Log.w(TAG, "status $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        _notes(ctx).edit { remove(REOPEN) }
        val s = _state.value
        // saying no on the TV is not a failure
        if (s is UpdateState.Confirm) _state.value = UpdateState.Available(s.version, failed = status != PackageInstaller.STATUS_FAILURE_ABORTED)
    }

    // true once, right after an update asked for here
    internal fun takeReopen(ctx: Context): Boolean = _notes(ctx).run {
        getBoolean(REOPEN, false).also { if (it) edit(commit = true) { remove(REOPEN) } }
    }

    private const val REOPEN = "reopen"
    private fun _notes(ctx: Context) = ctx.getSharedPreferences("update", Context.MODE_PRIVATE)

    private fun _location(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.requestMethod = "HEAD"
        c.connectTimeout = 8_000; c.readTimeout = 8_000
        return try { if (c.responseCode in 300..399) c.getHeaderField("Location") else null } finally { c.disconnect() }
    }

    private fun _open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 30_000
        c.setRequestProperty("Accept-Encoding", "identity")
        if (c.responseCode != 200) { val r = c.responseCode; c.disconnect(); throw IOException("answer $r") }
        return c
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.answered(context, intent)
}
