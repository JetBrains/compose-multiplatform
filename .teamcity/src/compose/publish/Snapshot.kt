package compose.publish

import compose.Vcs
import compose.publish.common.publishVcsLabellingNeededParams
import compose.publish.subtasks.Task0GenerateVersion
import compose.publish.subtasks.Task4Artifacts
import compose.publishingLibraries
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.ReuseBuilds
import jetbrains.buildServer.configs.kotlin.triggers.vcs

object Snapshot : BuildType({
    id("AllPersonalBuild")
    name = "Snapshot"
    description = """
        For private builds and for just checking that publishing works. Overrides the previous build. Example 1.4.0-alpha01+snapshot.my-feature-branch
        Any branch, Maven Dev.
        Runs after changes are detected in the default branch.
    """.trimIndent()

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    // limit number of concurrent builds because they build the same version
    maxRunningBuildsPerBranch = "*:1"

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

    triggers {
        vcs {
            branchFilter = """
                +:<default>
            """.trimIndent()
        }
    }

    dependencies {
        snapshot(Task4Artifacts) {
            onDependencyFailure = FailureAction.FAIL_TO_START
            reuseBuilds = ReuseBuilds.NO
        }
    }
})
