package compose.composeHtmlEap.subtasks

import compose.Vcs
import compose.common.jdk
import compose.common.linux
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle

object Task1PublishComposeHtmlEap : BuildType({
    val libName = compose.composeHtmlEap.libName

    name = "1. Publish"
    buildNumberPattern = "%version.$libName%"

    params {
        param(
            "version.$libName",
            "${Task0GenerateComposeHtmlEapVersion.depParamRefs["version.$libName"]}",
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
            name = "Publish Compose HTML EAP to Compose Dev Maven"
            tasks =
                ":html-core-eap:publishAllPublicationsToInternalRepository " +
                    ":html-svg-eap:publishAllPublicationsToInternalRepository " +
                    ":internal-html-core-runtime-eap:publishAllPublicationsToInternalRepository " +
                    ":internal-html-serialization-eap:publishAllPublicationsToInternalRepository " +
                    ":compose-html-compiler-plugin:publishAllPublicationsToInternalRepository "
            workingDir = "html"
            jdkHome = "%env.JDK_21_0%"
            gradleParams =
                "--rerun-tasks " +
                    "-Pcompose.html.eap.enabled=true " +
                    "-Pcompose.html.eap.version=%version.$libName%"
        }

        gradle {
            name = "Publish Compose HTML EAP Gradle plugin"
            tasks = "publishAllPublicationsToInternalRepository"
            workingDir = "html"
            jdkHome = "%env.JDK_21_0%"
            gradleParams =
                "-p eap/compiler-plugin/gradle-plugin --rerun-tasks " +
                        "-Pcompose.html.eap.enabled=true " +
                        "-Pcompose.html.eap.version=%version.$libName%"
        }
    }

    dependencies {
        snapshot(Task0GenerateComposeHtmlEapVersion) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }

    requirements {
        linux()
        jdk()
    }
})
