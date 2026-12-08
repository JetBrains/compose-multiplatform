package compose.composeHtmlEap.subtasks

import compose.Vcs
import compose.common.linux
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.CheckoutMode
import jetbrains.buildServer.configs.kotlin.buildSteps.kotlinScript
import java.io.File

object Task0GenerateComposeHtmlEapVersion : BuildType({
    name = "0. Generate version"

    val libName = compose.composeHtmlEap.libName
    val publishingVersion = compose.composeHtmlEap.defaultVersion

    params {
        param("version.$libName", "")
        param("version.type", "")
    }

    vcs {
        root(Vcs.ComposeMultiplatform)
        checkoutMode = CheckoutMode.MANUAL
        showDependenciesChanges = true
    }

    steps {
        kotlinScript {
            name = "version.$libName"
            content = File("compose/publish/subtasks/scripts/generateVersion.kts").readText()
            arguments =
                "version.$libName %version.type% $publishingVersion %build.counter% %teamcity.build.branch%"
        }
        kotlinScript {
            name = "buildNumber"
            content = """
                println("##teamcity[buildNumber '%version.${libName}%']")
            """.trimIndent()
        }
    }

    requirements {
        linux()
    }
})
