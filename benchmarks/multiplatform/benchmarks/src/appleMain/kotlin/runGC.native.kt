import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

actual fun runGC() {
    MemoryProfiler.forceGC()
}