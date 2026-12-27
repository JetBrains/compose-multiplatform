package compose.publish.subtasks

import compose.Vcs
import compose.common.checkoutDependenciesCache
import compose.common.checkoutDependencyDirs
import compose.common.linuxWithMoreMemory
import compose.common.runAfter
import compose.docker.ComposeDockerRegistryUrl
import compose.docker.composeDockerConnection
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.buildFeatures.perfmon
import jetbrains.buildServer.configs.kotlin.buildSteps.GradleBuildStep.ImagePlatform.Linux
import jetbrains.buildServer.configs.kotlin.buildSteps.ScriptBuildStep
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle
import jetbrains.buildServer.configs.kotlin.buildSteps.script
import jetbrains.buildServer.configs.kotlin.triggers.vcs

object Task2HTMLTest : BuildType({
    name = "2. HTML. Test"

    buildNumberPattern = "%version.COMPOSE%"
    artifactRules = "html/compose-compiler-integration/build/temp/cloned-*/build.log => compose-compiler-integration-logs.zip"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")

        param("env.MOZ_HEADLESS", "1")
        param("env.CHROME_BIN", "/usr/bin/google-chrome-stable")
        param("env.DISPLAY", ":0")

        checkoutDependencyDirs()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:html")
    }

    steps {
        // The docker image stores Selenium drivers in /root/.gradle/selenium,
        // but SeleniumDriverPlugin resolves them via gradleUserHomeDir, which is moved into the checkout by the cache
        script {
            name = "Copy Selenium drivers"
            scriptContent = """
                #!/bin/bash
                set -euo pipefail
                : "${'$'}{GRADLE_USER_HOME:?GRADLE_USER_HOME is not set}"
                mkdir -p "${'$'}GRADLE_USER_HOME"
                cp -r /root/.gradle/selenium "${'$'}GRADLE_USER_HOME/"
            """.trimIndent()
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = ScriptBuildStep.ImagePlatform.Linux
            dockerPull = true
        }
        gradle {
            name = "Test"
            tasks = "kotlinUpgradeYarnLock build :compose-compiler-integration:checkComposeCases"
            workingDir = "html"
            gradleParams = "--rerun-tasks --max-workers=1 " +
                    "-PCOMPOSE_CORE_VERSION=%version.COMPOSE% " +
                    "-PCOMPOSE_WEB_VERSION=%version.COMPOSE% " +
                    "-Pcompose.version=%version.COMPOSE%"
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = Linux
            dockerPull = true
        }
    }

    features {
        composeDockerConnection()
        checkoutDependenciesCache("compose-html-test")
    }

    dependencies {
        runAfter(
            Task1ComposePublishMain,
            Task1GradlePluginPublish,
        )
    }

    requirements {
        linuxWithMoreMemory()
    }
})
