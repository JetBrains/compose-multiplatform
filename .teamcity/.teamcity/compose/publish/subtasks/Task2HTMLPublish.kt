package compose.publish.subtasks

import compose.Vcs
import compose.common.jdk
import compose.common.linux
import compose.common.runAfter
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.buildFeatures.perfmon
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle
import jetbrains.buildServer.configs.kotlin.triggers.vcs

object Task2HTMLPublish : BuildType({
    name = "2. HTML. Publish"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")

        param("env.MOZ_HEADLESS", "1")
        param("env.CHROME_BIN", DslContext.getParameter("compose.browser.chrome.path.linux"))
        param("env.DISPLAY", ":0")

        jdk()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:html")

        cleanCheckout = true
    }

    steps {
        gradle {
            name = "Publish"
            tasks = "kotlinUpgradeYarnLock publishAllPublicationsToInternalRepository"
            workingDir = "html"
            jdkHome = "%env.JDK_21_0%"
            gradleParams = "--rerun-tasks " +
                    "-PCOMPOSE_CORE_VERSION=%version.COMPOSE% " +
                    "-PCOMPOSE_WEB_VERSION=%version.COMPOSE% " +
                    "-Pcompose.version=%version.COMPOSE%"
        }
    }

    dependencies {
        runAfter(
            Task1ComposePublishMain,
            Task1GradlePluginPublish,
        )
    }

    requirements {
        linux()
        jdk()
    }
})
