import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.opengl.GLES20
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jqssun.airplay.renderer.EglCore
import io.github.jqssun.airplay.renderer.VideoRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// a moving test picture, 640x368 at 30 fps
fun encodeClip(count: Int): List<ByteArray> {
    val f = MediaFormat.createVideoFormat("video/avc", 640, 368).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, 1_000_000)
        setInteger(MediaFormat.KEY_FRAME_RATE, 30)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 60)
    }
    val enc = MediaCodec.createEncoderByType("video/avc")
    enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    val input = enc.createInputSurface(); enc.start()
    val egl = EglCore(); val win = egl.windowSurface(input); egl.makeCurrent(win)
    val out = ArrayList<ByteArray>(); var config = ByteArray(0); val info = MediaCodec.BufferInfo()
    fun drain(waitUs: Long) {
        while (true) {
            val i = enc.dequeueOutputBuffer(info, waitUs)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (i < 0) return
            val b = ByteArray(info.size); enc.getOutputBuffer(i)!!.apply { position(info.offset); get(b) }
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) config = b
            else if (info.size > 0) out += if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) config + b else b
            enc.releaseOutputBuffer(i, false)
        }
    }
    repeat(count) { n ->
        GLES20.glClearColor((n % 60) / 60f, 0.4f, 0.6f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        egl.swap(win); drain(5_000)
    }
    enc.signalEndOfInputStream(); drain(300_000)
    egl.makeCurrent(); egl.destroySurface(win); enc.stop(); enc.release()
    return out
}

// real H.264 through the real renderer: does the picture wait for a sound that is late?
@RunWith(AndroidJUnit4::class)
class PictureTimingTest {
    private val clip by lazy { encodeClip(300) }

    private fun play(soundUs: Long?, on: Boolean = true): VideoRenderer {
        val frames = clip
        val r = VideoRenderer(InstrumentationRegistry.getInstrumentation().targetContext)
        r.selectDecoders(640, 368, 60, false)
        r.setSurface(Surface(SurfaceTexture(false).apply { setDefaultBufferSize(640, 368) }))
        r.soundDelayUs = { soundUs }; r.lipSync.enabled = on
        r.startSession(); r.setResolution(640, 368)
        val t0 = System.currentTimeMillis()
        frames.forEachIndexed { i, b ->
            val at = t0 + i * 1000L / 30
            Thread.sleep((at - System.currentTimeMillis()).coerceAtLeast(0))
            r.feedFrame(b, at * 1_000_000, false)
        }
        return r
    }

    @Test fun pictureWaitsForLateSound() {
        val r = play(260_000)
        val ms = r.lipSync.pictureUs / 1000
        val n = r.frameCount; val lost = r.droppedFrames
        r.release()
        assertTrue("picture=${ms}ms sound=260ms", ms in 230..290)
        assertEquals(0, lost); assertTrue("frames=$n", n >= clip.size - 12)
    }

    @Test fun offShowsAtOnce() {
        val r = play(260_000, on = false)
        val ms = r.lipSync.pictureUs / 1000
        r.release()
        assertTrue("picture=${ms}ms", ms < 150)
    }

    // stopping mid-stream must not hang, and the next session must play
    @Test fun stopAndRestart() {
        val r = VideoRenderer(InstrumentationRegistry.getInstrumentation().targetContext)
        r.selectDecoders(640, 368, 60, false)
        val frames = clip // encode before the clock starts
        repeat(3) {
            r.soundDelayUs = { 400_000 }
            r.startSession(); r.setResolution(640, 368)
            val net = Thread { frames.take(200).forEach { b -> r.feedFrame(b, System.currentTimeMillis() * 1_000_000, false) } }
            net.start(); Thread.sleep(500)
            val t = System.currentTimeMillis(); r.stopSession()
            val took = System.currentTimeMillis() - t
            assertTrue("stop took ${took}ms", took < 1_500)
            net.join(2_000)
            assertTrue(!net.isAlive)
        }
        r.release()
    }
}
