import android.graphics.Color
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.view.Surface
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.jqssun.airplay.renderer.EglCore
import io.github.jqssun.airplay.renderer.VideoPipeline
import java.nio.ByteBuffer
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// pushes a solid color through the real GL pipeline and reads the result back on the GPU
@RunWith(AndroidJUnit4::class)
class SwapChromaTest {
    private fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also {
        GLES20.glShaderSource(it, src); GLES20.glCompileShader(it)
    }

    private fun through(color: Int, swap: Boolean): List<Int> {
        val egl = EglCore() // 1x1 pbuffer current on this thread
        val tex = IntArray(1); GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        val shown = SurfaceTexture(tex[0]).apply { setDefaultBufferSize(64, 64) }
        val p = VideoPipeline()
        p.setVideoSize(64, 64); p.swapChroma = swap; p.start(); p.setDisplaySurface(Surface(shown))
        Thread {
            val e = EglCore(); val win = e.windowSurface(p.inputSurface!!)
            e.makeCurrent(win)
            repeat(2) {
                GLES20.glClearColor(Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); e.swap(win); Thread.sleep(80)
            }
            e.makeCurrent(); e.destroySurface(win)
        }.apply { start(); join() }
        Thread.sleep(150)
        egl.makeCurrent(); shown.updateTexImage()
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, "void main(){gl_Position=vec4(0.0,0.0,0.0,1.0);gl_PointSize=4.0;}"))
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER,
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float;uniform samplerExternalOES t;void main(){gl_FragColor=texture2D(t,vec2(0.5));}"))
        GLES20.glLinkProgram(prog); GLES20.glUseProgram(prog)
        GLES20.glViewport(0, 0, 1, 1); GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1)
        val b = ByteBuffer.allocateDirect(4)
        GLES20.glReadPixels(0, 0, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
        p.release(); shown.release()
        return (0..2).map { b.get(it).toInt() and 255 }
    }

    private fun near(got: List<Int>, vararg want: Int) =
        assertTrue("got $got want ${want.toList()}", got.zip(want.toList()).all { (g, w) -> kotlin.math.abs(g - w) <= 5 })

    @Test fun offKeepsColor() = near(through(Color.rgb(60, 120, 200), false), 60, 120, 200)
    @Test fun onKeepsGrey() = near(through(Color.rgb(128, 128, 128), true), 128, 128, 128)

    // the Fire TV fault shows blue as orange, so orange in must come out blue
    @Test fun onTurnsOrangeBlue() {
        val (r, _, b) = through(Color.rgb(200, 120, 60), true)
        assertTrue("r=$r b=$b", b > r + 60)
    }
}
