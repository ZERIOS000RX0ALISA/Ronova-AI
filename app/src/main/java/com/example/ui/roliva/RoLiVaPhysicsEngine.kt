package com.example.ui.roliva

import android.graphics.Color as AndroidColor
import com.example.domain.roliva.RoLiVaState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Allocation-free 60fps physics simulation for the RoLiVa Live Voice centerpiece:
 * - Standby (`READY`): 200 pendulums aligned horizontally at +/- 90 degrees (`READY` micro-dot line).
 * - Listening (`LISTENING`): 200 double pendulums (equal arm lengths L1 + L2 = 0.36 * minDim)
 *   released simultaneously from high-energy angles (theta1 ~ 2.4 rad, theta2 ~ 2.6 rad) with
 *   0.0012 deg butterfly perturbations and slight angular momentum, integrated via 4th-order RK4.
 * - Thinking & Speaking (`THINKING` / `SPEAKING`): smooth gravitational interpolation into 240
 *   Keplerian accretion-disk streams tilted at -18 deg (elliptical squash 0.36) + 40 outer stars.
 * - Exit (`EXITING`, 750ms): 3-stage supernova collapse:
 *   Phase 1 (0..240ms): easeInExpo spiral implosion into blinding white-gold singularity.
 *   Phase 2 (240..480ms): core flash, fast shockwave expansion, and 160 sparks with drag (v *= 0.94).
 *   Phase 3 (480..750ms): white -> gold -> crimson cooling sparks while fading overlayAlpha to 0.
 */
class RoLiVaPhysicsEngine {

    // 200 Double Pendulums (RK4)
    val theta1 = DoubleArray(PENDULUM_COUNT)
    val theta2 = DoubleArray(PENDULUM_COUNT)
    val omega1 = DoubleArray(PENDULUM_COUNT)
    val omega2 = DoubleArray(PENDULUM_COUNT)

    val standbyXNorm = FloatArray(PENDULUM_COUNT)
    val pendulumColors = IntArray(PENDULUM_COUNT)

    val bob1X = FloatArray(PENDULUM_COUNT)
    val bob1Y = FloatArray(PENDULUM_COUNT)
    val bob2X = FloatArray(PENDULUM_COUNT)
    val bob2Y = FloatArray(PENDULUM_COUNT)
    val prevBob2X = FloatArray(PENDULUM_COUNT)
    val prevBob2Y = FloatArray(PENDULUM_COUNT)

    // 240 Layered 3D Accretion Disk Streams
    val diskRadiusNorm = FloatArray(DISK_STREAM_COUNT)
    val diskRadialT = FloatArray(DISK_STREAM_COUNT)
    val diskAngle = DoubleArray(DISK_STREAM_COUNT)
    val prevDiskAngle = DoubleArray(DISK_STREAM_COUNT)
    val diskColors = IntArray(DISK_STREAM_COUNT)
    val diskStrokeScale = FloatArray(DISK_STREAM_COUNT)
    val diskPrevX = FloatArray(DISK_STREAM_COUNT)
    val diskPrevY = FloatArray(DISK_STREAM_COUNT)
    val diskMidX = FloatArray(DISK_STREAM_COUNT)
    val diskMidY = FloatArray(DISK_STREAM_COUNT)
    val diskCurrX = FloatArray(DISK_STREAM_COUNT)
    val diskCurrY = FloatArray(DISK_STREAM_COUNT)
    val diskSinAngle = FloatArray(DISK_STREAM_COUNT)

    // ~40 Distant Pinpoint Background Stars
    val starBaseAngle = FloatArray(STAR_COUNT)
    val starRadiusNorm = FloatArray(STAR_COUNT)
    val starPhase = FloatArray(STAR_COUNT)
    val starSizeDp = FloatArray(STAR_COUNT)
    val starColors = IntArray(STAR_COUNT)
    val starX = FloatArray(STAR_COUNT)
    val starY = FloatArray(STAR_COUNT)
    val starAlpha = FloatArray(STAR_COUNT)

    // 160 High-Velocity Supernova Sparks (v *= 0.94 drag per 60fps step)
    val sparkX = FloatArray(SPARK_COUNT)
    val sparkY = FloatArray(SPARK_COUNT)
    val sparkPrevX = FloatArray(SPARK_COUNT)
    val sparkPrevY = FloatArray(SPARK_COUNT)
    val sparkVx = FloatArray(SPARK_COUNT)
    val sparkVy = FloatArray(SPARK_COUNT)
    val sparkAngle = FloatArray(SPARK_COUNT)
    val sparkSpeedInit = FloatArray(SPARK_COUNT)
    val sparkSizeScale = FloatArray(SPARK_COUNT)

    var orbitBlend: Float = 0f
        private set
    var smoothedAudioEnergy: Float = 0f
        private set
    var elapsedTimeSec: Float = 0f
        private set
    var exitProgress: Float = 0f
        private set
    var exitPhase: Int = 0
        private set
    var eventHorizonScale: Float = 0f
        private set
    var singularityIntensity: Float = 0f
        private set
    var flashIntensity: Float = 0f
        private set
    var shockwaveRadiusNorm: Float = 0f
        private set
    var shockwaveAlpha: Float = 0f
        private set
    var sparkTempProgress: Float = 0f
        private set
    var sparkAlpha: Float = 0f
        private set
    var overlayAlpha: Float = 1f
        private set
    var hapticTriggeredInExit: Boolean = false
        private set

    private var lastState: RoLiVaState = RoLiVaState.READY
    private var sparksLaunched: Boolean = false
    private var implosionStartOrbitBlend: Float = 0f

    // Reusable RK4 scratch buffers
    private val k1 = DoubleArray(4)
    private val k2 = DoubleArray(4)
    private val k3 = DoubleArray(4)
    private val k4 = DoubleArray(4)
    private val tmpState = DoubleArray(4)

    init {
        reset()
    }

    fun reset() {
        lastState = RoLiVaState.READY
        orbitBlend = 0f
        smoothedAudioEnergy = 0f
        elapsedTimeSec = 0f
        exitProgress = 0f
        exitPhase = 0
        eventHorizonScale = 0f
        singularityIntensity = 0f
        flashIntensity = 0f
        shockwaveRadiusNorm = 0f
        shockwaveAlpha = 0f
        sparkTempProgress = 0f
        sparkAlpha = 0f
        overlayAlpha = 1f
        hapticTriggeredInExit = false
        sparksLaunched = false
        implosionStartOrbitBlend = 0f

        for (i in 0 until PENDULUM_COUNT) {
            val t = i.toFloat() / (PENDULUM_COUNT - 1).toFloat()
            pendulumColors[i] = interpolatePendulumGradient(t)

            val sign = if (i < PENDULUM_COUNT / 2) -1.0 else 1.0
            val halfIdx = i % (PENDULUM_COUNT / 2)
            val frac = (halfIdx + 1).toFloat() / (PENDULUM_COUNT / 2).toFloat()
            standbyXNorm[i] = (sign * (0.04f + frac * 0.32f)).toFloat()

            theta1[i] = sign * HALF_PI
            theta2[i] = sign * HALF_PI
            omega1[i] = 0.0
            omega2[i] = 0.0

            val l = SINGLE_ARM_NORM
            val x1 = l * sin(theta1[i]).toFloat()
            val y1 = l * cos(theta1[i]).toFloat()
            val x2 = x1 + l * sin(theta2[i]).toFloat()
            val y2 = y1 + l * cos(theta2[i]).toFloat()
            bob1X[i] = x1
            bob1Y[i] = y1
            bob2X[i] = x2
            bob2Y[i] = y2
            prevBob2X[i] = x2
            prevBob2Y[i] = y2
        }

        // Deterministic PRNG for accretion disk streams, distant stars & supernova sparks
        var seed = 0x5F3759DFuL
        fun nextFloat(): Float {
            seed = seed * 6364136223846793005uL + 1442695040888963407uL
            return ((seed shr 40).toInt() and 0xFFFFFF) / 16777216f
        }

        for (i in 0 until DISK_STREAM_COUNT) {
            // Bias radial distribution toward photon ring for luminous inner density
            val radialT = nextFloat().pow(1.42f)
            diskRadialT[i] = radialT
            diskRadiusNorm[i] = (EVENT_HORIZON_RADIUS_NORM + 0.015f) + radialT * 0.335f
            val ang = nextFloat() * TWO_PI
            diskAngle[i] = ang
            prevDiskAngle[i] = ang
            diskColors[i] = interpolateDiskThermalColor(radialT)
            diskStrokeScale[i] = 0.78f + (1f - radialT) * 0.68f
        }

        for (s in 0 until STAR_COUNT) {
            starBaseAngle[s] = (nextFloat() * TWO_PI).toFloat()
            starRadiusNorm[s] = 0.25f + nextFloat() * 0.34f
            starPhase[s] = (nextFloat() * TWO_PI).toFloat()
            starSizeDp[s] = 0.75f + nextFloat() * 1.15f
            starColors[s] = when (s % 5) {
                0, 1 -> AndroidColor.rgb(255, 247, 237)
                2, 3 -> AndroidColor.rgb(254, 215, 170)
                else -> AndroidColor.rgb(248, 113, 113)
            }
        }

        for (k in 0 until SPARK_COUNT) {
            sparkAngle[k] = (nextFloat() * TWO_PI).toFloat()
            sparkSpeedInit[k] = 0.65f + nextFloat() * 1.75f
            sparkSizeScale[k] = 0.7f + nextFloat() * 0.9f
            sparkX[k] = 0f
            sparkY[k] = 0f
            sparkPrevX[k] = 0f
            sparkPrevY[k] = 0f
            sparkVx[k] = 0f
            sparkVy[k] = 0f
        }
    }

    fun step(
        dtSeconds: Float,
        state: RoLiVaState,
        micRms: Float,
        ttsAmplitude: Float,
        exitElapsedMs: Long = 0L
    ) {
        val clampedDt = dtSeconds.coerceIn(0.001f, 0.033f)
        elapsedTimeSec += clampedDt

        val targetEnergy = when (state) {
            RoLiVaState.LISTENING -> micRms.coerceIn(0f, 1f)
            RoLiVaState.SPEAKING -> ttsAmplitude.coerceIn(0f, 1f)
            RoLiVaState.THINKING -> 0.32f
            RoLiVaState.READY, RoLiVaState.EXITING -> 0f
        }
        smoothedAudioEnergy += (targetEnergy - smoothedAudioEnergy) * min(1f, clampedDt * 12f)

        if (lastState != state) {
            when {
                state == RoLiVaState.LISTENING && (lastState == RoLiVaState.READY || orbitBlend > 0.25f) -> {
                    releasePendulumsWithButterflyOffset()
                }
                state == RoLiVaState.READY -> {
                    resetToHorizontalStandby()
                }
                state == RoLiVaState.EXITING -> {
                    sparksLaunched = false
                    implosionStartOrbitBlend = orbitBlend
                }
            }
            lastState = state
        }

        val targetOrbitBlend = when (state) {
            RoLiVaState.THINKING, RoLiVaState.SPEAKING -> 1f
            RoLiVaState.EXITING -> orbitBlend
            RoLiVaState.READY, RoLiVaState.LISTENING -> 0f
        }
        val blendSpeed = if (targetOrbitBlend > orbitBlend) 2.3f else 3.2f
        orbitBlend += (targetOrbitBlend - orbitBlend) * min(1f, clampedDt * blendSpeed)

        when (state) {
            RoLiVaState.READY -> {
                for (i in 0 until PENDULUM_COUNT) {
                    val sign = if (i < PENDULUM_COUNT / 2) -1.0 else 1.0
                    theta1[i] = sign * HALF_PI
                    theta2[i] = sign * HALF_PI
                    omega1[i] = 0.0
                    omega2[i] = 0.0
                }
                eventHorizonScale = 0f
                singularityIntensity = 0f
            }

            RoLiVaState.LISTENING, RoLiVaState.THINKING, RoLiVaState.SPEAKING -> {
                // RK4 integration whenever pendulums are active/visible
                if (orbitBlend < 0.985f) {
                    val subSteps = 4
                    val energyMultiplier = 1.95 + smoothedAudioEnergy * 0.65
                    val subDt = (clampedDt / subSteps) * energyMultiplier
                    for (s in 0 until subSteps) {
                        stepAllPendulumsRk4(subDt, audioBoost = smoothedAudioEnergy)
                    }
                }

                // Advance Keplerian orbital disk + drifting outer stars
                if (orbitBlend > 0.01f || state == RoLiVaState.THINKING || state == RoLiVaState.SPEAKING) {
                    val swirlBoost = when (state) {
                        RoLiVaState.SPEAKING -> 1.0 + smoothedAudioEnergy * 1.85
                        RoLiVaState.THINKING -> 1.15
                        else -> 1.0
                    }
                    for (i in 0 until DISK_STREAM_COUNT) {
                        prevDiskAngle[i] = diskAngle[i]
                        val r = diskRadiusNorm[i].toDouble().coerceAtLeast(0.115)
                        // Keplerian angular velocity: v ~ 1/sqrt(r) => omega ~ r^(-1.5)
                        val omega = (0.145 / r.pow(1.5)) * swirlBoost
                        diskAngle[i] = (diskAngle[i] + omega * clampedDt) % TWO_PI
                    }
                }
                eventHorizonScale = orbitBlend
                singularityIntensity = 0f
                overlayAlpha = 1f
            }

            RoLiVaState.EXITING -> {
                updateSupernovaExit(clampedDt, exitElapsedMs)
            }
        }

        computeRenderPositions(state)
    }

    private fun resetToHorizontalStandby() {
        for (i in 0 until PENDULUM_COUNT) {
            val sign = if (i < PENDULUM_COUNT / 2) -1.0 else 1.0
            theta1[i] = sign * HALF_PI
            theta2[i] = sign * HALF_PI
            omega1[i] = 0.0
            omega2[i] = 0.0
        }
    }

    fun releasePendulumsWithButterflyOffset() {
        for (i in 0 until PENDULUM_COUNT) {
            val perturbationRad = i * BUTTERFLY_OFFSET_RAD
            val th1 = RELEASE_THETA1_RAD + perturbationRad
            val th2 = RELEASE_THETA2_RAD + perturbationRad * 1.35
            theta1[i] = th1
            theta2[i] = th2
            // Slight initial angular momentum so chaos blooms into a full circular web in 1.5-2s
            omega1[i] = 0.55 + (i % 7) * 0.008
            omega2[i] = -0.35 - (i % 5) * 0.006

            val l = SINGLE_ARM_NORM
            val x1 = l * sin(th1).toFloat()
            val y1 = l * cos(th1).toFloat()
            val x2 = x1 + l * sin(th2).toFloat()
            val y2 = y1 + l * cos(th2).toFloat()
            bob1X[i] = x1
            bob1Y[i] = y1
            bob2X[i] = x2
            bob2Y[i] = y2
            prevBob2X[i] = x2
            prevBob2Y[i] = y2
        }
    }

    private fun stepAllPendulumsRk4(dt: Double, audioBoost: Float) {
        val damping = if (audioBoost > 0.05f) 0.99985 else 0.99945
        for (i in 0 until PENDULUM_COUNT) {
            val th1 = theta1[i]
            val th2 = theta2[i]
            val w1 = omega1[i]
            val w2 = omega2[i]

            derivatives(th1, th2, w1, w2, k1)

            tmpState[0] = th1 + 0.5 * dt * k1[0]
            tmpState[1] = th2 + 0.5 * dt * k1[1]
            tmpState[2] = w1 + 0.5 * dt * k1[2]
            tmpState[3] = w2 + 0.5 * dt * k1[3]
            derivatives(tmpState[0], tmpState[1], tmpState[2], tmpState[3], k2)

            tmpState[0] = th1 + 0.5 * dt * k2[0]
            tmpState[1] = th2 + 0.5 * dt * k2[1]
            tmpState[2] = w1 + 0.5 * dt * k2[2]
            tmpState[3] = w2 + 0.5 * dt * k2[3]
            derivatives(tmpState[0], tmpState[1], tmpState[2], tmpState[3], k3)

            tmpState[0] = th1 + dt * k3[0]
            tmpState[1] = th2 + dt * k3[1]
            tmpState[2] = w1 + dt * k3[2]
            tmpState[3] = w2 + dt * k3[3]
            derivatives(tmpState[0], tmpState[1], tmpState[2], tmpState[3], k4)

            val nextTh1 = th1 + (dt / 6.0) * (k1[0] + 2.0 * k2[0] + 2.0 * k3[0] + k4[0])
            val nextTh2 = th2 + (dt / 6.0) * (k1[1] + 2.0 * k2[1] + 2.0 * k3[1] + k4[1])
            var nextW1 = (w1 + (dt / 6.0) * (k1[2] + 2.0 * k2[2] + 2.0 * k3[2] + k4[2])) * damping
            var nextW2 = (w2 + (dt / 6.0) * (k1[3] + 2.0 * k2[3] + 2.0 * k3[3] + k4[3])) * damping

            // Mic RMS gently feeds rotational energy into the butterfly sphere
            if (audioBoost > 0.04f) {
                val kick = audioBoost * 0.16 * dt
                nextW1 += (if (nextW1 >= 0) 1.0 else -1.0) * kick
                nextW2 += (if (nextW2 >= 0) 1.0 else -1.0) * kick * 1.25
            }

            theta1[i] = nextTh1
            theta2[i] = nextTh2
            omega1[i] = nextW1.coerceIn(-22.0, 22.0)
            omega2[i] = nextW2.coerceIn(-28.0, 28.0)
        }
    }

    /**
     * Exact Lagrangian equations for double pendulum (m1 = m2 = 1, L1 = L2 = 1).
     */
    private fun derivatives(th1: Double, th2: Double, w1: Double, w2: Double, out: DoubleArray) {
        val delta = th1 - th2
        val sinDelta = sin(delta)
        val cosDelta = cos(delta)
        val denom = (2.0 - cos(2.0 * delta)).coerceAtLeast(0.25)

        val num1 = -GRAVITY * 3.0 * sin(th1) -
            GRAVITY * sin(th1 - 2.0 * th2) -
            2.0 * sinDelta * (w2 * w2 + w1 * w1 * cosDelta)
        val num2 = 2.0 * sinDelta * (w1 * w1 * 2.0 + GRAVITY * 2.0 * cos(th1) + w2 * w2 * cosDelta)

        out[0] = w1
        out[1] = w2
        out[2] = num1 / denom
        out[3] = num2 / denom
    }

    private fun updateSupernovaExit(dtSeconds: Float, exitElapsedMs: Long) {
        val tMs = exitElapsedMs.coerceIn(0L, EXIT_DURATION_MS).toFloat()
        exitProgress = (tMs / EXIT_DURATION_MS.toFloat()).coerceIn(0f, 1f)

        when {
            tMs < EXIT_PHASE1_END_MS -> {
                // Phase 1 (0..240ms): Implosion - easeInExpo spiral inward into singularity pinpoint
                exitPhase = 1
                val p = (tMs / EXIT_PHASE1_END_MS).coerceIn(0f, 1f)
                val easeExpo = easeInExpo(p)
                // Spin disk rapidly inward during implosion
                val implosionSpin = (1.5 + easeExpo * 18.0) * dtSeconds
                for (i in 0 until DISK_STREAM_COUNT) {
                    prevDiskAngle[i] = diskAngle[i]
                    diskAngle[i] = (diskAngle[i] + implosionSpin / diskRadiusNorm[i].coerceAtLeast(0.12f)) % TWO_PI
                }
                eventHorizonScale = (implosionStartOrbitBlend * (1f - easeExpo)).coerceAtLeast(0f)
                singularityIntensity = easeExpo
                flashIntensity = easeExpo * 0.25f
                shockwaveRadiusNorm = 0f
                shockwaveAlpha = 0f
                sparkAlpha = 0f
                sparkTempProgress = 0f
                overlayAlpha = 1f
            }

            tMs < EXIT_PHASE2_END_MS -> {
                // Phase 2 (240..480ms): Detonation, shockwave & 160 high-velocity sparks
                exitPhase = 2
                hapticTriggeredInExit = true
                if (!sparksLaunched) {
                    launchSupernovaSparks()
                    if (tMs > EXIT_PHASE1_END_MS + 20f) {
                        advanceSparksDeterministic((tMs - EXIT_PHASE1_END_MS) / 1000f)
                    }
                } else {
                    stepSparks(dtSeconds)
                }

                val p = ((tMs - EXIT_PHASE1_END_MS) / (EXIT_PHASE2_END_MS - EXIT_PHASE1_END_MS)).coerceIn(0f, 1f)
                eventHorizonScale = 0f
                singularityIntensity = (1f - p * 1.4f).coerceAtLeast(0f)
                flashIntensity = (1f - p).pow(0.75f)
                shockwaveRadiusNorm = 0.02f + easeOutCubic(p) * 0.72f
                shockwaveAlpha = (1f - p * 0.35f).coerceIn(0f, 1f)
                sparkTempProgress = p * 0.42f
                sparkAlpha = 1f
                overlayAlpha = 1f
            }

            else -> {
                // Phase 3 (480..750ms): Sparks cool white -> gold -> crimson; fade overlay smoothly to 0
                exitPhase = 3
                hapticTriggeredInExit = true
                if (!sparksLaunched) {
                    launchSupernovaSparks()
                    advanceSparksDeterministic((tMs - EXIT_PHASE1_END_MS) / 1000f)
                } else {
                    stepSparks(dtSeconds)
                }

                val p = ((tMs - EXIT_PHASE2_END_MS) / (EXIT_DURATION_MS - EXIT_PHASE2_END_MS)).coerceIn(0f, 1f)
                eventHorizonScale = 0f
                singularityIntensity = 0f
                flashIntensity = (1f - p).coerceAtLeast(0f) * 0.18f
                shockwaveRadiusNorm = 0.74f + p * 0.34f
                shockwaveAlpha = (0.65f * (1f - p)).coerceIn(0f, 1f)
                sparkTempProgress = (0.42f + p * 0.58f).coerceIn(0f, 1f)
                sparkAlpha = (1f - p * 0.85f).coerceIn(0f, 1f)
                // Smooth cubic ease fade-out of the entire RoLiVa overlay
                val fadeOut = 1f - p * p * (3f - 2f * p)
                overlayAlpha = fadeOut.coerceIn(0f, 1f)
            }
        }
    }

    private fun launchSupernovaSparks() {
        sparksLaunched = true
        for (k in 0 until SPARK_COUNT) {
            val ang = sparkAngle[k]
            val spd = sparkSpeedInit[k]
            sparkX[k] = 0f
            sparkY[k] = 0f
            sparkPrevX[k] = 0f
            sparkPrevY[k] = 0f
            sparkVx[k] = cos(ang) * spd
            sparkVy[k] = sin(ang) * spd
        }
    }

    private fun stepSparks(dtSeconds: Float) {
        // v *= 0.94 per 60fps step
        val drag = 0.94f.pow(dtSeconds * 60f)
        for (k in 0 until SPARK_COUNT) {
            sparkPrevX[k] = sparkX[k]
            sparkPrevY[k] = sparkY[k]
            sparkVx[k] *= drag
            sparkVy[k] *= drag
            sparkX[k] += sparkVx[k] * dtSeconds
            sparkY[k] += sparkVy[k] * dtSeconds
        }
    }

    private fun advanceSparksDeterministic(totalSec: Float) {
        val steps = max(1, (totalSec / 0.016f).toInt())
        val stepDt = totalSec / steps.toFloat()
        for (s in 0 until steps) {
            stepSparks(stepDt)
        }
    }

    private fun computeRenderPositions(state: RoLiVaState) {
        val l = SINGLE_ARM_NORM
        for (i in 0 until PENDULUM_COUNT) {
            prevBob2X[i] = bob2X[i]
            prevBob2Y[i] = bob2Y[i]
            val x1 = l * sin(theta1[i]).toFloat()
            val y1 = l * cos(theta1[i]).toFloat()
            val x2 = x1 + l * sin(theta2[i]).toFloat()
            val y2 = y1 + l * cos(theta2[i]).toFloat()
            bob1X[i] = x1
            bob1Y[i] = y1
            bob2X[i] = x2
            bob2Y[i] = y2
        }

        // Compute 3D-tilted accretion disk coordinates (-18 deg, tiltY = 0.36)
        val smoothOrbit = orbitBlend * orbitBlend * (3f - 2f * orbitBlend)
        val implosionScale = if (state == RoLiVaState.EXITING && exitPhase == 1) {
            val p = ((exitProgress * EXIT_DURATION_MS) / EXIT_PHASE1_END_MS).coerceIn(0f, 1f)
            (1f - easeInExpo(p)).coerceIn(0f, 1f)
        } else {
            1f
        }
        val extraSpiralAngle = if (state == RoLiVaState.EXITING && exitPhase == 1) {
            val p = ((exitProgress * EXIT_DURATION_MS) / EXIT_PHASE1_END_MS).coerceIn(0f, 1f)
            easeInExpo(p) * 3.8 * PI
        } else {
            0.0
        }

        for (i in 0 until DISK_STREAM_COUNT) {
            val r = diskRadiusNorm[i] * implosionScale
            val currAng = diskAngle[i] + extraSpiralAngle
            var prevAng = prevDiskAngle[i] + extraSpiralAngle
            var dAng = currAng - prevAng
            while (dAng < 0.0) dAng += TWO_PI
            while (dAng > PI) dAng -= TWO_PI
            // Guarantee sleek visible curved streak proportional to orbital speed
            val minStreak = 0.075 + (1f - diskRadialT[i]) * 0.11 + smoothedAudioEnergy * 0.09
            val streakAng = max(dAng, minStreak)
            prevAng = currAng - streakAng
            val midAng = currAng - streakAng * 0.5

            val sinCurr = sin(currAng).toFloat()
            diskSinAngle[i] = sinCurr

            projectDiskPoint(r, prevAng, tempOut)
            val oxPrev = tempOut[0]
            val oyPrev = tempOut[1]

            projectDiskPoint(r, midAng, tempOut)
            val oxMid = tempOut[0]
            val oyMid = tempOut[1]

            projectDiskPoint(r, currAng, tempOut)
            val oxCurr = tempOut[0]
            val oyCurr = tempOut[1]

            if (smoothOrbit >= 0.995f) {
                diskPrevX[i] = oxPrev
                diskPrevY[i] = oyPrev
                diskMidX[i] = oxMid
                diskMidY[i] = oyMid
                diskCurrX[i] = oxCurr
                diskCurrY[i] = oyCurr
            } else {
                val pendIdx = i % PENDULUM_COUNT
                val pxPrev = prevBob2X[pendIdx] * implosionScale
                val pyPrev = prevBob2Y[pendIdx] * implosionScale
                val pxCurr = bob2X[pendIdx] * implosionScale
                val pyCurr = bob2Y[pendIdx] * implosionScale
                val pxMid = (pxPrev + pxCurr) * 0.5f
                val pyMid = (pyPrev + pyCurr) * 0.5f

                diskPrevX[i] = pxPrev + (oxPrev - pxPrev) * smoothOrbit
                diskPrevY[i] = pyPrev + (oyPrev - pyPrev) * smoothOrbit
                diskMidX[i] = pxMid + (oxMid - pxMid) * smoothOrbit
                diskMidY[i] = pyMid + (oyMid - pyMid) * smoothOrbit
                diskCurrX[i] = pxCurr + (oxCurr - pxCurr) * smoothOrbit
                diskCurrY[i] = pyCurr + (oyCurr - pyCurr) * smoothOrbit
            }
        }

        // Background ~40 pinpoint stars drifting softly outside the horizon
        for (s in 0 until STAR_COUNT) {
            val drift = starBaseAngle[s] + elapsedTimeSec * 0.018f
            val r = starRadiusNorm[s] * implosionScale
            val sx = r * cos(drift)
            val sy = r * sin(drift) * 0.88f
            starX[s] = sx
            starY[s] = sy
            val twinkle = 0.55f + 0.45f * sin(elapsedTimeSec * 2.1f + starPhase[s])
            starAlpha[s] = twinkle * smoothOrbit * (if (state == RoLiVaState.EXITING && exitPhase > 1) 0f else 1f)
        }
    }

    private val tempOut = FloatArray(2)

    private fun projectDiskPoint(r: Float, angleRad: Double, out: FloatArray) {
        val lx = r * cos(angleRad).toFloat()
        val ly = r * sin(angleRad).toFloat() * DISK_SQUASH_Y
        out[0] = lx * TILT_COS - ly * TILT_SIN
        out[1] = lx * TILT_SIN + ly * TILT_COS
    }

    companion object {
        const val PENDULUM_COUNT = 200
        const val DISK_STREAM_COUNT = 240
        const val STAR_COUNT = 40
        const val SPARK_COUNT = 160
        const val SINGLE_ARM_NORM = 0.18f // L1 + L2 = 0.36 * min(width, height)

        const val EXIT_DURATION_MS = 750L
        const val EXIT_PHASE1_END_MS = 240f
        const val EXIT_PHASE2_END_MS = 480f

        const val EVENT_HORIZON_RADIUS_NORM = 0.11f
        const val DISK_SQUASH_Y = 0.36f
        const val TILT_ANGLE_DEG = -18.0
        private const val TILT_ANGLE_RAD = TILT_ANGLE_DEG * PI / 180.0
        private val TILT_COS = cos(TILT_ANGLE_RAD).toFloat()
        private val TILT_SIN = sin(TILT_ANGLE_RAD).toFloat()

        const val BUTTERFLY_OFFSET_DEG = 0.0012
        const val BUTTERFLY_OFFSET_RAD = BUTTERFLY_OFFSET_DEG * PI / 180.0
        const val RELEASE_THETA1_RAD = 2.4
        const val RELEASE_THETA2_RAD = 2.6

        private const val HALF_PI = PI / 2.0
        private const val TWO_PI = PI * 2.0
        private const val GRAVITY = 9.81

        private fun easeInExpo(x: Float): Float {
            return if (x <= 0f) 0f else 2f.pow(10f * x - 10f)
        }

        private fun easeOutCubic(x: Float): Float {
            val inv = 1f - x.coerceIn(0f, 1f)
            return 1f - inv * inv * inv
        }

        fun interpolatePendulumGradient(t: Float): Int {
            val c = t.coerceIn(0f, 1f)
            return if (c < 0.5f) {
                lerpRgb(0xDC, 0x26, 0x26, 0xF5, 0x9E, 0x0B, c * 2f) // #dc2626 -> #f59e0b
            } else {
                lerpRgb(0xF5, 0x9E, 0x0B, 0xFF, 0xF7, 0xED, (c - 0.5f) * 2f) // #f59e0b -> #fff7ed
            }
        }

        fun interpolateDiskThermalColor(radialT: Float): Int {
            val r = radialT.coerceIn(0f, 1f)
            return when {
                r < 0.28f -> lerpRgb(0xFF, 0xFB, 0xEB, 0xF5, 0x9E, 0x0B, r / 0.28f) // luminous white-gold -> amber-gold
                r < 0.65f -> lerpRgb(0xF5, 0x9E, 0x0B, 0xEA, 0x58, 0x0C, (r - 0.28f) / 0.37f) // molten amber-gold
                else -> lerpRgb(0xEA, 0x58, 0x0C, 0xDC, 0x26, 0x26, (r - 0.65f) / 0.35f) // deep crimson outer rings
            }
        }

        fun interpolateSparkCoolingColor(tempProgress: Float): Int {
            val p = tempProgress.coerceIn(0f, 1f)
            return if (p < 0.45f) {
                lerpRgb(0xFF, 0xFF, 0xFF, 0xF5, 0x9E, 0x0B, p / 0.45f) // white -> gold
            } else {
                lerpRgb(0xF5, 0x9E, 0x0B, 0xDC, 0x26, 0x26, (p - 0.45f) / 0.55f) // gold -> deep crimson
            }
        }

        private fun lerpRgb(
            r0: Int, g0: Int, b0: Int,
            r1: Int, g1: Int, b1: Int,
            t: Float
        ): Int {
            val k = t.coerceIn(0f, 1f)
            val r = (r0 + (r1 - r0) * k).toInt().coerceIn(0, 255)
            val g = (g0 + (g1 - g0) * k).toInt().coerceIn(0, 255)
            val b = (b0 + (b1 - b0) * k).toInt().coerceIn(0, 255)
            return AndroidColor.rgb(r, g, b)
        }
    }
}
