package compose.publish.subtasks

import compose.Vcs
import compose.common.runAfter
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction

// TODO: It's probably better to split it into:
//  - Run unit tests and API checks
//  - Publishing artifacts
//  - Run E2E tests against published artifacts
object Task4Artifacts : BuildType({
    name = "4. Artifacts"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:. => ./compose-multiplatform")
        root(Vcs.ComposeMultiplatformCore, "+:. => +:. => ./compose-multiplatform-core")

        showDependenciesChanges = true
    }

    dependencies {
        runAfter(
            Task1ComposePublishMain,
            Task1GradlePluginPublish,
            Task2UberJar,
            Task2HTMLPublish,
            Task2HTMLTest,
            Task2ComponentsPublish,
            Task3ComponentsTest,
            Task3ValidatePublication,
            Task3GradlePluginTest,
        )
    }
})
