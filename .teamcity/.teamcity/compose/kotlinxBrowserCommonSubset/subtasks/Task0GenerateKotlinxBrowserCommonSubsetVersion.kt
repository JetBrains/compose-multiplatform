package compose.kotlinxBrowserCommonSubset.subtasks

import compose.Vcs
import compose.common.linux
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.CheckoutMode
import jetbrains.buildServer.configs.kotlin.buildSteps.kotlinScript
import java.io.File

object Task0GenerateKotlinxBrowserCommonSubsetVersion : BuildType({
    name = "0. Generate version"

    val libName = compose.kotlinxBrowserCommonSubset.libName
    val publishingVersion = compose.kotlinxBrowserCommonSubset.defaultVersion

    params {
        param("version.$libName", "")
        param("version.type", "")
    }

    vcs {
        root(Vcs.ComposeMultiplatform)
        // The VCS root is needed only to generate a version for a specific repository state.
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
