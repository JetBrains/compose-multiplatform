package compose.publish.subtasks

import compose.Vcs
import compose.common.jdk
import compose.common.linux
import compose.common.macOS
import compose.common.runAfter
import compose.common.xcode
import jetbrains.buildServer.configs.kotlin.BuildSteps
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle

val Task2ComponentsPublishGroup = listOf(
    Task2ComponentsPublish,
    Task2ComponentsPublishGate,
    Task2ComponentsPublishJvm,
    Task2ComponentsPublishWeb,
    Task2ComponentsPublishNative,
)

object Task2ComponentsPublish : BuildType({
    name = "2. Components. Publish"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    dependencies {
        runAfter(
            Task2ComponentsPublishJvm,
            Task2ComponentsPublishWeb,
            Task2ComponentsPublishNative,
        )
    }
})

private object Task2ComponentsPublishGate : BuildType({
    name = "2. Components. Publish (Gate)"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    dependencies {
        runAfter(
            Task1ComposePublishMain,
            Task1GradlePluginPublish
        )
    }
})

private object Task2ComponentsPublishJvm : BuildType({
    name = "2. Components. Publish. JVM"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:components")

        cleanCheckout = true
    }

    steps {
        publishComponentsToComposeRepoRepository(
            "Android",
            "Desktop",
        )
    }

    dependencies {
        runAfter(Task2ComponentsPublishGate)
    }

    requirements {
        linux()
        jdk()
    }
})


private object Task2ComponentsPublishWeb : BuildType({
    name = "2. Components. Publish. Web"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:components")

        cleanCheckout = true
    }

    steps {
        publishComponentsToComposeRepoRepository(
            "Js",
            "WasmJs",
        )
    }

    dependencies {
        runAfter(Task2ComponentsPublishGate)
    }

    requirements {
        linux()
        jdk()
    }
})

private object Task2ComponentsPublishNative : BuildType({
    name = "2. Components. Publish. Native"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:components")

        cleanCheckout = true
    }

    steps {
        publishComponentsToComposeRepoRepository(
            "KotlinMultiplatform",
            "IosArm64",
            "IosSimulatorArm64",
            "MacosArm64",
        )
    }

    dependencies {
        snapshot(Task2ComponentsPublishGate) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }

    requirements {
        macOS()
        xcode()
        jdk()
    }
})

private fun BuildSteps.publishComponentsToComposeRepoRepository(vararg platforms: String) {
    gradle {
        name = "Publish"
        tasks = platforms.joinToString(" ") { "publish${it}PublicationToComposeRepoRepository" }
        workingDir = "components"
        jdkHome = "%env.JDK_21_0%"
        gradleParams = "--rerun-tasks " +
                "-Pcompose.version=%version.COMPOSE% " +
                "-Pdeploy.version=%version.COMPOSE%"
    }
}
