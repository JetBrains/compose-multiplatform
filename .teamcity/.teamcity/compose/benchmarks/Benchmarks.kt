package compose.benchmarks

import compose.Vcs
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildStep
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.PublishMode
import jetbrains.buildServer.configs.kotlin.ReuseBuilds
import jetbrains.buildServer.configs.kotlin.buildSteps.exec
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle
import jetbrains.buildServer.configs.kotlin.buildSteps.script
import java.io.File

object CmpBenchmarks : BuildType({
    id("CmpBenchmarks_RunAll")
    name = "CMP-Benchmarks"
    type = Type.COMPOSITE

    vcs {
        root(Vcs.ComposeMultiplatformCore)
        branchFilter = "+:*"
        showDependenciesChanges = true
    }

    dependencies {
        for (build in listOf(JvmBenchmarks, WasmBenchmarks, IosBenchmarks)) {
            snapshot(build) {
                reuseBuilds = ReuseBuilds.NO
                onDependencyFailure = FailureAction.ADD_PROBLEM
                onDependencyCancel = FailureAction.ADD_PROBLEM
            }
        }
    }
})

object JvmBenchmarks : BenchmarkBuild("JVM", "jvm", DslContext.getParameter("compose.benchmark.agent.jvm"))
object WasmBenchmarks : BenchmarkBuild("Wasm", "wasmJs", DslContext.getParameter("compose.benchmark.agent.wasm"))
object IosBenchmarks : BenchmarkBuild("iOS", "ios", DslContext.getParameter("compose.benchmark.agent.ios"))

open class BenchmarkBuild(platform: String, target: String, agent: String) : BuildType({
    id("CmpBenchmarks_$target")
    name = "$platform benchmarks"
    artifactRules = """
        %env.BENCHMARK_RESULTS%/** => $target-benchmarks.zip
        %env.BENCHMARK_RESULTS%/*/index.html => reports
    """.trimIndent()
    publishArtifacts = PublishMode.ALWAYS
    maxRunningBuilds = 1

    params {
        param("env.BENCHMARK_RESULTS", "%system.teamcity.build.tempDir%/benchmark-results")
        param("env.COMPOSE_VERSIONS", "")
        param("env.KOTLIN_VERSIONS", "")
        // Filled from the actual launcher session directory for downstream report links.
        param("benchmark.report.path", "")
        // Empty for manual runs; the Dev finish trigger supplies the exact published version.
        param("env.SOURCE_DEV_VERSION", "")
    }

    vcs {
        root(Vcs.ComposeMultiplatformCore)
        branchFilter = "+:*"
    }

    steps {
        script {
            name = "Resolve versions"
            scriptContent = File("compose/benchmarks/scripts/resolve-versions.py").readText()
        }
        gradle {
            name = "Build launcher"
            workingDir = "compose/mpp/benchmarks"
            tasks = ":benchmarks-launcher:installDist"
            jdkHome = "%env.JAVA_HOME%"
        }
        exec {
            name = "Run benchmarks"
            workingDir = "compose/mpp/benchmarks"
            path = "benchmarks-launcher/build/install/benchmarks-launcher/bin/benchmarks-launcher"
            arguments = """
                --target $target
                --compose-version "%env.COMPOSE_VERSIONS%"
                --kotlin-version "%env.KOTLIN_VERSIONS%"
                --compose-core-path "%teamcity.build.checkoutDir%"
                --repeat 3
                --output-dir "%env.BENCHMARK_RESULTS%"
            """.trimIndent().replace("\n", " ") + if (target == "wasmJs") {
                " --browser \"${DslContext.getParameter("compose.browser.chrome.path.macos")}\""
            } else {
                ""
            }
        }
        script {
            name = "Resolve HTML report path"
            executionMode = BuildStep.ExecutionMode.ALWAYS
            scriptContent = """
                #!/usr/bin/env python3
                import os
                from pathlib import Path

                reports = sorted(Path(os.environ["BENCHMARK_RESULTS"]).glob("*/index.html"))
                reports = [report for report in reports if report.is_file()]
                if reports:
                    report_path = "reports/" + reports[-1].parent.name + "/index.html"
                    print("##teamcity[setParameter name='benchmark.report.path' value='" + report_path + "']")
            """.trimIndent()
        }
    }

    failureConditions {
        executionTimeoutMin = if (target == "wasmJs") 720 else 360
    }

    requirements {
        equals("teamcity.agent.name", agent)
    }
})
