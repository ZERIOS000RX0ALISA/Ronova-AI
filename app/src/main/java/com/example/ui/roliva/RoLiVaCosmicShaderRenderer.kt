package com.example.ui.roliva

import android.app.ActivityManager
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.os.Build
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.domain.roliva.RoLiVaState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.egl.EGLSurface
import kotlin.math.min

class RoLiVaShaderUniformState {
    @Volatile var targetStateValue: Float = 0f
    @Volatile var targetAudioIn: Float = 0f
    @Volatile var targetAudioOut: Float = 0f
    @Volatile var targetExitProgress: Float = 0f
}

object RoLiVaShaderShaders {
    const val EXIT_DURATION_MS = 650L

    const val COSMIC_LIQUID_VERTEX_SHADER = """
        attribute vec2 a_position;
        void main() {
            gl_Position = vec4(a_position, 0.0, 1.0);
        }
    """

    const val COSMIC_LIQUID_FRAGMENT_SHADER = """
        precision highp float;

        uniform float u_time;
        uniform vec2 u_resolution;
        uniform float u_state;
        uniform float u_audio_in;
        uniform float u_audio_out;
        uniform float u_exit_progress;

        float hash(vec2 p) {
            p = fract(p * vec2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float noise(vec2 p) {
            vec2 i = floor(p);
            vec2 f = fract(p);
            vec2 u = f * f * (3.0 - 2.0 * f);
            float a = hash(i);
            float b = hash(i + vec2(1.0, 0.0));
            float c = hash(i + vec2(0.0, 1.0));
            float d = hash(i + vec2(1.0, 1.0));
            return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
        }

        float fbm(vec2 p) {
            float v = 0.0;
            float amp = 0.5;
            mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
            for (int i = 0; i < 4; i++) {
                v += amp * noise(p);
                p = rot * p * 2.02 + vec2(1.7, 9.2);
                amp *= 0.5;
            }
            return v;
        }

        vec2 rotate2d(vec2 p, float a) {
            float c = cos(a);
            float s = sin(a);
            return vec2(c * p.x - s * p.y, s * p.x + c * p.y);
        }

        void main() {
            vec2 uv = (gl_FragCoord.xy - 0.5 * u_resolution.xy) / min(u_resolution.x, u_resolution.y);
            float r = length(uv);
            float angle = atan(uv.y, uv.x);

            // Exit singularity collapse (650ms)
            float exitT = clamp(u_exit_progress, 0.0, 1.0);
            float isExiting = smoothstep(2.05, 2.75, u_state);
            float collapseCompression = 1.0 + isExiting * smoothstep(0.0, 0.42, exitT) * 5.2;
            vec2 workUv = uv * collapseCompression;
            float workR = length(workUv);

            // State weights across 0.0 (Ready), 1.0 (Listening), 2.0 (Thinking/Speaking)
            float readyWeight = 1.0 - smoothstep(0.0, 0.95, u_state);
            float listenWeight = smoothstep(0.05, 0.95, u_state) * (1.0 - smoothstep(1.05, 1.95, u_state));
            float blackHoleWeight = smoothstep(1.05, 1.95, u_state) * (1.0 - isExiting * smoothstep(0.35, 0.8, exitT));

            // 0.0 READY: serene breathing deep-crimson cosmic nebula core
            float breath = 0.5 + 0.5 * sin(u_time * 1.4);
            float readyNoise = fbm(workUv * 3.1 + vec2(u_time * 0.12, -u_time * 0.09));
            float readyCore = exp(-workR * (4.2 - 0.7 * breath)) * (0.55 + 0.65 * readyNoise);
            float readyHalo = exp(-abs(workR - 0.24) * 14.0) * (0.28 + 0.22 * breath) * readyNoise;
            vec3 readyColor = vec3(0.75, 0.08, 0.12) * readyCore + vec3(0.95, 0.28, 0.16) * readyHalo;

            // 1.0 LISTENING: layered FBM liquid plasma filaments reacting to u_audio_in
            float audioDriveIn = clamp(u_audio_in, 0.0, 1.0);
            float swirlSpeed = 0.55 + audioDriveIn * 1.65;
            vec2 swirled = rotate2d(workUv, swirlSpeed * u_time * 0.45 - workR * (2.2 + audioDriveIn * 2.5));
            float warpA = fbm(swirled * 3.4 + vec2(u_time * 0.35, -u_time * 0.24));
            float warpB = fbm(swirled * 5.6 + vec2(warpA * 2.1, -u_time * 0.42));
            float filament = smoothstep(0.38, 0.78, warpB);
            float radialMask = exp(-workR * (2.4 - audioDriveIn * 0.75));
            float plasmaRing = exp(-abs(workR - (0.26 + 0.08 * audioDriveIn + 0.06 * warpA)) * 11.0);
            vec3 plasmaCrimson = vec3(0.86, 0.12, 0.15);
            vec3 plasmaAmber = vec3(0.98, 0.58, 0.08);
            vec3 plasmaHot = vec3(1.00, 0.96, 0.90);
            vec3 listenColor = mix(plasmaCrimson, plasmaAmber, filament) * (radialMask * 1.2 + plasmaRing * 0.95)
                + plasmaHot * pow(filament * radialMask, 2.2) * (0.65 + audioDriveIn * 1.35);

            // 2.0 THINKING & SPEAKING: tilted Interstellar-inspired gravitational-lensing accretion disk
            float audioDriveOut = clamp(u_audio_out, 0.0, 1.0);
            vec2 bhUv = rotate2d(workUv, -0.314); // -18 deg tilt
            float horizonR = 0.175 - 0.012 * audioDriveOut;

            // Main equatorial elliptical disk + gravitational lensing upper/lower warped halo
            vec2 diskCoord = vec2(bhUv.x, bhUv.y * 2.85);
            float diskR = length(diskCoord);
            float diskAngle = atan(diskCoord.y, diskCoord.x);
            float keplerSpin = u_time * (1.35 + audioDriveOut * 1.9) / max(diskR, 0.16);
            float diskNoise = fbm(vec2(diskR * 10.5 - u_time * 0.4, diskAngle * 2.5 + keplerSpin));
            float diskStreak = 0.45 + 0.55 * sin(diskAngle * 3.0 + keplerSpin + diskNoise * 4.5);
            float diskBand = exp(-abs(diskR - 0.30) * 11.0) * smoothstep(horizonR * 0.95, horizonR + 0.06, diskR);
            float doppler = 0.72 + 0.42 * (bhUv.x / max(length(bhUv), 0.15));

            // Lensed secondary photon halo curving above and below Event Horizon
            float lensR = length(vec2(bhUv.x, bhUv.y * 1.08));
            float lensArc = exp(-abs(lensR - (horizonR + 0.042)) * 22.0) * smoothstep(0.02, 0.18, abs(bhUv.y));
            float lensNoise = fbm(vec2(angle * 3.0 - u_time * 0.9, lensR * 14.0));

            // Razor-sharp white-gold photon ring
            float photonRing = exp(-abs(workR - (horizonR + 0.010)) * 58.0) * (0.95 + 0.65 * audioDriveOut);

            // Subtle drifting starlight outside horizon
            vec2 starGrid = fract(uv * 16.0 + vec2(u_time * 0.015, -u_time * 0.01)) - 0.5;
            vec2 starCell = floor(uv * 16.0 + vec2(u_time * 0.015, -u_time * 0.01));
            float starSeed = hash(starCell);
            float starMask = step(0.955, starSeed) * smoothstep(horizonR + 0.08, horizonR + 0.25, r);
            float starDot = exp(-length(starGrid) * 18.0) * (0.5 + 0.5 * sin(u_time * 2.5 + starSeed * 31.0));

            vec3 diskColor = mix(vec3(0.84, 0.14, 0.12), vec3(0.98, 0.64, 0.14), clamp(diskNoise * 1.25, 0.0, 1.0));
            vec3 bhColor = diskColor * diskBand * diskStreak * doppler * (1.2 + audioDriveOut * 1.35)
                + vec3(0.98, 0.55, 0.16) * lensArc * (0.65 + 0.7 * lensNoise) * (1.0 + audioDriveOut * 0.9)
                + vec3(1.00, 0.96, 0.84) * photonRing
                + vec3(1.00, 0.93, 0.85) * starDot * starMask * 0.9;

            // Pitch-black central Event Horizon occlusion
            float horizonCut = smoothstep(horizonR - 0.008, horizonR + 0.012, workR);
            bhColor *= horizonCut;

            vec3 color = readyColor * readyWeight
                + listenColor * listenWeight
                + bhColor * blackHoleWeight;

            // 3.0 EXIT: Singularity pinpoint + crimson-white shockwave bloom + smooth dissolve
            float outAlpha = 1.0;
            if (isExiting > 0.001) {
                float implosion = smoothstep(0.0, 0.38, exitT);
                float flash = exp(-pow((exitT - 0.40) * 6.5, 2.0));
                float singularity = exp(-r * mix(4.0, 26.0, implosion)) * (0.4 + 2.2 * flash);
                float waveR = smoothstep(0.32, 0.92, exitT) * 0.82;
                float shockwave = exp(-abs(r - waveR) * 28.0) * (1.0 - smoothstep(0.45, 1.0, exitT));
                vec3 shockColor = mix(vec3(1.0, 0.95, 0.90), vec3(0.90, 0.14, 0.18), smoothstep(0.35, 0.85, exitT));
                float dissolve = 1.0 - smoothstep(0.60, 1.0, exitT);
                color = (color * (1.0 - implosion * 0.75) + vec3(1.0, 0.96, 0.88) * singularity + shockColor * shockwave * 1.45) * dissolve;
                outAlpha = dissolve;
            }

            // Pure OLED black vignette edges
            float edgeFade = 1.0 - smoothstep(0.44, 0.68, r);
            color *= edgeFade;

            gl_FragColor = vec4(clamp(color, 0.0, 1.0), clamp(outAlpha, 0.0, 1.0));
        }
    """

    fun isOpenGlEs20Supported(context: Context): Boolean {
        if (Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) {
            return false
        }
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            (am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0) >= 0x20000
        }.getOrDefault(false)
    }

    fun stateToFloat(state: RoLiVaState): Float {
        return when (state) {
            RoLiVaState.READY -> 0f
            RoLiVaState.LISTENING -> 1f
            RoLiVaState.THINKING, RoLiVaState.SPEAKING -> 2f
            RoLiVaState.EXITING -> 3f
        }
    }
}

private class RoLiVaCosmicGlRenderer(
    private val uniformState: RoLiVaShaderUniformState,
    private val onCompileFailed: () -> Unit
) {
    private var programId: Int = 0
    private var positionHandle: Int = -1
    private var uTimeHandle: Int = -1
    private var uResolutionHandle: Int = -1
    private var uStateHandle: Int = -1
    private var uAudioInHandle: Int = -1
    private var uAudioOutHandle: Int = -1
    private var uExitProgressHandle: Int = -1

    private var widthPx: Float = 1f
    private var heightPx: Float = 1f
    private var startTimeNs: Long = 0L
    private var lastFrameNs: Long = 0L
    private var smoothedState: Float = 0f
    private var smoothedAudioIn: Float = 0f
    private var smoothedAudioOut: Float = 0f
    private var compileFailed: Boolean = false

    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    fun onSurfaceCreated(): Boolean {
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        startTimeNs = SystemClock.elapsedRealtimeNanos()
        lastFrameNs = startTimeNs

        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, RoLiVaShaderShaders.COSMIC_LIQUID_VERTEX_SHADER)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, RoLiVaShaderShaders.COSMIC_LIQUID_FRAGMENT_SHADER)
        if (vShader == 0 || fShader == 0) {
            compileFailed = true
            onCompileFailed()
            return false
        }

        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vShader)
        GLES20.glAttachShader(prog, fShader)
        GLES20.glLinkProgram(prog)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            GLES20.glDeleteProgram(prog)
            compileFailed = true
            onCompileFailed()
            return false
        }

        programId = prog
        positionHandle = GLES20.glGetAttribLocation(prog, "a_position")
        uTimeHandle = GLES20.glGetUniformLocation(prog, "u_time")
        uResolutionHandle = GLES20.glGetUniformLocation(prog, "u_resolution")
        uStateHandle = GLES20.glGetUniformLocation(prog, "u_state")
        uAudioInHandle = GLES20.glGetUniformLocation(prog, "u_audio_in")
        uAudioOutHandle = GLES20.glGetUniformLocation(prog, "u_audio_out")
        uExitProgressHandle = GLES20.glGetUniformLocation(prog, "u_exit_progress")
        return true
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        widthPx = width.coerceAtLeast(1).toFloat()
        heightPx = height.coerceAtLeast(1).toFloat()
        GLES20.glViewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
    }

    fun onDrawFrame() {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (compileFailed || programId == 0) return

        val nowNs = SystemClock.elapsedRealtimeNanos()
        val dt = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = nowNs
        val elapsedSec = ((nowNs - startTimeNs) / 1_000_000_000f).coerceAtLeast(0f)

        val stateSpeed = if (uniformState.targetStateValue >= 2.5f) 14f else 4.2f
        smoothedState += (uniformState.targetStateValue - smoothedState) * min(1f, dt * stateSpeed)
        smoothedAudioIn += (uniformState.targetAudioIn - smoothedAudioIn) * min(1f, dt * 14f)
        smoothedAudioOut += (uniformState.targetAudioOut - smoothedAudioOut) * min(1f, dt * 14f)

        GLES20.glUseProgram(programId)
        GLES20.glUniform1f(uTimeHandle, elapsedSec)
        GLES20.glUniform2f(uResolutionHandle, widthPx, heightPx)
        GLES20.glUniform1f(uStateHandle, smoothedState)
        GLES20.glUniform1f(uAudioInHandle, smoothedAudioIn)
        GLES20.glUniform1f(uAudioOutHandle, smoothedAudioOut)
        GLES20.glUniform1f(uExitProgressHandle, uniformState.targetExitProgress)

        quadBuffer.position(0)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, quadBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(positionHandle)
    }

    fun release() {
        if (programId != 0) {
            runCatching { GLES20.glDeleteProgram(programId) }
            programId = 0
        }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    companion object {
        private val QUAD_COORDS = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )
    }
}

private class RoLiVaCosmicTextureView(
    context: Context,
    private val uniformState: RoLiVaShaderUniformState,
    private val onShaderUnavailable: () -> Unit
) : TextureView(context), TextureView.SurfaceTextureListener {

    private var renderThread: GlRenderThread? = null
    @Volatile private var isPaused = false

    init {
        isOpaque = false
        isClickable = false
        isFocusable = false
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        stopRenderThread()
        val thread = GlRenderThread(surface, width, height)
        renderThread = thread
        thread.start()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderThread?.updateSize(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stopRenderThread()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    fun onHostResume() {
        isPaused = false
        renderThread?.setPaused(false)
    }

    fun onHostPause() {
        isPaused = true
        renderThread?.setPaused(true)
    }

    fun release() {
        stopRenderThread()
    }

    private fun stopRenderThread() {
        val thread = renderThread
        renderThread = null
        thread?.requestExitAndWait()
    }

    private inner class GlRenderThread(
        private val surfaceTexture: SurfaceTexture,
        initialWidth: Int,
        initialHeight: Int
    ) : Thread("RoLiVaGlThread") {

        private val lock = Object()
        @Volatile private var shouldExit = false
        @Volatile private var paused = isPaused
        @Volatile private var width = initialWidth.coerceAtLeast(1)
        @Volatile private var height = initialHeight.coerceAtLeast(1)
        @Volatile private var sizeChanged = true

        fun updateSize(w: Int, h: Int) {
            synchronized(lock) {
                width = w.coerceAtLeast(1)
                height = h.coerceAtLeast(1)
                sizeChanged = true
                lock.notifyAll()
            }
        }

        fun setPaused(value: Boolean) {
            synchronized(lock) {
                paused = value
                lock.notifyAll()
            }
        }

        fun requestExitAndWait() {
            synchronized(lock) {
                shouldExit = true
                lock.notifyAll()
            }
            runCatching { join(500L) }
        }

        override fun run() {
            val egl = EGLContext.getEGL() as? EGL10
            if (egl == null) {
                post { onShaderUnavailable() }
                return
            }
            val display: EGLDisplay = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
            if (display === EGL10.EGL_NO_DISPLAY || !egl.eglInitialize(display, IntArray(2))) {
                post { onShaderUnavailable() }
                return
            }

            val configSpec = intArrayOf(
                EGL10.EGL_RENDERABLE_TYPE, 4, // EGL_OPENGL_ES2_BIT
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 0,
                EGL10.EGL_STENCIL_SIZE, 0,
                EGL10.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!egl.eglChooseConfig(display, configSpec, configs, 1, numConfigs) || numConfigs[0] <= 0) {
                egl.eglTerminate(display)
                post { onShaderUnavailable() }
                return
            }
            val eglConfig = configs[0]!!
            val ctxAttribs = intArrayOf(0x3098, 2, EGL10.EGL_NONE) // EGL_CONTEXT_CLIENT_VERSION = 2
            val eglContext: EGLContext = egl.eglCreateContext(display, eglConfig, EGL10.EGL_NO_CONTEXT, ctxAttribs)
            if (eglContext === EGL10.EGL_NO_CONTEXT) {
                egl.eglTerminate(display)
                post { onShaderUnavailable() }
                return
            }

            val eglSurface: EGLSurface = egl.eglCreateWindowSurface(display, eglConfig, surfaceTexture, null)
            if (eglSurface === EGL10.EGL_NO_SURFACE || !egl.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) {
                egl.eglDestroyContext(display, eglContext)
                egl.eglTerminate(display)
                post { onShaderUnavailable() }
                return
            }

            val renderer = RoLiVaCosmicGlRenderer(
                uniformState = uniformState,
                onCompileFailed = { post { onShaderUnavailable() } }
            )
            if (!renderer.onSurfaceCreated()) {
                cleanupEgl(egl, display, eglSurface, eglContext, renderer)
                return
            }

            try {
                while (!shouldExit) {
                    var currentW: Int
                    var currentH: Int
                    var needsResize: Boolean
                    synchronized(lock) {
                        while (paused && !shouldExit) {
                            runCatching { lock.wait(250L) }
                        }
                        if (shouldExit) return
                        currentW = width
                        currentH = height
                        needsResize = sizeChanged
                        sizeChanged = false
                    }
                    if (needsResize) {
                        renderer.onSurfaceChanged(currentW, currentH)
                    }
                    val frameStartNs = SystemClock.elapsedRealtimeNanos()
                    renderer.onDrawFrame()
                    egl.eglSwapBuffers(display, eglSurface)
                    val frameElapsedMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L
                    val sleepMs = 16L - frameElapsedMs
                    if (sleepMs > 1L) {
                        runCatching { sleep(sleepMs) }
                    }
                }
            } finally {
                cleanupEgl(egl, display, eglSurface, eglContext, renderer)
            }
        }

        private fun cleanupEgl(
            egl: EGL10,
            display: EGLDisplay,
            surface: EGLSurface,
            context: EGLContext,
            renderer: RoLiVaCosmicGlRenderer
        ) {
            renderer.release()
            runCatching {
                egl.eglMakeCurrent(display, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT)
            }
            runCatching { egl.eglDestroySurface(display, surface) }
            runCatching { egl.eglDestroyContext(display, context) }
            runCatching { egl.eglTerminate(display) }
        }
    }
}

@Composable
fun RoLiVaCosmicShaderView(
    sessionState: RoLiVaState,
    micRms: Float,
    ttsAmplitude: Float,
    exitProgress: Float,
    onShaderUnavailable: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uniformState = remember { RoLiVaShaderUniformState() }

    SideEffect {
        uniformState.targetStateValue = RoLiVaShaderShaders.stateToFloat(sessionState)
        uniformState.targetAudioIn = micRms.coerceIn(0f, 1f)
        uniformState.targetAudioOut = ttsAmplitude.coerceIn(0f, 1f)
        uniformState.targetExitProgress = exitProgress.coerceIn(0f, 1f)
    }

    val textureView = remember(context) {
        RoLiVaCosmicTextureView(
            context = context,
            uniformState = uniformState,
            onShaderUnavailable = onShaderUnavailable
        )
    }

    DisposableEffect(lifecycleOwner, textureView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> textureView.onHostResume()
                Lifecycle.Event.ON_PAUSE -> textureView.onHostPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            textureView.release()
        }
    }

    AndroidView(
        factory = { textureView },
        modifier = modifier
    )
}
