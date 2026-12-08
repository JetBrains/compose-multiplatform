package compose.kotlinxBrowserCommonSubset.subtasks

import compose.Vcs
import compose.common.jdk
import compose.common.linux
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle

object Task1PublishKotlinxBrowserCommonSubset : BuildType({
    val libName = compose.kotlinxBrowserCommonSubset.libName

    name = "1. Publish"
    buildNumberPattern = "%version.$libName%"

    params {
        param(
            "version.$libName",
            "${Task0GenerateKotlinxBrowserCommonSubsetVersion.depParamRefs["version.$libName"]}",
        )
        jdk()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:html")

        branchFilter = "+:<default>"
        cleanCheckout = true
    }

    steps {
        gradle {
            name = "Publish to Compose Dev Maven"
            tasks = "publishAllPublicationsToInternalRepository"
            workingDir = "html/kotlinx-browser-common-subset"
            jdkHome = "%env.JDK_21_0%"
            gradleParams = "--rerun-tasks -Pdeploy.version=%version.$libName%"
        }
    }

    dependencies {
        snapshot(Task0GenerateKotlinxBrowserCommonSubsetVersion) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }

    requirements {
        linux()
        jdk()
    }
})
