/*
 * Copyright 2020-2025 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

actual object MemoryProfiler {
    actual fun forceGC() {
        System.gc()
        System.runFinalization()
        System.gc()
    }

    actual fun snapshot(): MemorySnapshot {
        val runtime = Runtime.getRuntime()
        val heapUsed = runtime.totalMemory() - runtime.freeMemory()
        return MemorySnapshot(
            heapUsedBytes = heapUsed,
            totalProcessBytes = runtime.totalMemory()
        )
    }
}
