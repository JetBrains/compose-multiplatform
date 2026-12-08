package compose.pullRequests

import compose.Vcs
import compose.docker.ComposeDockerRegistryUrl
import compose.docker.composeDockerConnection
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.AbsoluteId
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.buildFeatures.XmlReport
import jetbrains.buildServer.configs.kotlin.buildFeatures.perfmon
import jetbrains.buildServer.configs.kotlin.buildFeatures.xmlReport
import jetbrains.buildServer.configs.kotlin.buildSteps.GradleBuildStep.ImagePlatform.Linux
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle
import jetbrains.buildServer.configs.kotlin.triggers.finishBuildTrigger

const val pathToProject = "compose/integrations/composable-test-cases"

object IntegrationComposableTests : BuildType({
    name = "Integration Composable tests"

    val kotlinArtifactsBuildId = DslContext.getParameter("compose.kotlin.artifacts.build.id")

    params {
        text(
            "version.KOTLIN",
            "%dep.$kotlinArtifactsBuildId.build.number%",
            label = "Kotlin version",
            description = "Leave blank to use the hard-coded version in the VCS",
            allowEmpty = true,
            display = ParameterDisplay.PROMPT
        )
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:$pathToProject")

        excludeDefaultBranchChanges = true
    }

    steps {
        gradle {
            name = "Test"
            tasks = "allTests"
            workingDir = pathToProject
            gradleParams = "-Pkotlin.version=%version.KOTLIN% -Pkotlin.native.version=%version.KOTLIN% --rerun-tasks"
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = Linux
            dockerPull = true
        }
    }

    triggers {
        finishBuildTrigger {
            buildType = kotlinArtifactsBuildId
            successfulOnly = true
            buildParams {
                param("version.KOTLIN", "%dep.$kotlinArtifactsBuildId.build.number%")
            }
        }
    }

    dependencies {
        artifacts(AbsoluteId(kotlinArtifactsBuildId)) {
            buildRule = lastSuccessful()
            artifactRules = "maven.zip!** => $pathToProject/build/maven-project"

        }
//        snapshot(AbsoluteId(kotlinArtifactsBuildId)) {}
    }


    features {
        perfmon {
        }
        xmlReport {
            reportType = XmlReport.XmlReportType.JUNIT
            rules = "**/build/test-results/**.xml"
        }

        composeDockerConnection()
    }

    requirements {
        equals("teamcity.agent.jvm.os.name", "Linux")
    }
})
