package compose.publish.subtasks

import compose.Library
import compose.common.dependenciesCache
import compose.common.jdk
import compose.common.linux
import compose.common.linuxWithMoreMemory
import compose.common.macOS
import compose.common.runAfter
import compose.common.steps.downloadAndroidSdk
import compose.common.xcode
import compose.publishingLibraries
import jetbrains.buildServer.configs.kotlin.BuildSteps
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle

val Task1ComposePublishMainGroup = listOf(
    Task1ComposePublishMain,
    Task1ComposePublishMainGate,
    Task1ComposePublishMainJvm,
    Task1ComposePublishMainCommon,
    Task1ComposePublishMainWeb,
    Task1ComposePublishMainNative,
)

object Task1ComposePublishMain : BuildType({
    name = "1. Compose. Publish. Main"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(
            Task1ComposePublishMainJvm,
            Task1ComposePublishMainCommon,
            Task1ComposePublishMainWeb,
            Task1ComposePublishMainNative,
        )
    }
})

private object Task1ComposePublishMainGate : BuildType({
    name = "1. Compose. Publish. Main (Gate)"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(
            Task0GenerateVersion,
        )
    }
})

private object Task1ComposePublishMainCommon : BuildType({
    templates(Task1ComposeTemplate)
    name = "1. Compose. Publish. Main. Common"

    vcs {
        cleanCheckout = true
    }

    steps {
        publishCompose("common")
        versionOverrideCheck()
        for (library in publishingLibraries) {
            uploadToMavenSpace(library)
        }
    }

    features {
        dependenciesCache("compose-common-gradle-deps")
    }

    dependencies {
        runAfter(Task1ComposePublishMainGate)
    }

    requirements {
        linux()
        jdk()
    }
})

private object Task1ComposePublishMainJvm : BuildType({
    templates(Task1ComposeTemplate)
    name = "1. Compose. Publish. Main. JVM"

    vcs {
        cleanCheckout = true
    }

    steps {
        publishCompose("jvm,android")
        versionOverrideCheck()
        for (library in publishingLibraries) {
            uploadToMavenSpace(library)
        }
    }

    features {
        dependenciesCache("compose-jvm-gradle-deps")
    }

    dependencies {
        runAfter(Task1ComposePublishMainGate)
    }

    requirements {
        linuxWithMoreMemory()
        jdk()
    }
})

private object Task1ComposePublishMainWeb : BuildType({
    templates(Task1ComposeTemplate)
    name = "1. Compose. Publish. Main. Web"

    vcs {
        cleanCheckout = true
    }

    steps {
        publishCompose("web")
        versionOverrideCheck()
        for (library in publishingLibraries) {
            uploadToMavenSpace(library)
        }
    }

    features {
        dependenciesCache("compose-web-gradle-deps")
    }

    dependencies {
        runAfter(Task1ComposePublishMainGate)
    }

    requirements {
        linux()
        jdk()
    }
})

private object Task1ComposePublishMainNative : BuildType({
    templates(Task1ComposeTemplate)
    name = "1. Compose. Publish. Main. Native"

    vcs {
        cleanCheckout = true
    }

    steps {
        downloadAndroidSdk()
        publishCompose("macos,ios,tvos,watchos,linux,mingw")
        versionOverrideCheck()
        for (library in publishingLibraries) {
            uploadToMavenSpace(library)
        }
    }

    features {
        dependenciesCache("compose-native-gradle-deps")
    }

    dependencies {
        runAfter(Task1ComposePublishMainGate)
    }

    requirements {
        macOS()
        xcode()
        jdk()
    }
})

private fun BuildSteps.publishCompose(platform: String) {
    gradle {
        name = "Publish"
        tasks = "publishComposeJb"
        jdkHome = "%env.JDK_21_0%"
        gradleParams = "-Pcompose.platforms=$platform --rerun-tasks $androidxPublishingArgs"
    }
}

private fun BuildSteps.uploadToMavenSpace(library: Library) {
    val libraryPackageFolder = library.mavenCoordinates
        .substringBefore(":")
        .replace(".", "/")

    // TODO: Inline this function, it's the only place where the version is used
    uploadToMavenSpace(packageFolder = libraryPackageFolder)
}
