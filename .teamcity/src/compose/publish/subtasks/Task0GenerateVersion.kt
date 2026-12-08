package compose.publish.subtasks

import compose.Library
import compose.Vcs
import compose.common.linux
import compose.publishingVersion
import compose.publishingLibraries
import jetbrains.buildServer.configs.kotlin.AbsoluteId
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.CheckoutMode
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.ReuseBuilds
import jetbrains.buildServer.configs.kotlin.buildSteps.kotlinScript
import java.io.File

object Task0GenerateVersion : BuildType({
    name = "0. Generate version"

    if (Library.COMPOSE !in publishingLibraries) {
        error("COMPOSE should be publishingLibraries.")
    }

    params {
        for (library in publishingLibraries) {
            param("version.${library.name}", "")
        }
        param("version.type", "")
    }

    vcs {
        root(Vcs.ComposeMultiplatform)
        root(Vcs.ComposeMultiplatformCore)
        root(DslContext.settingsRoot)

        // Don't checkout repos
        // VCS roots are needed only to generate version for specific state of repositories
        checkoutMode = CheckoutMode.MANUAL

        showDependenciesChanges = true
    }

    // A project outside of VCS, to provide a source of truth for child projects Main and Latest release branch to
    // have the same build counter for builds
    val buildCounterProjectId = AbsoluteId(DslContext.getParameter("compose.build.counter.id"))
    val buildCounterRef = "%dep.$buildCounterProjectId.build.counter%"

    steps {
        for (library in publishingLibraries) {
            val libName = library.name
            kotlinScript {
                name = "version.$libName"
                content = File("compose/publish/subtasks/scripts/generateVersion.kts").readText()
                arguments =
                    "version.$libName %version.type% ${library.publishingVersion} $buildCounterRef %teamcity.build.branch%"
            }
        }
        kotlinScript {
            name = "buildNumber"
            content = """
                println("##teamcity[buildNumber '%version.COMPOSE%']")
            """.trimIndent()
        }
    }

    dependencies {
        snapshot(buildCounterProjectId) {
            onDependencyFailure = FailureAction.FAIL_TO_START
            reuseBuilds = ReuseBuilds.NO
        }
    }

    requirements {
        linux()
    }
})
