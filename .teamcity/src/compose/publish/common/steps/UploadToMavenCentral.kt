package compose.publish.common.steps

import jetbrains.buildServer.configs.kotlin.BuildStep
import jetbrains.buildServer.configs.kotlin.BuildSteps
import jetbrains.buildServer.configs.kotlin.buildSteps.script

fun BuildSteps.uploadFromMavenSpaceToMavenCentral(
    /**
     * For example,
     * org.jetbrains.compose:*:1.8.0-alpha01,org.jetbrains.compose.material3.adaptive:*:1.0.0-alpha01
     */
    fullCoordinates: List<String>,
    /**
     * for v1.8.0-alpha01
     */
    name: String,
) {
    if (fullCoordinates.isEmpty()) return
    val fullCoordinatesFormatted = fullCoordinates.joinToString(",")
    // TODO: change to `script {}` to `gradle {}`
    script {
        this.name = "Publish to Maven Central. $name"
        executionMode = BuildStep.ExecutionMode.RUN_ON_SUCCESS
        workingDir = "ci/build-helpers"
        scriptContent = """
            #!/bin/bash
            
            set -euo pipefail
            
            ./gradlew -p=cli reuploadArtifactsToMavenCentral --info --stacktrace -Pmaven.central.sign=true -Pmaven.central.coordinates=$fullCoordinatesFormatted -Pmaven.central.deployName="$name" --rerun-tasks
        """.trimIndent()
        formatStderrAsError = true
    }
}
