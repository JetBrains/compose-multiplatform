/*
 * Copyright 2020-2025 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

private fun performJsGc(): Unit =
    js("(function() { if (typeof gc === 'function') { gc(); } else if (typeof globalThis.gc === 'function') { globalThis.gc(); } else { console.log('Manual GC is not available. Ensure that the environment was started with --expose-gc.'); } })()")

private fun getJsHeapUsed(): Double =
    js("(function() { if (typeof process !== 'undefined' && process && process.memoryUsage) { return Number(process.memoryUsage().heapUsed); } if (typeof performance !== 'undefined' && performance && performance.memory) { return Number(performance.memory.usedJSHeapSize); } return 0; })()")

private fun getJsProcessTotal(): Double =
    js("(function() { if (typeof process !== 'undefined' && process && process.memoryUsage) { return Number(process.memoryUsage().rss); } if (typeof performance !== 'undefined' && performance && performance.memory) { return Number(performance.memory.totalJSHeapSize); } return 0; })()")

actual object MemoryProfiler {
    actual fun forceGC() {
        performJsGc()
    }

    actual fun snapshot(): MemorySnapshot {
        return MemorySnapshot(
            heapUsedBytes = getJsHeapUsed().toLong(),
            totalProcessBytes = getJsProcessTotal().toLong()
        )
    }
}
