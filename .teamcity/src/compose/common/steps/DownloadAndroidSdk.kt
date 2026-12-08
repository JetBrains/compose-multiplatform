package compose.common.steps

import jetbrains.buildServer.configs.kotlin.BuildSteps
import jetbrains.buildServer.configs.kotlin.buildSteps.script
import java.io.File

fun BuildSteps.downloadAndroidSdk() = script {
    name = "Download Android SDK"
    scriptContent = File("compose/scripts/downloadAndroidSdk.sh").readText()
    formatStderrAsError = true
}
