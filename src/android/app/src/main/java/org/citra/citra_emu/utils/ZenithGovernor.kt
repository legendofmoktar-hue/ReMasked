// Copyright 2026 Citra Emulator Project / Azahar Emulator Project
// Licensed under GPLv2 or any later version.
// Refer to the license.txt file included.

package org.citra.citra_emu.utils

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import org.citra.citra_emu.NativeLibrary
import java.io.File
import java.io.IOException

object ZenithGovernor {
    enum class Tier(val label: String, val resolutionScale: Int) {
        STRICT("Strict", 1),
        BALANCED("Balanced", 2),
        UNRESTRICTED("Unrestricted", 3)
    }

    data class Snapshot(
        val tier: Tier,
        val availableMemoryBytes: Long,
        val fps: Double,
        val cpuHeadroom: Boolean
    )

    private data class CpuCounters(val totalTicks: Long, val idleTicks: Long)
    private data class CpuSample(
        val aggregate: CpuCounters,
        val cores: Map<String, CpuCounters>
    )
    private data class CpuUtilization(
        val aggregate: Double,
        val busiestCore: Double?
    )

    private const val MEBIBYTE = 1024L * 1024L
    private const val SAMPLE_INTERVAL_MS = 1_000L
    private const val STRICT_TO_BALANCED_BYTES = 1_792L * MEBIBYTE
    private const val BALANCED_TO_STRICT_BYTES = 1_280L * MEBIBYTE
    private const val BALANCED_TO_UNRESTRICTED_BYTES = 3_584L * MEBIBYTE
    private const val UNRESTRICTED_TO_BALANCED_BYTES = 2_816L * MEBIBYTE
    private const val CRITICAL_MEMORY_BYTES = 1_024L * MEBIBYTE
    private const val CPU_HEADROOM_ON_THRESHOLD = 0.65
    private const val CPU_HEADROOM_OFF_THRESHOLD = 0.80
    private const val CORE_HEADROOM_ON_THRESHOLD = 0.80
    private const val CORE_HEADROOM_OFF_THRESHOLD = 0.90
    private const val FPS_ENABLE_THRESHOLD = 62.5
    private const val FPS_DISABLE_THRESHOLD = 58.0
    private const val UP_TRANSITION_SAMPLES = 4
    private const val DOWN_TRANSITION_SAMPLES = 2
    private const val HEADROOM_ON_SAMPLES = 3
    private const val HEADROOM_OFF_SAMPLES = 2
    private const val VISUALS_ENABLE_SAMPLES = 3
    private const val VISUALS_DISABLE_SAMPLES = 2
    private const val THERMAL_STRICT_STATUS = PowerManager.THERMAL_STATUS_SEVERE
    private const val THERMAL_BALANCED_STATUS = PowerManager.THERMAL_STATUS_MODERATE
    private const val TAG = "ZenithGovernor"
    private val cpuFieldSeparator = Regex("\\s+")

    private val handler = Handler(Looper.getMainLooper())
    private var activityManager: ActivityManager? = null
    private var powerManager: PowerManager? = null
    private var previousCpuSample: CpuSample? = null
    private var cpuHeadroom = false
    private var headroomOnSamples = 0
    private var headroomOffSamples = 0
    private var currentTier = Tier.STRICT
    private var pendingTier: Tier? = null
    private var pendingTierSamples = 0
    private var visualsEnabled = false
    private var visualsEnableSamples = 0
    private var visualsDisableSamples = 0
    private var strictUntilMs = 0L
    private var appliedTier: Tier? = null
    private var appliedVisualsEnabled: Boolean? = null
    private var cpuReadWarningLogged = false

    @Volatile
    private var currentSnapshot = Snapshot(Tier.STRICT, 0L, 0.0, false)

    private val sampler = object : Runnable {
        override fun run() {
            sample()
            handler.postDelayed(this, SAMPLE_INTERVAL_MS)
        }
    }

    fun start(context: Context) {
        if (!NativeLibrary.isLoaded) {
            return
        }
        activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        previousCpuSample = null
        cpuHeadroom = false
        headroomOnSamples = 0
        headroomOffSamples = 0
        currentTier = Tier.STRICT
        pendingTier = null
        pendingTierSamples = 0
        visualsEnabled = false
        visualsEnableSamples = 0
        visualsDisableSamples = 0
        appliedTier = null
        appliedVisualsEnabled = null
        handler.removeCallbacks(sampler)
        sample()
        handler.postDelayed(sampler, SAMPLE_INTERVAL_MS)
    }

    fun snapshot(): Snapshot = currentSnapshot

    fun onTrimMemory() {
        strictUntilMs = SystemClock.elapsedRealtime() + 10_000L
        previousCpuSample = null
        cpuHeadroom = false
        headroomOnSamples = 0
        headroomOffSamples = 0
        currentTier = Tier.STRICT
        pendingTier = null
        pendingTierSamples = 0
        visualsEnabled = false
        visualsEnableSamples = 0
        visualsDisableSamples = 0
        val available = readAvailableMemory()
        currentSnapshot = Snapshot(Tier.STRICT, available, currentSnapshot.fps, false)
        applyRuntimeState(currentTier, visualsEnabled)
    }

    private fun sample() {
        val now = SystemClock.elapsedRealtime()
        val available = readAvailableMemory()
        updateCpuHeadroom(readSystemCpuUtilization())
        val thermalStatus = readThermalStatus()
        val requestedTier = getRequestedTier(available, thermalStatus, now)
        val forceStrict = now < strictUntilMs ||
            thermalStatus >= THERMAL_STRICT_STATUS ||
            available < CRITICAL_MEMORY_BYTES
        updateTier(requestedTier, forceStrict)

        val stats = if (NativeLibrary.isLoaded && NativeLibrary.isRunning()) {
            NativeLibrary.getPerfStats()
        } else {
            doubleArrayOf()
        }
        val fps = stats.getOrNull(1)?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        updateVisuals(fps, thermalStatus)
        currentSnapshot = Snapshot(currentTier, available, fps, cpuHeadroom)
        applyRuntimeState(currentTier, visualsEnabled)
    }

    private fun readSystemCpuUtilization(): CpuUtilization? {
        val current = readSystemCpuSample()
        if (current == null) {
            previousCpuSample = null
            return null
        }

        val previous = previousCpuSample
        previousCpuSample = current
        if (previous == null) {
            return null
        }
        if (previous.cores.keys != current.cores.keys) {
            return null
        }

        val aggregate = calculateUtilization(previous.aggregate, current.aggregate) ?: return null
        var busiestCore: Double? = null
        for ((core, counters) in current.cores) {
            val utilization = calculateUtilization(previous.cores[core] ?: return null, counters)
                ?: return null
            busiestCore = maxOf(busiestCore ?: 0.0, utilization)
        }
        return CpuUtilization(aggregate, busiestCore)
    }

    private fun readSystemCpuSample(): CpuSample? {
        val lines = try {
            File("/proc/stat").readLines()
        } catch (e: IOException) {
            logCpuReadFailure(e)
            return null
        } catch (e: SecurityException) {
            logCpuReadFailure(e)
            return null
        }
        val aggregateLine = lines.firstOrNull { it.startsWith("cpu ") } ?: return null
        val aggregate = parseCpuCounters(aggregateLine) ?: return null
        val cores = HashMap<String, CpuCounters>()
        for (line in lines) {
            val name = line.substringBefore(' ')
            if (
                name.length <= 3 ||
                !name.startsWith("cpu") ||
                !name.substring(3).all { it.isDigit() }
            ) {
                continue
            }
            cores[name] = parseCpuCounters(line) ?: return null
        }
        return CpuSample(aggregate, cores)
    }

    private fun parseCpuCounters(line: String): CpuCounters? {
        val tokens = line.trim().split(cpuFieldSeparator)
        val values = ArrayList<Long>(8)
        for (token in tokens.drop(1)) {
            val value = token.toLongOrNull() ?: return null
            if (value < 0L) {
                return null
            }
            values.add(value)
        }
        if (values.size < 4) {
            return null
        }

        // Guest counters are included in user/nice and must not be added twice.
        var totalTicks = 0L
        for (value in values.take(8)) {
            if (value > Long.MAX_VALUE - totalTicks) {
                return null
            }
            totalTicks += value
        }
        val iowaitTicks = values.getOrNull(4) ?: 0L
        if (iowaitTicks > Long.MAX_VALUE - values[3]) {
            return null
        }
        val idleTicks = values[3] + iowaitTicks
        if (idleTicks > totalTicks) {
            return null
        }
        return CpuCounters(totalTicks, idleTicks)
    }

    private fun calculateUtilization(previous: CpuCounters, current: CpuCounters): Double? {
        val totalDelta = current.totalTicks - previous.totalTicks
        val idleDelta = current.idleTicks - previous.idleTicks
        if (totalDelta <= 0L || idleDelta < 0L || idleDelta > totalDelta) {
            return null
        }
        // The aggregate line sums all logical CPUs; per-core lines detect one saturated core.
        return (totalDelta - idleDelta).toDouble() / totalDelta.toDouble()
    }

    private fun logCpuReadFailure(error: Exception) {
        if (!cpuReadWarningLogged) {
            cpuReadWarningLogged = true
            Log.w(TAG, "System CPU counters are unavailable; performance boosts are disabled.", error)
        }
    }

    private fun updateCpuHeadroom(utilization: CpuUtilization?) {
        if (
            utilization == null ||
            !utilization.aggregate.isFinite() ||
            utilization.aggregate !in 0.0..1.0 ||
            utilization.busiestCore?.let { !it.isFinite() || it !in 0.0..1.0 } == true
        ) {
            cpuHeadroom = false
            headroomOnSamples = 0
            headroomOffSamples = 0
            return
        }

        val belowHeadroomThresholds =
            utilization.aggregate <= CPU_HEADROOM_ON_THRESHOLD &&
                (utilization.busiestCore == null ||
                    utilization.busiestCore <= CORE_HEADROOM_ON_THRESHOLD)
        val abovePressureThresholds =
            utilization.aggregate >= CPU_HEADROOM_OFF_THRESHOLD ||
                (utilization.busiestCore?.let { it >= CORE_HEADROOM_OFF_THRESHOLD } == true)
        if (!cpuHeadroom) {
            headroomOffSamples = 0
            headroomOnSamples = if (belowHeadroomThresholds) {
                headroomOnSamples + 1
            } else {
                0
            }
            if (headroomOnSamples >= HEADROOM_ON_SAMPLES) {
                cpuHeadroom = true
                headroomOnSamples = 0
            }
        } else {
            headroomOnSamples = 0
            headroomOffSamples = if (abovePressureThresholds) {
                headroomOffSamples + 1
            } else {
                0
            }
            if (headroomOffSamples >= HEADROOM_OFF_SAMPLES) {
                cpuHeadroom = false
                headroomOffSamples = 0
            }
        }
    }

    private fun readThermalStatus(): Int =
        powerManager?.currentThermalStatus ?: THERMAL_STRICT_STATUS

    private fun getRequestedTier(available: Long, thermalStatus: Int, now: Long): Tier {
        if (
            now < strictUntilMs ||
            thermalStatus >= THERMAL_STRICT_STATUS ||
            available < CRITICAL_MEMORY_BYTES
        ) {
            return Tier.STRICT
        }

        val memoryTier = when (currentTier) {
            Tier.STRICT -> if (available >= STRICT_TO_BALANCED_BYTES) Tier.BALANCED else Tier.STRICT
            Tier.BALANCED -> when {
                available < BALANCED_TO_STRICT_BYTES -> Tier.STRICT
                available >= BALANCED_TO_UNRESTRICTED_BYTES -> Tier.UNRESTRICTED
                else -> Tier.BALANCED
            }
            Tier.UNRESTRICTED -> if (
                available < UNRESTRICTED_TO_BALANCED_BYTES
            ) {
                Tier.BALANCED
            } else {
                Tier.UNRESTRICTED
            }
        }

        if (
            thermalStatus >= THERMAL_BALANCED_STATUS &&
            memoryTier == Tier.UNRESTRICTED
        ) {
            return Tier.BALANCED
        }
        if (!cpuHeadroom && memoryTier == Tier.UNRESTRICTED) {
            return Tier.BALANCED
        }
        return memoryTier
    }

    private fun updateTier(requested: Tier, forceImmediate: Boolean) {
        if (forceImmediate) {
            currentTier = requested
            pendingTier = null
            pendingTierSamples = 0
            return
        }
        if (requested == currentTier) {
            pendingTier = null
            pendingTierSamples = 0
            return
        }
        if (pendingTier != requested) {
            pendingTier = requested
            pendingTierSamples = 1
        } else {
            pendingTierSamples += 1
        }

        val requiredSamples = if (requested.ordinal > currentTier.ordinal) {
            UP_TRANSITION_SAMPLES
        } else {
            DOWN_TRANSITION_SAMPLES
        }
        if (pendingTierSamples >= requiredSamples) {
            currentTier = requested
            pendingTier = null
            pendingTierSamples = 0
        }
    }

    private fun updateVisuals(fps: Double, thermalStatus: Int) {
        if (
            currentTier == Tier.STRICT ||
            !cpuHeadroom ||
            thermalStatus >= THERMAL_BALANCED_STATUS
        ) {
            visualsEnabled = false
            visualsEnableSamples = 0
            visualsDisableSamples = 0
            return
        }

        if (!visualsEnabled) {
            visualsDisableSamples = 0
            visualsEnableSamples = if (fps >= FPS_ENABLE_THRESHOLD) {
                visualsEnableSamples + 1
            } else {
                0
            }
            if (visualsEnableSamples >= VISUALS_ENABLE_SAMPLES) {
                visualsEnabled = true
                visualsEnableSamples = 0
            }
        } else {
            visualsEnableSamples = 0
            visualsDisableSamples = if (fps < FPS_DISABLE_THRESHOLD) {
                visualsDisableSamples + 1
            } else {
                0
            }
            if (visualsDisableSamples >= VISUALS_DISABLE_SAMPLES) {
                visualsEnabled = false
                visualsDisableSamples = 0
            }
        }
    }

    private fun applyRuntimeState(tier: Tier, enableVisuals: Boolean) {
        if (!NativeLibrary.isLoaded) {
            return
        }
        if (tier == appliedTier && enableVisuals == appliedVisualsEnabled) {
            return
        }
        NativeLibrary.setZenithRuntimeState(tier.ordinal, enableVisuals)
        appliedTier = tier
        appliedVisualsEnabled = enableVisuals
    }

    private fun readAvailableMemory(): Long {
        val manager = activityManager ?: return 0L
        val memoryInfo = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memoryInfo)
        return memoryInfo.availMem
    }
}
