package compose.benchmarks

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("CmpBenchmarks")
    name = "Benchmarks"

    buildType(CmpBenchmarks)
    buildType(DevBenchmarks)
    buildType(JvmBenchmarks)
    buildType(WasmBenchmarks)
    buildType(IosBenchmarks)

    cleanup {
        baseRule {
            artifacts(days = 30)
        }
    }
})
