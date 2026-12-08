package compose.common.steps

import compose.docker.ComposeDockerRegistryUrl
import jetbrains.buildServer.configs.kotlin.BuildSteps
import jetbrains.buildServer.configs.kotlin.buildSteps.script
import jetbrains.buildServer.configs.kotlin.buildSteps.ScriptBuildStep.ImagePlatform.Linux

fun BuildSteps.gradleWithXServer(
    name: String,
    tasks: String,
    gradleParams: String = "",
    workingDir: String = ".",
) = script {
    this.name = name
    scriptContent = """
        #!/bin/bash
        set -euo pipefail
        
        # Start X server
        Xvfb :1 -screen 0 1920x1080x24 -extension RANDR +extension GLX & export DISPLAY=:1.0
        
        $workingDir/gradlew $tasks $gradleParams
    """.trimIndent()
    dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
    dockerImagePlatform = Linux
    dockerPull = true
}
