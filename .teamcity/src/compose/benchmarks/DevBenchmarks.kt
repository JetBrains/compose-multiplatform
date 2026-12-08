package compose.benchmarks

import compose.Vcs
import compose.publish.Dev
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildStep
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.BuildTypeRefs
import jetbrains.buildServer.configs.kotlin.CheckoutMode
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.ReuseBuilds
import jetbrains.buildServer.configs.kotlin.buildSteps.script
import jetbrains.buildServer.configs.kotlin.triggers.finishBuildTrigger

object DevBenchmarks : BuildType({
    id("CmpBenchmarks_AfterDev")
    name = "Dev benchmarks"
    description = "Run JVM/Wasm/iOS benchmarks after every successful default-branch Dev publication, including manual runs and retries. " +
            "Send one Slack notification with links to all three HTML reports. Use CMP-Benchmarks for standalone manual benchmarking."
    buildNumberPattern = "${Dev.depParamRefs["version.COMPOSE"]}"

    val benchmarks = listOf(IosBenchmarks, JvmBenchmarks, WasmBenchmarks)

    vcs {
        root(Vcs.ComposeMultiplatformCore)
        branchFilter = "+:<default>"
        // Keep the VCS root for branch/revision tracking; the summary step needs no checkout.
        checkoutMode = CheckoutMode.MANUAL
    }

    steps {
        script {
            name = "Notify successful benchmarks"
            // Query server status: snapshot dependency failures must also be considered.
            executionMode = BuildStep.ExecutionMode.RUN_ON_SUCCESS
            scriptContent = benchmarkNotificationScript(benchmarks, failed = false)
        }
        script {
            name = "Notify failed benchmarks"
            executionMode = BuildStep.ExecutionMode.RUN_ONLY_ON_FAILURE
            scriptContent = benchmarkNotificationScript(benchmarks, failed = true)
        }
    }

    triggers {
        finishBuildTrigger {
            buildType = "${Dev.id}"
            successfulOnly = true
            branchFilter = "+:<default>"
            buildParams {
                // Customize only the benchmark dependencies, never the completed Dev build.
                for (build in benchmarks) {
                    param(BuildTypeRefs("override.dep", build)["env.SOURCE_DEV_VERSION"].name, "${Dev.depParamRefs["version.COMPOSE"]}")
                }
            }
        }
    }
    dependencies {
        snapshot(Dev) {
            // Attach the finished triggering build and its revisions, rather than republishing Dev.
            reuseBuilds = ReuseBuilds.SUCCESSFUL
            onDependencyFailure = FailureAction.FAIL_TO_START
            onDependencyCancel = FailureAction.FAIL_TO_START
        }
        for (build in benchmarks) {
            snapshot(build) {
                reuseBuilds = ReuseBuilds.NO
                onDependencyFailure = FailureAction.ADD_PROBLEM
                onDependencyCancel = FailureAction.ADD_PROBLEM
            }
        }
    }
})

private fun benchmarkNotificationScript(benchmarks: List<BuildType>, failed: Boolean): String {
    val result = if (failed) ":x: failed" else ":white_check_mark: finished successfully"
    val message = buildString {
        append("<%teamcity.serverUrl%/viewLog.html?buildId=%teamcity.build.id%|Dev benchmarks #%build.number%> $result")
        for (build in benchmarks) {
            val buildId = build.depParamRefs["teamcity.build.id"]
            val reportPath = build.depParamRefs["benchmark.report.path"]
            val reportUrl = "%teamcity.serverUrl%/repository/download/${build.id!!.value}/$buildId:id/$reportPath"
            val platform = build.name.removeSuffix(" benchmarks")
            append("\n$platform: <$reportUrl|index.html>")
        }
    }
    // Escape service-message syntax, including the pipes used in Slack links.
    val escapedMessage = message.escapeServiceMessage()
    val escapedChannel = DslContext.getParameter("compose.slack.channel").escapeServiceMessage()
    // Do not put reports in buildStatus: the Slack notifier truncates status text.
    // A quoted heredoc also prevents the shell from interpreting Slack markup.
    return """
        cat <<'TEAMCITY_NOTIFICATION'
        ##teamcity[notification notifier='slack' connectionId='PROJECT_EXT_254' sendTo='$escapedChannel' message='$escapedMessage']
        TEAMCITY_NOTIFICATION
    """.trimIndent()
}

private fun String.escapeServiceMessage() = replace("|", "||")
    .replace("'", "|'")
    .replace("\n", "|n")
    .replace("\r", "|r")
    .replace("[", "|[")
    .replace("]", "|]")
