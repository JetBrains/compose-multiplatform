/*
 * Copyright 2020-2025 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

import kotlinx.cinterop.*
import platform.darwin.*
import platform.posix.*
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

actual object MemoryProfiler {
    @OptIn(NativeRuntimeApi::class)
    actual fun forceGC() {
        GC.collect()
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun snapshot(): MemorySnapshot {
        var rss = 0L
        memScoped {
            val info = alloc<task_basic_info>()
            val count = alloc<mach_msg_type_number_tVar>()
            count.value = (sizeOf<task_basic_info>() / sizeOf<natural_tVar>()).convert()
            val kr = task_info(mach_task_self_, TASK_BASIC_INFO.toUInt(), info.ptr.reinterpret(), count.ptr)
            if (kr == KERN_SUCCESS) {
                rss = info.resident_size.toLong()
            }
        }
        return MemorySnapshot(
            heapUsedBytes = rss,
            totalProcessBytes = rss
        )
    }
}
