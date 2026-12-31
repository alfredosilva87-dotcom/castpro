package io.github.jqssun.airplay.renderer

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import io.github.jqssun.airplay.renderer.DecoderSelector.Companion.videoCaps
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

class VideoRenderer(ctx: Context) {

    private val lock = Object()
    private val pipeline = VideoPipeline()
    val selector = DecoderSelector(ctx)
    private var avcDecoder: MediaCodecInfo? = null
    private var hevcDecoder: MediaCodecInfo? = null
    private var maxFps = 0
    private var codec: MediaCodec? = null
    private var displaySurface: Surface? = null
    private var currentH265 = false
    private var videoWidth = 0
    private var videoHeight = 0
    private var firstFrameQueued = false

    // frames wait here, still encoded, until they are due: a decoder only has a few output
    // buffers, so holding decoded ones would stall it
    private sealed interface Job
    private class Frame(val data: ByteArray, val ptsNs: Long, val h265: Boolean, val arrivedUs: Long) : Job
    private class Resize(val w: Int, val h: Int) : Job
    @Volatile private var queue: LinkedBlockingDeque<Job>? = null
    @Volatile private var feeder: Thread? = null
    private val _fedAt = LinkedHashMap<Long, LongArray>()  // pts us -> [fed at, could have been fed at] us
    private var _freeAtUs = 0L // when the feeder would be free had it never waited
    private var _decodeUs = 0L
    private var _soundReadAt = 0L
    private var _syncLogAt = 0L

    val lipSync = LipSync()
    var soundDelayUs: () -> Long? = { null }
    var holdSound: (Int) -> Unit = {}
    @Volatile var baseDelayMs = 0 // sound and picture both this much later

    // stats
    @Volatile var fps = 0; private set
    @Volatile var bitrateBps = 0L; private set
    @Volatile var frameCount = 0L; private set
    @Volatile var codecName = ""; private set
    @Volatile var droppedFrames = 0L; private set
    // since the app started: frames never shown, and time the network waited for a full queue
    @Volatile var lostTotal = 0L; private set
    @Volatile var waitedTotalMs = 0L; private set
    @Volatile var framePacingJitterUs = 0L; private set

    var enforceSdr = true
    var swapChroma by pipeline::swapChroma
    var hide by pipeline::hide
    var keyAllowFrameDrop = true
    var scheduledOutputBufferRelease = true
    var benchmarkLog = false
    var benchmarkLogCallback: ((String) -> Unit)? = null
    private var _framesThisSec = 0
    private var _bytesThisSec = 0L
    private var _lastStatReset = 0L
    private val _frameIntervalsNs = LongArray(120)
    private var _frameIntervalIdx = 0
    private var _frameIntervalCount = 0
    private var _lastOutputFrameNs = 0L
    // anchors that map decoder PTS (us) to System.nanoTime() for scheduled rendering
    private var _ptsBaseUs = Long.MIN_VALUE
    private var _wallBaseNs = 0L

    // in a session this queues behind the frames of the old size
    fun setResolution(w: Int, h: Int) {
        val q = queue
        if (feeder != null && q != null) _enqueue(q, Resize(w, h)) else _resize(w, h)
    }

    private fun _resize(w: Int, h: Int) = synchronized(lock) {
        if (w == videoWidth && h == videoHeight) return@synchronized
        videoWidth = w
        videoHeight = h
        pipeline.setVideoSize(w, h)
        stopCodec()
    }

    // doesn't restart codec; decoder renders into pipeline's own persistent surface
    fun setSurface(surface: Surface) = synchronized(lock) {
        displaySurface = surface
        pipeline.setDisplaySurface(surface)
    }

    fun clearSurface(surface: Surface) = synchronized(lock) {
        if (displaySurface !== surface) return@synchronized
        displaySurface = null
        pipeline.setDisplaySurface(null)
    }

    fun selectDecoders(w: Int, h: Int, fps: Int, h265: Boolean?): Boolean = synchronized(lock) {
        avcDecoder = selector.avc()
        hevcDecoder = if (h265 != false) selector.hevc(avcDecoder, w, h, fps, force = h265 == true) else null
        maxFps = fps
        Log.i(TAG, "decoders: avc=${avcDecoder?.name} hevc=${hevcDecoder?.name}")
        hevcDecoder != null
    }

    // unknown limits default to 1080p
    fun maxResolution(): Pair<Int, Int> =
        listOfNotNull(avcDecoder?.let { it to DecoderSelector.AVC }, hevcDecoder?.let { it to DecoderSelector.HEVC })
            .map { (info, mime) ->
                runCatching { info.videoCaps(mime).let { it.supportedWidths.upper to it.supportedHeights.upper } }
                    .getOrDefault(1920 to 1080)
            }
            .reduceOrNull { (w1, h1), (w2, h2) -> minOf(w1, w2) to minOf(h1, h2) } ?: (1920 to 1080)

    // codec per mirror session; pipeline persists across sessions
    @Synchronized
    fun startSession() {
        _stopFeeder()
        synchronized(lock) { _resetStats() }
        val q = LinkedBlockingDeque<Job>()
        queue = q
        feeder = Thread({ _feedLoop(q) }, "VideoFeeder").also { it.start() }
    }

    @Synchronized
    fun stopSession() {
        _stopFeeder()
        synchronized(lock) { stopCodec() }
    }

    private fun _stopFeeder() {
        val t = feeder ?: return
        feeder = null
        queue = null
        t.interrupt()
        t.join()
        lipSync.reset()
        _fedAt.clear()
        _decodeUs = 0
        _freeAtUs = 0
        _soundReadAt = 0
        holdSound(lipSync.totalHoldMs)
    }

    // full queue: block the network thread, as a busy decoder always did
    private fun _enqueue(q: LinkedBlockingDeque<Job>, job: Job) {
        while (queue === q) {
            if (q.size < MAX_QUEUED + baseDelayMs * MAX_QUEUED_FPS / 1000) { q.offer(job); return }
            Thread.sleep(DRAIN_EVERY_MS)
            waitedTotalMs += DRAIN_EVERY_MS
        }
    }

    private fun _feedLoop(q: LinkedBlockingDeque<Job>) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        try {
            while (true) {
                val job = q.poll(DRAIN_EVERY_MS, TimeUnit.MILLISECONDS)
                when (job) {
                    // collect frames still in the decoder instead of leaving them until the next one arrives
                    null -> _drain()
                    is Resize -> _resize(job.w, job.h)
                    is Frame -> {
                        _waitUntilDue(job.ptsNs)
                        val start = _nowUs()
                        val could = maxOf(job.arrivedUs, _freeAtUs).coerceAtMost(start)
                        _decode(job, could)
                        _freeAtUs = could + (_nowUs() - start)
                    }
                }
                _syncSound()
            }
        } catch (_: InterruptedException) {}
    }

    private fun _nowUs() = System.currentTimeMillis() * 1000

    private fun _waitUntilDue(ptsNs: Long) {
        val target = lipSync.nextTargetUs()
        if (ptsNs == 0L || target <= 0) return
        val start = _nowUs()
        val due = ptsNs / 1000 + target - _decodeUs - DISPLAY_US
        // an implausible wait means the clocks moved: show the frame rather than freeze
        if (due - start !in 1..LipSync.MAX_WAIT_US + lipSync.baseMs * 1000L) return
        while (true) {
            val left = (due - _nowUs()) / 1000
            if (left <= 0) break
            Thread.sleep(minOf(left, DRAIN_EVERY_MS))
            _drain()
        }
    }

    private fun _drain() = synchronized(lock) {
        try {
            drainOutput()
        } catch (e: Exception) {
            Log.w(TAG, "Codec error, resetting", e)
            stopCodec()
        }
    }

    private fun _syncSound() {
        val now = SystemClock.elapsedRealtime()
        val base = baseDelayMs
        if (base != lipSync.baseMs) {
            Log.i(TAG, "AV sync: both ${base}ms later")
            lipSync.setBase(base, now)
            holdSound(lipSync.totalHoldMs)
            synchronized(lock) { _ptsBaseUs = Long.MIN_VALUE } // frames were scheduled for the old delay
        }
        if (now - _soundReadAt < SOUND_EVERY_MS) return
        _soundReadAt = now
        lipSync.onSound(soundDelayUs(), now)?.let {
            Log.i(TAG, "AV sync: holding sound ${it}ms")
            holdSound(lipSync.totalHoldMs)
        }
        if (now - _syncLogAt >= SYNC_LOG_EVERY_MS && lipSync.soundUs != null) {
            _syncLogAt = now
            Log.i(TAG, "AV sync: sound=${lipSync.soundUs!! / 1000}ms picture=${lipSync.pictureUs / 1000}ms " +
                "gap=${lipSync.gapMs()}ms hold=${lipSync.totalHoldMs}ms trim=${lipSync.trimMs}ms on=${lipSync.enabled}")
        }
    }

    private fun _resetStats() {
        fps = 0; bitrateBps = 0; frameCount = 0; codecName = ""
        droppedFrames = 0; framePacingJitterUs = 0
        _framesThisSec = 0; _bytesThisSec = 0
    }

    private fun _updateStats(size: Int) {
        val now = System.currentTimeMillis()
        if (now - _lastStatReset >= 1000) {
            fps = _framesThisSec
            bitrateBps = _bytesThisSec * 8
            framePacingJitterUs = _computeFramePacingJitterUs()
            _framesThisSec = 0
            _bytesThisSec = 0
            _lastStatReset = now
            if (benchmarkLog) _emitBenchmarkLine()
        }
        _framesThisSec++
        _bytesThisSec += size
        frameCount++
    }

    private fun _emitBenchmarkLine() {
        val msg = "fps=$fps bitrate=${bitrateBps / 1000}kbps " +
            "jitter=${framePacingJitterUs}us frames=$frameCount " +
            "dropped=$droppedFrames codec=$codecName " +
            "res=${videoWidth}x${videoHeight}"
        Log.i(BENCH_TAG, msg)
        benchmarkLogCallback?.invoke(msg)
    }

    fun feedFrame(data: ByteArray, ntpTimeNs: Long, isH265: Boolean) {
        val q = queue ?: return
        _enqueue(q, Frame(data, ntpTimeNs, isH265, _nowUs()))
    }

    private fun _decode(f: Frame, couldStartUs: Long) {
        val data = f.data; val ntpTimeNs = f.ptsNs; val isH265 = f.h265
        synchronized(lock) {
            _updateStats(data.size)
            if (videoWidth == 0 || videoHeight == 0) return

            if (codec == null || isH265 != currentH265) {
                // a stale reference frame decodes to corruption, so wait for a keyframe to (re)start
                if (!_isKeyframe(data, isH265)) {
                    lostTotal++
                    if (codec != null) stopCodec()
                    return
                }
                stopCodec()
            }

            try {
                if (codec == null) startCodec(isH265)
                if (ntpTimeNs != 0L) {
                    _fedAt[ntpTimeNs / 1000] = longArrayOf(_nowUs(), couldStartUs)
                    if (_fedAt.size > MAX_IN_DECODER) _fedAt.remove(_fedAt.keys.first())
                }
                _feedToCodec(data, ntpTimeNs)
                drainOutput()
            } catch (e: Exception) {
                lostTotal++
                Log.w(TAG, "Codec error, resetting", e)
                stopCodec()
            }
        }
    }

    private fun _feedToCodec(data: ByteArray, ntpTimeNs: Long) {
        val c = codec ?: return
        // dropping a frame desyncs decoder until the next keyframe, but source would only send one on (re)connect
        val retries = if (firstFrameQueued) FEED_RETRIES else FIRST_FEED_RETRIES
        repeat(retries) {
            val idx = c.dequeueInputBuffer(FEED_WAIT_US)
            if (idx >= 0) {
                val buf = c.getInputBuffer(idx) ?: return
                buf.clear()
                buf.put(data)
                c.queueInputBuffer(idx, 0, data.size, ntpTimeNs / 1000, 0)
                firstFrameQueued = true
                return
            }
            drainOutput()
        }
        droppedFrames++; lostTotal++
        Log.w(TAG, "Decoder input queue full; dropping frame. drops=$droppedFrames")
    }

    private fun _isKeyframe(data: ByteArray, isH265: Boolean): Boolean {
        if (data.size < 5) return false
        var i = 0
        while (i <= data.size - 5) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                val key = if (isH265) {
                    val type = (data[i + 4].toInt() shr 1) and 0x3F
                    type == 19 || type == 20 || type == 21 || type == 32 || type == 33
                } else {
                    val type = data[i + 4].toInt() and 0x1F
                    type == 5 || type == 7
                }
                if (key) return true
            }
            i++
        }
        return false
    }

    private fun startCodec(h265: Boolean) {
        pipeline.start()
        pipeline.setVideoSize(videoWidth, videoHeight)
        val s = pipeline.inputSurface ?: return
        currentH265 = h265
        val mime = if (h265) DecoderSelector.HEVC else DecoderSelector.AVC
        val info = (if (h265) hevcDecoder else avcDecoder) ?: error("no decoder selected for $mime")

        firstFrameQueued = false
        try {
            _startWithLadder(info, mime, s, h265)
        } catch (e: Exception) {
            // strict hw decoders reject configs beyond their real limits
            val sw = selector.software(mime, videoWidth, videoHeight) ?: throw e
            Log.w(TAG, "Hardware decoder failed, trying software fallback", e)
            _startWithLadder(sw, mime, s, h265)
        }
        Log.i(TAG, "Video codec started: $mime ${videoWidth}x${videoHeight} ($codecName)")
    }

    private fun _startWithLadder(info: MediaCodecInfo, mime: String, s: Surface, h265: Boolean) {
        var tryNum = 0
        while (true) {
            val format = _format(mime, info)
            val more = selector.lowLatencyOptions(format, info, mime, tryNum)
            try {
                _startDecoder(MediaCodec.createByCodecName(info.name), format, s, h265)
                return
            } catch (e: Exception) {
                if (!more) throw e
                Log.w(TAG, "configure try $tryNum failed: $format", e)
                tryNum++
            }
        }
    }

    private fun _format(mime: String, info: MediaCodecInfo) = MediaFormat.createVideoFormat(mime, videoWidth, videoHeight).apply {
        setInteger(MediaFormat.KEY_FRAME_RATE, maxFps)
        if (selector.adaptive(info, mime)) {
            setInteger(MediaFormat.KEY_MAX_WIDTH, videoWidth)
            setInteger(MediaFormat.KEY_MAX_HEIGHT, videoHeight)
        }
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(videoWidth * videoHeight * 3 / 4, 1024 * 1024))
        if (enforceSdr) {
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, if (keyAllowFrameDrop) 1 else 0)
        }
    }

    private fun _startDecoder(c: MediaCodec, format: MediaFormat, surface: Surface, h265: Boolean) {
        try {
            c.configure(format, surface, null, 0)
            c.start()
        } catch (e: Exception) {
            try { c.release() } catch (_: Exception) {}
            throw e
        }
        codec = c
        codecName = (if (h265) "H.265" else "H.264") + " (${c.name})"
    }

    private fun stopCodec() {
        _frameIntervalIdx = 0
        _frameIntervalCount = 0
        _lastOutputFrameNs = 0L
        _ptsBaseUs = Long.MIN_VALUE
        _wallBaseNs = 0L
        codec?.let {
            try {
                it.stop()
                it.release()
            } catch (_: Exception) {}
        }
        codec = null
    }

    private fun drainOutput() {
        val c = codec ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val idx = c.dequeueOutputBuffer(info, 0)
            if (idx < 0) break
            _recordOutputFrameTime()
            if (scheduledOutputBufferRelease) {
                // schedule frame at VSYNC matching its NTP presentation time
                val ptsUs = info.presentationTimeUs
                if (_ptsBaseUs == Long.MIN_VALUE) {
                    _ptsBaseUs = ptsUs
                    _wallBaseNs = System.nanoTime()
                }
                var at = _wallBaseNs + (ptsUs - _ptsBaseUs) * 1000L
                val now = System.nanoTime()
                // the delay shrank since the anchor was set: keeping it would show frames late
                if (at - now > MAX_EARLY_NS) { _ptsBaseUs = ptsUs; _wallBaseNs = now; at = now }
                _measurePicture(ptsUs, (at - now).coerceAtLeast(0) / 1000)
                c.releaseOutputBuffer(idx, at)
            } else {
                _measurePicture(info.presentationTimeUs, 0)
                c.releaseOutputBuffer(idx, true)
            }
        }
    }

    private fun _measurePicture(ptsUs: Long, untilShownUs: Long) {
        val fed = _fedAt.remove(ptsUs) ?: return
        val now = _nowUs()
        val took = now - fed[0]
        _decodeUs = if (_decodeUs == 0L) took else _decodeUs + (took - _decodeUs) / 16
        val delay = now + untilShownUs + DISPLAY_US - ptsUs
        if (delay in -MAX_PLAUSIBLE_US..MAX_PLAUSIBLE_US) lipSync.onPicture(delay, fed[0] - fed[1])
    }

    fun release() {
        stopSession()
        synchronized(lock) {
            pipeline.release()
            _resetStats()
        }
    }

    private fun _recordOutputFrameTime() {
        val now = System.nanoTime()
        if (_lastOutputFrameNs > 0) {
            _frameIntervalsNs[_frameIntervalIdx % _frameIntervalsNs.size] = now - _lastOutputFrameNs
            _frameIntervalIdx++
            _frameIntervalCount++
        }
        _lastOutputFrameNs = now
    }

    private fun _computeFramePacingJitterUs(): Long {
        val count = _frameIntervalCount.coerceAtMost(_frameIntervalsNs.size)
        if (count < 2) return 0

        var sum = 0.0
        var sumSq = 0.0
        for (i in 0 until count) {
            val interval = _frameIntervalsNs[i].toDouble()
            sum += interval
            sumSq += interval * interval
        }
        val mean = sum / count
        val variance = (sumSq / count) - (mean * mean)
        return (kotlin.math.sqrt(variance.coerceAtLeast(0.0)) / 1000.0).toLong()
    }

    companion object {
        private const val TAG = "VideoRenderer"
        private const val BENCH_TAG = "BENCHMARK"
        private const val MAX_QUEUED = 300
        private const val MAX_QUEUED_FPS = 120
        private const val MAX_IN_DECODER = 64
        private const val DRAIN_EVERY_MS = 4L
        private const val SOUND_EVERY_MS = 200L
        private const val SYNC_LOG_EVERY_MS = 5_000L
        private const val MAX_PLAUSIBLE_US = 6_000_000L
        // decoder output to light: GL copy, then the compositor's next refresh
        private const val DISPLAY_US = 33_000L
        private const val MAX_EARLY_NS = 34_000_000L
        private const val FEED_WAIT_US = 20_000L
        private const val FEED_RETRIES = 10
        private const val FIRST_FEED_RETRIES = 50
    }
}
