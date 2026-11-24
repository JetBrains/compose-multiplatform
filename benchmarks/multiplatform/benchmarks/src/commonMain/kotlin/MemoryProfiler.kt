/*
 * Copyright 2020-2025 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

@Serializable
data class MemorySnapshot(
    val heapUsedBytes: Long,
    val totalProcessBytes: Long
)

@Serializable
data class StartupMemoryInfo(
    val initialHeapBytes: Long? = null,
    val firstFrameHeapBytes: Long,
    val peakHeapBytes: Long,
    val initialProcessBytes: Long? = null,
    val firstFrameProcessBytes: Long? = null,
    val peakProcessBytes: Long? = null
) {
    val startupAllocatedHeapBytes: Long?
        get() = initialHeapBytes?.let { (peakHeapBytes - it).coerceAtLeast(0L) }

    fun prettyPrint() {
        println("Startup Memory:")
        initialHeapBytes?.let {
            println("    - Initial Heap: ${formatBytes(it)}")
        }
        println("    - First Frame Heap: ${formatBytes(firstFrameHeapBytes)}")
        println("    - Startup Peak Heap: ${formatBytes(peakHeapBytes)}" + (startupAllocatedHeapBytes?.let { " (Net Allocated: ${formatBytes(it)})" } ?: ""))
        if (peakProcessBytes != null && peakProcessBytes > 0) {
            initialProcessBytes?.let {
                if (it > 0) println("    - Initial Process / RSS: ${formatBytes(it)}")
            }
            firstFrameProcessBytes?.let {
                if (it > 0) println("    - First Frame Process / RSS: ${formatBytes(it)}")
            }
            println("    - Startup Peak Process / RSS: ${formatBytes(peakProcessBytes)}")
        }
    }

    fun putFormattedValuesTo(map: MutableMap<String, String>) {
        initialHeapBytes?.let { map["Startup Memory: Initial Heap (MB)"] = formatMb(it) }
        map["Startup Memory: First Frame Heap (MB)"] = formatMb(firstFrameHeapBytes)
        map["Startup Memory: Peak Heap (MB)"] = formatMb(peakHeapBytes)
        startupAllocatedHeapBytes?.let { map["Startup Memory: Allocated Heap (MB)"] = formatMb(it) }
        initialProcessBytes?.let { if (it > 0) map["Startup Memory: Initial Process (MB)"] = formatMb(it) }
        firstFrameProcessBytes?.let { if (it > 0) map["Startup Memory: First Frame Process (MB)"] = formatMb(it) }
        peakProcessBytes?.let { if (it > 0) map["Startup Memory: Peak Process (MB)"] = formatMb(it) }
    }
}

@Serializable
data class MemoryStats(
    val baselineHeapBytes: Long,
    val peakHeapBytes: Long,
    val retainedHeapBytes: Long,
    val baselineProcessBytes: Long,
    val peakProcessBytes: Long,
    val retainedProcessBytes: Long
) {
    val allocatedHeapBytes: Long get() = (peakHeapBytes - baselineHeapBytes).coerceAtLeast(0L)
    val retainedHeapDeltaBytes: Long get() = retainedHeapBytes - baselineHeapBytes

    fun prettyPrint() {
        println("Memory Stats:")
        println("    - Baseline Heap: ${formatBytes(baselineHeapBytes)}")
        println("    - Peak Heap: ${formatBytes(peakHeapBytes)} (Net Allocated: ${formatBytes(allocatedHeapBytes)})")
        println("    - Retained Heap: ${formatBytes(retainedHeapBytes)} (Retained Delta: ${formatBytes(retainedHeapDeltaBytes)})")
        if (peakProcessBytes > 0) {
            println("    - Process Peak / RSS: ${formatBytes(peakProcessBytes)}")
        }
    }

    fun putFormattedValuesTo(map: MutableMap<String, String>) {
        map["Memory: Baseline Heap (MB)"] = formatMb(baselineHeapBytes)
        map["Memory: Peak Heap (MB)"] = formatMb(peakHeapBytes)
        map["Memory: Allocated Heap (MB)"] = formatMb(allocatedHeapBytes)
        map["Memory: Retained Heap (MB)"] = formatMb(retainedHeapBytes)
        map["Memory: Retained Delta (MB)"] = formatMb(retainedHeapDeltaBytes)
        if (peakProcessBytes > 0) {
            map["Memory: Process Peak (MB)"] = formatMb(peakProcessBytes)
        }
    }
}

internal fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    val roundedMb = (mb * 100.0).roundToLong() / 100.0
    return "$roundedMb MB ($bytes bytes)"
}

internal fun formatMb(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return ((mb * 100.0).roundToLong() / 100.0).toString()
}

expect object MemoryProfiler {
    fun forceGC()
    fun snapshot(): MemorySnapshot
}

val mainMemorySnapshot: MemorySnapshot = MemoryProfiler.snapshot()
