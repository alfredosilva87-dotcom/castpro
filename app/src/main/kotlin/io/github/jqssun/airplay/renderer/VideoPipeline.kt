package io.github.jqssun.airplay.renderer

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

// decodes into an app-owned SurfaceTexture that outlives display surface
// gl thread blits it to any surface attached, so fullscreen toggles re-point display without restarting codec
class VideoPipeline {

    private val lock = Object()
    private var thread: Thread? = null
    @Volatile private var running = false

    private var egl: EglCore? = null
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var winW = 0
    private var winH = 0

    private var oesTex = 0
    private var program = 0
    private var aPos = 0
    private var aTex = 0
    private var uTexMatrix = 0
    private var uSwap = 0
    private var uHide = 0
    private var uPicMatrix = 0
    private var uCell = 0
    @Volatile var swapChroma = false
    // a part nobody may read; drawn as a coarse blur. A still source sends no frame, so redraw at once
    @Volatile var hide: Area? = null
        set(v) { if (field != v) { field = v; synchronized(lock) { redraw = true; lock.notifyAll() } } }
    private var redraw = false
    private val texMatrix = FloatArray(16)
    private var hasFrame = false

    private var surfaceTexture: SurfaceTexture? = null
    var inputSurface: Surface? = null; private set

    @Volatile private var frameAvailable = false
    private var pendingDisplay: Surface? = null
    private var displayDirty = false
    @Volatile private var videoW = 0
    @Volatile private var videoH = 0

    fun start() = synchronized(lock) {
        if (running) return@synchronized
        running = true
        thread = Thread({ _loop() }, "VideoPipeline").also { it.start() }
        while (inputSurface == null && running) lock.wait()
    }

    fun setDisplaySurface(surface: Surface?) = synchronized(lock) {
        pendingDisplay = surface
        displayDirty = true
        lock.notifyAll()
    }

    fun setVideoSize(w: Int, h: Int) {
        videoW = w
        videoH = h
        surfaceTexture?.setDefaultBufferSize(w, h)
    }

    fun release() {
        synchronized(lock) {
            if (!running) return
            running = false
            lock.notifyAll()
        }
        thread?.join()
        thread = null
    }

    private fun _loop() {
        try {
            egl = EglCore()
            _initGl()
        } catch (e: Exception) {
            Log.e(TAG, "GL init failed", e)
            synchronized(lock) { running = false; lock.notifyAll() }
            return
        }
        Matrix.setIdentityM(texMatrix, 0)
        synchronized(lock) {
            inputSurface = Surface(surfaceTexture)
            lock.notifyAll()
        }
        while (true) {
            var newDisplay: Surface? = null
            var displayChanged = false
            var doFrame = false
            var again = false
            synchronized(lock) {
                while (running && !frameAvailable && !displayDirty && !redraw) lock.wait()
                again = redraw; redraw = false
                if (running && displayDirty) {
                    newDisplay = pendingDisplay
                    displayChanged = true
                    displayDirty = false
                }
                if (running && frameAvailable) {
                    frameAvailable = false
                    doFrame = true
                }
            }
            if (!running) break
            if (displayChanged) _bindDisplay(newDisplay)
            if (doFrame) _consumeAndDraw()
            else if (again && hasFrame && window != EGL14.EGL_NO_SURFACE) { egl?.makeCurrent(window); _render() }
        }
        _releaseGl()
    }

    private fun _bindDisplay(surface: Surface?) {
        val egl = egl ?: return
        if (window != EGL14.EGL_NO_SURFACE) {
            egl.makeCurrent()
            egl.destroySurface(window)
            window = EGL14.EGL_NO_SURFACE
        }
        if (surface == null || !surface.isValid) return
        window = egl.windowSurface(surface)
        if (window == EGL14.EGL_NO_SURFACE) {
            Log.w(TAG, "eglCreateWindowSurface failed: ${EGL14.eglGetError()}")
            return
        }
        egl.makeCurrent(window)
        winW = egl.query(window, EGL14.EGL_WIDTH)
        winH = egl.query(window, EGL14.EGL_HEIGHT)
        // an idle source sends no new frames, so repaint last one or new surface stays black
        if (hasFrame) _render()
    }

    private fun _consumeAndDraw() {
        val st = surfaceTexture ?: return
        val egl = egl ?: return
        if (window == EGL14.EGL_NO_SURFACE) {
            // no display: keep consuming so decoder doesn't stall
            egl.makeCurrent()
            st.updateTexImage()
            hasFrame = true
            return
        }
        egl.makeCurrent(window)
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        hasFrame = true
        _render()
    }

    private fun _render() {
        GLES20.glViewport(0, 0, winW, winH)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
        GLES20.glUniform1f(uSwap, if (swapChroma) 1f else 0f)
        GLES20.glUniformMatrix4fv(uPicMatrix, 1, false, texMatrix, 0)
        val h = hide
        if (h == null) GLES20.glUniform4f(uHide, 2f, 2f, 2f, 2f) else GLES20.glUniform4f(uHide, h.left, h.top, h.right, h.bottom)
        GLES20.glUniform2f(uCell, (CELL * videoH / videoW.coerceAtLeast(1)).coerceIn(CELL / 3, CELL * 3), CELL)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, POS)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, TEX)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
        egl?.swap(window)
    }

    private fun _initGl() {
        program = _buildProgram()
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aTex = GLES20.glGetAttribLocation(program, "aTex")
        uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
        uSwap = GLES20.glGetUniformLocation(program, "uSwap")
        uPicMatrix = GLES20.glGetUniformLocation(program, "uPicMatrix")
        uHide = GLES20.glGetUniformLocation(program, "uHide")
        uCell = GLES20.glGetUniformLocation(program, "uCell")
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        oesTex = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        surfaceTexture = SurfaceTexture(oesTex).also {
            if (videoW > 0 && videoH > 0) it.setDefaultBufferSize(videoW, videoH)
            it.setOnFrameAvailableListener {
                synchronized(lock) { frameAvailable = true; lock.notifyAll() }
            }
        }
    }

    private fun _buildProgram(): Int {
        val vs = _shader(GLES20.GL_VERTEX_SHADER, VERT)
        val fs = _shader(GLES20.GL_FRAGMENT_SHADER, FRAG)
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs)
            GLES20.glAttachShader(it, fs)
            GLES20.glLinkProgram(it)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
        }
    }

    private fun _shader(type: Int, src: String): Int {
        return GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src)
            GLES20.glCompileShader(it)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) Log.e(TAG, "shader compile failed: ${GLES20.glGetShaderInfoLog(it)}")
        }
    }

    private fun _releaseGl() {
        surfaceTexture?.release()
        surfaceTexture = null
        inputSurface?.release()
        inputSurface = null
        egl?.let {
            if (window != EGL14.EGL_NO_SURFACE) it.destroySurface(window)
            it.close()
        }
        egl = null
        window = EGL14.EGL_NO_SURFACE
    }

    companion object {
        private const val TAG = "VideoPipeline"
        private const val CELL = 0.07f // of the height: far larger than any text

        private val POS = _fb(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val TEX = _fb(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

        private fun _fb(a: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer().apply { put(a); position(0) }

        private const val VERT =
            "attribute vec2 aPos;\n" +
            "attribute vec2 aTex;\n" +
            "uniform mat4 uTexMatrix;\n" +
            "varying vec2 vTex;\n" +
            "varying vec2 vPic;\n" +
            "void main() {\n" +
            "  vPic = vec2(aTex.x, 1.0 - aTex.y);\n" +
            "  gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "  vTex = (uTexMatrix * vec4(aTex, 0.0, 1.0)).xy;\n" +
            "}\n"

        private const val FRAG =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTex;\n" +
            "uniform samplerExternalOES sTex;\n" +
            "uniform float uSwap;\n" +
            "varying vec2 vPic;\n" +
            "uniform mat4 uPicMatrix;\n" + // not uTexMatrix: the vertex shader has that one in another precision
            "uniform vec4 uHide;\n" +
            "uniform vec2 uCell;\n" +
            "vec3 at(vec2 p) {\n" +
            "  p = clamp(p, 0.004, 0.996);\n" +
            "  return texture2D(sTex, (uPicMatrix * vec4(p.x, 1.0 - p.y, 0.0, 1.0)).xy).rgb;\n" +
            "}\n" +
            "vec3 node(vec2 n) {\n" +
            "  vec2 p = n * uCell; vec2 d = uCell * 0.27;\n" +
            "  return (at(p + d) + at(p - d) + at(p + vec2(d.x, -d.y)) + at(p + vec2(-d.x, d.y))) * 0.25;\n" +
            "}\n" +
            "void main() {\n" +
            "  vec4 c = texture2D(sTex, vTex);\n" +
            // 1 inside, fading out just beyond the edge so that nothing inside shows through
            "  vec2 out2 = max(max(uHide.xy - vPic, vPic - uHide.zw), 0.0);\n" +
            "  float k = 1.0 - clamp(max(out2.x, out2.y) / 0.02, 0.0, 1.0);\n" +
            "  if (k > 0.0) {\n" +
            "    vec2 g = vPic / uCell; vec2 n = floor(g); vec2 f = g - n; f = f * f * (3.0 - 2.0 * f);\n" +
            "    vec3 b = mix(mix(node(n), node(n + vec2(1.0, 0.0)), f.x), mix(node(n + vec2(0.0, 1.0)), node(n + vec2(1.0, 1.0)), f.x), f.y);\n" +
            "    c.rgb = mix(c.rgb, b * 0.72, k);\n" +
            "  }\n" +
            "  if (uSwap > 0.5) {\n" +
            // RGB -> BT.709 YCbCr, swap the chroma pair, back to RGB
            "    float y = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));\n" +
            "    float cr = (c.b - y) / 1.8556;\n" +
            "    float cb = (c.r - y) / 1.5748;\n" +
            "    c.rgb = clamp(vec3(y + 1.5748 * cr, y - 0.18732 * cb - 0.46812 * cr, y + 1.8556 * cb), 0.0, 1.0);\n" +
            "  }\n" +
            "  gl_FragColor = c;\n" +
            "}\n"
    }
}
