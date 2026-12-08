package compose.publish

import compose.Vcs
import compose.publish.common.publishVcsLabellingNeededParams
import compose.publish.subtasks.*
import compose.publishingLibraries
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.ReuseBuilds

object SnapshotWithoutTests : BuildType({
    name = "Snapshot (without tests)"
    description = """
        For private builds and for just checking that publishing works. Overrides the previous build. Example 1.4.0-alpha01+snapshot.my-feature-branch. 
        All tests and checks are disabled.
        Any branch, Maven Dev.
    """.trimIndent()

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param(Task0GenerateVersion.reverseDepParamRefs["version.type"].name, "SNAPSHOT")
        for (library in publishingLibraries) {
            val libName = library.name
            param("version.$libName", "${Task0GenerateVersion.depParamRefs["version.$libName"]}")
        }
        publishVcsLabellingNeededParams()
    }

    vcs {
        root(Vcs.ComposeMultiplatform)
        root(Vcs.ComposeMultiplatformCore)

        showDependenciesChanges = true
    }

    dependencies {
        snapshot(Task1ComposePublishMain) {
            onDependencyFailure = FailureAction.FAIL_TO_START
            reuseBuilds = ReuseBuilds.NO
        }
        snapshot(Task1GradlePluginPublish) {
            onDependencyFailure = FailureAction.FAIL_TO_START
            reuseBuilds = ReuseBuilds.NO
        }
        snapshot(Task2ComponentsPublish) {
            onDependencyFailure = FailureAction.FAIL_TO_START
            reuseBuilds = ReuseBuilds.NO
        }
        snapshot(Task2HTMLPublish) {
            onDependencyFailure = FailureAction.FAIL_TO_START
            reuseBuilds = ReuseBuilds.NO
        }
    }
})
