package compose.storytale.subtasks

import compose.Vcs
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.CheckoutMode
import jetbrains.buildServer.configs.kotlin.buildSteps.kotlinScript
import java.io.File

object Task0GenerateStorytaleVersion : BuildType({
    name = "0. Generate Storytale version"

    val libName = compose.storytale.libName
    val publishingVersion = compose.storytale.defaultVersion

    params {
        param("version.$libName", "")
        param("version.type", "")
    }

    vcs {
        root(Vcs.Storytale)
        // Don't checkout repos
        // VCS roots are needed only to generate version for specific state of repositories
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
        equals("teamcity.agent.jvm.os.name", "Linux")
    }
})