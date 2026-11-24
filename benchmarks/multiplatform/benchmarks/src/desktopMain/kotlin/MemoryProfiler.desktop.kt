/*
 * Copyright 2020-2025 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

private val isLinux: Boolean = System.getProperty("os.name")?.contains("Linux", ignoreCase = true) == true
private val isMac: Boolean = System.getProperty("os.name")?.let {
    it.contains("Mac", ignoreCase = true) || it.contains("Darwin", ignoreCase = true)
} == true

private var lastRssSampleTime: Long = 0L
private var lastRssValue: Long = 0L

private fun getProcessRssBytes(): Long {
    try {
        if (isLinux) {
            val statusFile = java.io.File("/proc/self/status")
            if (statusFile.exists()) {
                statusFile.useLines { lines ->
                    for (line in lines) {
                        if (line.startsWith("VmRSS:")) {
                            val parts = line.substringAfter("VmRSS:").trim().split("\\s+".toRegex())
                            if (parts.isNotEmpty()) {
                                val kb = parts[0].toLongOrNull()
                                if (kb != null && kb > 0) {
                                    return kb * 1024L
                                }
                            }
                        }
                    }
                }
            }
        } else if (isMac) {
            val pid = ProcessHandle.current().pid()
            val process = ProcessBuilder("ps", "-o", "rss=", "-p", pid.toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().readText().trim()
            process.waitFor()
            val kb = output.toLongOrNull()
            if (kb != null && kb > 0) {
                return kb * 1024L
            }
        }
    } catch (_: Throwable) {
        // Fallback to runtime committed heap if OS query fails
    }
    return 0L
}

private fun getCachedOrFreshRss(): Long {
    val now = System.currentTimeMillis()
    if (now - lastRssSampleTime < 10L && lastRssValue > 0L) {
        return lastRssValue
    }
    val fresh = getProcessRssBytes()
    if (fresh > 0L) {
        lastRssValue = fresh
        lastRssSampleTime = now
        return fresh
    }
    return lastRssValue
}

actual object MemoryProfiler {
    actual fun forceGC() {
        System.gc()
        System.runFinalization()
        try {
            Thread.sleep(50)
        } catch (_: Throwable) {}
        System.gc()
    }

    actual fun snapshot(): MemorySnapshot {
        val runtime = Runtime.getRuntime()
        val rss = getCachedOrFreshRss()
        val processMemory = if (rss > 0L) rss else runtime.totalMemory()
        return MemorySnapshot(
            heapUsedBytes = processMemory,
            totalProcessBytes = processMemory
        )
    }
}
