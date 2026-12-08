package compose.publish.subtasks

import compose.Vcs
import compose.publishingLibraries
import jetbrains.buildServer.configs.kotlin.BuildStep
import jetbrains.buildServer.configs.kotlin.BuildSteps
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.Template
import jetbrains.buildServer.configs.kotlin.buildFeatures.XmlReport
import jetbrains.buildServer.configs.kotlin.buildFeatures.perfmon
import jetbrains.buildServer.configs.kotlin.buildFeatures.xmlReport
import jetbrains.buildServer.configs.kotlin.buildSteps.kotlinScript
import jetbrains.buildServer.configs.kotlin.buildSteps.script
import java.io.File

// from https://github.com/JetBrains/compose-multiplatform-core/blame/bc9a167b6adceb26b883a6d201068f81396f8e63/buildSrc/private/src/main/kotlin/androidx/build/LibraryVersionsService.kt#L83
const val hardCodedAndroidxVersion = "9999.0.0"

object Task1ComposeTemplate : Template({
    name = "1. Compose Template"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        for (library in publishingLibraries) {
            val libName = library.name
            param("version.$libName", "${Task0GenerateVersion.depParamRefs["version.$libName"]}")
        }

        param("env.GRADLE_OPTS", "-Dorg.gradle.daemon=false")
    }

    vcs {
        root(Vcs.ComposeMultiplatformCore)
    }

    features {
        perfmon {

        }
        xmlReport {
            reportType = XmlReport.XmlReportType.JUNIT
            rules = "**/build/test-results/**.xml"
        }
    }
})

/**
 * Check that CI overrides all versions, and don't publish [hardCodedAndroidxVersion]
 */
fun BuildSteps.versionOverrideCheck(
    repoFolder: String = "out/repository",
) {
    script {
        name = "Check that CI overrides all versions"
        executionMode = BuildStep.ExecutionMode.RUN_ON_SUCCESS
        scriptContent = """
                #!/bin/bash
                set -euo pipefail
                cd $repoFolder

                # check that we don't publish the hardcoded version
                if find . -name "*$hardCodedAndroidxVersion*" | grep -q "."; then
                    echo "$hardCodedAndroidxVersion is found in the publishing libraries. Make sure that you override all library versions by CI by passing jetbrains.publication.version"
                    exit 1
                fi            
            """.trimIndent()
        formatStderrAsError = true
    }
}

fun BuildSteps.uploadToMavenSpace(
    repoFolder: String = "out/repository",
    /**
     * for example org/jetbrains/compose
     */
    packageFolder: String
) {
    kotlinScript {
        name = "Upload to Maven ($packageFolder)"
        executionMode = BuildStep.ExecutionMode.RUN_ON_SUCCESS
        content = File("compose/publish/subtasks/scripts/uploadToMavenSpace.kts").readText()
        arguments = "$repoFolder $packageFolder"
    }
}

val androidxPublishingArgs =
    "-Pjetbrains.publication.libraries=${publishingLibraries.joinToString(",") { it.name }} " +
    publishingLibraries.joinToString(" ") {
        val name = it.name
        "-Pjetbrains.publication.version.$name=%version.$name%"
    }
