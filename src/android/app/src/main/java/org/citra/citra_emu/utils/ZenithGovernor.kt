// Copyright 2026 Citra Emulator Project / Azahar Emulator Project
// Licensed under GPLv2 or any later version
// Refer to the license.txt file included.

package org.citra.citra_emu.utils

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import org.citra.citra_emu.NativeLibrary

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

    private const val MEBIBYTE = 1024L * 1024L
    private const val SAMPLE_INTERVAL_MS = 500L
    private val handler = Handler(Looper.getMainLooper())
    private var activityManager: ActivityManager? = null
    private var previousCpuTimeMs = 0L
    private var previousWallTimeMs = 0L
    private var strictUntilMs = 0L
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
        activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        handler.removeCallbacks(sampler)
        sample()
        val initial = currentSnapshot
        NativeLibrary.setZenithRuntimeState(
            initial.tier.ordinal,
            initial.cpuHeadroom,
            initial.tier != Tier.STRICT && initial.fps > 62.5,
            false
        )
        handler.postDelayed(sampler, SAMPLE_INTERVAL_MS)
    }

    fun snapshot(): Snapshot = currentSnapshot

    fun onTrimMemory() {
        strictUntilMs = SystemClock.elapsedRealtime() + 10_000L
        val available = readAvailableMemory()
        currentSnapshot = Snapshot(Tier.STRICT, available, currentSnapshot.fps, false)
        if (NativeLibrary.isLoaded) {
            NativeLibrary.setZenithRuntimeState(Tier.STRICT.ordinal, false, false, true)
        }
    }

    private fun sample() {
        val available = readAvailableMemory()
        val now = SystemClock.elapsedRealtime()
        val cpuTime = Process.getElapsedCpuTime()
        val elapsedWall = now - previousWallTimeMs
        val elapsedCpu = cpuTime - previousCpuTimeMs
        val cpuLoad = if (elapsedWall > 0L && previousWallTimeMs > 0L) {
            elapsedCpu.toDouble() / elapsedWall.toDouble()
        } else {
            1.0
        }
        previousCpuTimeMs = cpuTime
        previousWallTimeMs = now

        val tier = if (now < strictUntilMs) {
            Tier.STRICT
        } else {
            when {
                available < 1536L * MEBIBYTE -> Tier.STRICT
                available <= 3072L * MEBIBYTE -> Tier.BALANCED
                else -> Tier.UNRESTRICTED
            }
        }
        val stats = if (NativeLibrary.isLoaded && NativeLibrary.isRunning()) {
            NativeLibrary.getPerfStats()
        } else {
            doubleArrayOf()
        }
        val fps = stats.getOrNull(1) ?: 0.0
        val cpuHeadroom = cpuLoad < 0.5 && tier != Tier.STRICT
        val visualsEnabled = tier != Tier.STRICT && fps > 62.5
        val nextSnapshot = Snapshot(tier, available, fps, cpuHeadroom)
        val previous = currentSnapshot
        currentSnapshot = nextSnapshot
        if (
            NativeLibrary.isLoaded &&
            (tier != previous.tier ||
                cpuHeadroom != previous.cpuHeadroom ||
                visualsEnabled != (previous.tier != Tier.STRICT && previous.fps > 62.5))
        ) {
            NativeLibrary.setZenithRuntimeState(tier.ordinal, cpuHeadroom, visualsEnabled, false)
        }
    }

    private fun readAvailableMemory(): Long {
        val manager = activityManager ?: return 0L
        val memoryInfo = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memoryInfo)
        return memoryInfo.availMem
    }
}
