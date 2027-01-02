// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Single-threaded OpenGL ES 2.0 compositor for Android Auto's Surface.
 * Composites an external OES video texture (from ExoPlayer via SurfaceTexture)
 * beneath an alpha-blended Canvas overlay Bitmap (full telemetry or mini-HUD),
 * avoiding "Surface already connected to another producer" crashes forever.
 */
class GlSurfaceCompositor {
    private val glThread = HandlerThread("BimmerDesk-GL").apply { start() }
    private val glHandler = Handler(glThread.looper)

    @Volatile private var carSurface: Surface? = null
    @Volatile private var width = 0
    @Volatile private var height = 0
    @Volatile private var eglFailed = false
    @Volatile private var released = false

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglConfig: EGLConfig? = null

    private var oesProgram = 0
    private var tex2dProgram = 0
    private var oesTexId = 0
    private var overlayTexId = 0

    private var videoSurfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null
    private var onVideoSurfaceReady: ((Surface?) -> Unit)? = null
    @Volatile private var videoFrameAvailable = false
    @Volatile private var lastVideoActive = false
    @Volatile private var lastVideoW = 0
    @Volatile private var lastVideoH = 0
    @Volatile private var lastFillCrop = false
    private var lastOverlayDraw: ((Canvas, Int, Int) -> Unit)? = null

    private var overlayBitmap: Bitmap? = null
    private var overlayCanvas: Canvas? = null

    private val stMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val identityMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    private val quadVertices: FloatBuffer = ByteBuffer
        .allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            // x, y, u, v (triangle strip)
            put(floatArrayOf(
                -1f, -1f, 0f, 0f,
                 1f, -1f, 1f, 0f,
                -1f,  1f, 0f, 1f,
                 1f,  1f, 1f, 1f
            ))
            position(0)
        }

    fun attachCarSurface(
        surface: Surface,
        w: Int,
        h: Int,
        videoSurfaceCallback: (Surface?) -> Unit
    ) {
        onVideoSurfaceReady = videoSurfaceCallback
        glHandler.post {
            if (released) return@post
            carSurface = surface
            width = w.coerceAtLeast(1)
            height = h.coerceAtLeast(1)
            eglFailed = false
            destroyEglSurfaceOnly()
            try {
                if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                    initEglContext()
                    initGlProgramsAndTextures()
                }
                createWindowSurface(surface)
                ensureOverlayBitmap(width, height)
                videoSurface?.let { vs -> onVideoSurfaceReady?.invoke(vs) }
            } catch (_: Exception) {
                eglFailed = true
                onVideoSurfaceReady?.invoke(null)
            }
        }
    }

    fun updateSize(w: Int, h: Int) {
        glHandler.post {
            if (w <= 0 || h <= 0) return@post
            width = w
            height = h
            if (!eglFailed) {
                ensureOverlayBitmap(w, h)
            }
        }
    }

    fun detachCarSurface() {
        val cb = onVideoSurfaceReady
        onVideoSurfaceReady = null
        cb?.invoke(null)
        glHandler.post {
            carSurface = null
            destroyEglSurfaceOnly()
        }
    }

    fun renderFrame(
        videoActive: Boolean,
        videoWidth: Int,
        videoHeight: Int,
        fillCrop: Boolean = false,
        drawOverlay: (Canvas, Int, Int) -> Unit
    ) {
        lastVideoActive = videoActive
        lastVideoW = videoWidth
        lastVideoH = videoHeight
        lastFillCrop = fillCrop
        lastOverlayDraw = drawOverlay

        glHandler.post {
            if (released) return@post
            val s = carSurface ?: return@post
            if (!s.isValid || width <= 0 || height <= 0) return@post

            if (eglFailed) {
                if (!videoActive) {
                    try {
                        val c = s.lockCanvas(null)
                        try {
                            drawOverlay(c, width, height)
                        } finally {
                            s.unlockCanvasAndPost(c)
                        }
                    } catch (_: Exception) {}
                }
                return@post
            }

            if (eglSurface == EGL14.EGL_NO_SURFACE) return@post
            try {
                ensureOverlayBitmap(width, height)
                val bmp = overlayBitmap ?: return@post
                val c = overlayCanvas ?: return@post

                if (videoActive) {
                    c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                } else {
                    c.drawColor(Color.BLACK)
                }
                drawOverlay(c, width, height)

                drawGlScene(bmp, videoActive, videoWidth, videoHeight, fillCrop, updateTexImage = true)
            } catch (_: Exception) {}
        }
    }

    fun release() {
        released = true
        val cb = onVideoSurfaceReady
        onVideoSurfaceReady = null
        cb?.invoke(null)
        glHandler.post {
            carSurface = null
            videoSurface?.release()
            videoSurface = null
            videoSurfaceTexture?.release()
            videoSurfaceTexture = null
            overlayBitmap?.recycle()
            overlayBitmap = null
            overlayCanvas = null
            if (oesProgram != 0) { GLES20.glDeleteProgram(oesProgram); oesProgram = 0 }
            if (tex2dProgram != 0) { GLES20.glDeleteProgram(tex2dProgram); tex2dProgram = 0 }
            val texIds = intArrayOf(oesTexId, overlayTexId).filter { it != 0 }.toIntArray()
            if (texIds.isNotEmpty()) GLES20.glDeleteTextures(texIds.size, texIds, 0)
            oesTexId = 0
            overlayTexId = 0
            destroyEglSurfaceOnly()
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglTerminate(eglDisplay)
                eglDisplay = EGL14.EGL_NO_DISPLAY
            }
            glThread.quitSafely()
        }
    }

    private fun drawGlScene(
        overlayBmp: Bitmap,
        videoActive: Boolean,
        videoW: Int,
        videoH: Int,
        fillCrop: Boolean,
        updateTexImage: Boolean
    ) {
        if (eglSurface == EGL14.EGL_NO_SURFACE) return
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return

        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val st = videoSurfaceTexture
        if (updateTexImage && st != null && videoFrameAvailable) {
            try {
                st.updateTexImage()
                st.getTransformMatrix(stMatrix)
                videoFrameAvailable = false
            } catch (_: Exception) {}
        }

        if (videoActive && st != null) {
            Matrix.setIdentityM(mvpMatrix, 0)
            if (videoW > 0 && videoH > 0 && width > 0 && height > 0) {
                val screenAspect = width.toFloat() / height.toFloat()
                val videoAspect = videoW.toFloat() / videoH.toFloat()
                if (!fillCrop) {
                    if (videoAspect > screenAspect) {
                        Matrix.scaleM(mvpMatrix, 0, 1f, screenAspect / videoAspect, 1f)
                    } else {
                        Matrix.scaleM(mvpMatrix, 0, videoAspect / screenAspect, 1f, 1f)
                    }
                } else {
                    if (videoAspect > screenAspect) {
                        Matrix.scaleM(mvpMatrix, 0, videoAspect / screenAspect, 1f, 1f)
                    } else {
                        Matrix.scaleM(mvpMatrix, 0, 1f, screenAspect / videoAspect, 1f)
                    }
                }
            }
            GLES20.glDisable(GLES20.GL_BLEND)
            drawQuad(oesProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId, mvpMatrix, stMatrix)
        }

        // Upload & draw Canvas overlay bitmap (flip Y for Android Bitmap -> OpenGL)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, overlayBmp, 0)

        Matrix.setIdentityM(mvpMatrix, 0)
        Matrix.scaleM(mvpMatrix, 0, 1f, -1f, 1f)
        if (videoActive) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        } else {
            GLES20.glDisable(GLES20.GL_BLEND)
        }
        drawQuad(tex2dProgram, GLES20.GL_TEXTURE_2D, overlayTexId, mvpMatrix, identityMatrix)

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun drawQuad(
        program: Int,
        texTarget: Int,
        texId: Int,
        mvp: FloatArray,
        texMat: FloatArray
    ) {
        GLES20.glUseProgram(program)
        val aPos = GLES20.glGetAttribLocation(program, "aPos")
        val aTex = GLES20.glGetAttribLocation(program, "aTex")
        val uMvp = GLES20.glGetUniformLocation(program, "uMvp")
        val uTexMat = GLES20.glGetUniformLocation(program, "uTexMat")
        val uTex = GLES20.glGetUniformLocation(program, "uTex")

        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        quadVertices.position(2)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(uTexMat, 1, false, texMat, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(texTarget, texId)
        GLES20.glUniform1i(uTex, 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
    }

    private fun ensureOverlayBitmap(w: Int, h: Int) {
        val existing = overlayBitmap
        if (existing != null && !existing.isRecycled && existing.width == w && existing.height == h) return
        existing?.recycle()
        val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        overlayBitmap = bmp
        overlayCanvas = Canvas(bmp)
    }

    private fun initEglContext() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) error("No EGL display")
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) error("eglInitialize failed")

        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0)
        val cfg = configs[0] ?: error("No EGL config")
        eglConfig = cfg

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) error("eglCreateContext failed")
    }

    private fun createWindowSurface(surface: Surface) {
        val cfg = eglConfig ?: error("Missing EGL config")
        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg, surface, surfAttribs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) error("eglCreateWindowSurface failed")
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            error("eglMakeCurrent failed")
        }
        if (videoSurfaceTexture == null) {
            Matrix.setIdentityM(stMatrix, 0)
            val st = SurfaceTexture(oesTexId)
            st.setOnFrameAvailableListener({
                videoFrameAvailable = true
                val bmp = overlayBitmap
                if (lastVideoActive && bmp != null && !released && eglSurface != EGL14.EGL_NO_SURFACE) {
                    try {
                        drawGlScene(bmp, true, lastVideoW, lastVideoH, lastFillCrop, updateTexImage = true)
                    } catch (_: Exception) {}
                }
            }, glHandler)
            videoSurfaceTexture = st
            videoSurface = Surface(st)
        }
    }

    private fun destroyEglSurfaceOnly() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun initGlProgramsAndTextures() {
        val pbuffer = EGL14.eglCreatePbufferSurface(
            eglDisplay,
            eglConfig,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
            0
        )
        EGL14.eglMakeCurrent(eglDisplay, pbuffer, pbuffer, eglContext)

        val vsh = """
            attribute vec4 aPos;
            attribute vec2 aTex;
            uniform mat4 uMvp;
            uniform mat4 uTexMat;
            varying vec2 vTex;
            void main() {
                gl_Position = uMvp * aPos;
                vTex = (uTexMat * vec4(aTex, 0.0, 1.0)).xy;
            }
        """.trimIndent()

        val fshOes = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTex;
            uniform samplerExternalOES uTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """.trimIndent()

        val fsh2d = """
            precision mediump float;
            varying vec2 vTex;
            uniform sampler2D uTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """.trimIndent()

        oesProgram = buildProgram(vsh, fshOes)
        tex2dProgram = buildProgram(vsh, fsh2d)

        val tex = IntArray(2)
        GLES20.glGenTextures(2, tex, 0)
        oesTexId = tex[0]
        overlayTexId = tex[1]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(eglDisplay, pbuffer)
    }

    private fun buildProgram(vsCode: String, fsCode: String): Int {
        val vs = GLES20.glCreateShader(GLES20.GL_VERTEX_SHADER).also {
            GLES20.glShaderSource(it, vsCode)
            GLES20.glCompileShader(it)
        }
        val fs = GLES20.glCreateShader(GLES20.GL_FRAGMENT_SHADER).also {
            GLES20.glShaderSource(it, fsCode)
            GLES20.glCompileShader(it)
        }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs)
            GLES20.glAttachShader(it, fs)
            GLES20.glLinkProgram(it)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
        }
    }
}
