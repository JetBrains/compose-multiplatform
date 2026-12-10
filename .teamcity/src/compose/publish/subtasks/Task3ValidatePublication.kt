package compose.publish.subtasks

import compose.IntegrationTestVersions
import compose.Library
import compose.Vcs
import compose.common.checkoutDependenciesCache
import compose.common.checkoutDependencyDirs
import compose.common.jdk
import compose.common.linux
import compose.common.runAfter
import compose.docker.ComposeDockerRegistryUrl
import compose.docker.composeDockerConnection
import compose.publishingLibraries
import compose.testMaterial3Version
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildSteps.GradleBuildStep
import jetbrains.buildServer.configs.kotlin.buildSteps.ScriptBuildStep
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle
import jetbrains.buildServer.configs.kotlin.buildSteps.script

val Task3ValidateGroup = listOf(
    Task3ValidatePublication,
    Task3ValidatePublicationGate,
    Task3ValidatePublicationExamples,
    Task3ValidatePublicationTemplatesTutorials,
    Task3ValidatePublicationJdk11,
)

object Task3ValidatePublication : BuildType({
    name = "3. Validate Publication"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(
            Task3ValidatePublicationExamples,
            Task3ValidatePublicationTemplatesTutorials,
            Task3ValidatePublicationJdk11,
        )
    }
})

private object Task3ValidatePublicationGate : BuildType({
    name = "3. Validate Publication (Gate)"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(
            Task2ComponentsPublish,
            Task2HTMLPublish,
        )
    }
})

private object Task3ValidatePublicationExamples : BuildType({
    name = "3. Validate (examples)"

    buildNumberPattern = "%version.COMPOSE%"
    artifactRules = """
        examples/chat/desktopApp/build/compose => examples/chat/build-compose
        examples/codeviewer/desktopApp/build/compose => examples/codeviewer/build-compose
        examples/graphics-2d/desktopApp/build/compose => examples/graphics-2d/build-compose
        examples/imageviewer/desktopApp/build/compose => examples/imageviewer/build-compose
        examples/issues/desktop/build/compose => examples/issues/build-compose
    """.trimIndent()

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")

        param("env.GRADLE_OPTS", "-Dorg.gradle.daemon=false -Dkotlin.incremental=false")
        checkoutDependencyDirs()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:examples", "+:ci/cache-redirector.init.gradle")
    }

    steps {
        // TODO: It takes too long. Run each example in parallel
        script {
            name = "Examples"
            workingDir = "examples"
            scriptContent = """
                #!/bin/bash
                
                set -euo pipefail
                
                ./validateExamples.sh %version.COMPOSE% ${IntegrationTestVersions.kotlinForExamples}
            """.trimIndent()
            formatStderrAsError = true
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = ScriptBuildStep.ImagePlatform.Linux
            dockerPull = true
        }
        script {
            name = "Examples with JS"
            workingDir = "examples"
            scriptContent = """
                #!/bin/bash
                
                set -euo pipefail
                
                ./validateExamplesWithJs.sh %version.COMPOSE% ${IntegrationTestVersions.kotlinForExamples}
            """.trimIndent()
            formatStderrAsError = true
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = ScriptBuildStep.ImagePlatform.Linux
            dockerPull = true
        }
    }

    features {
        composeDockerConnection()
        checkoutDependenciesCache("compose-validate-examples")
    }

    dependencies {
        runAfter(Task3ValidatePublicationGate)
    }

    requirements {
        linux()
    }
})

private object Task3ValidatePublicationTemplatesTutorials : BuildType({
    name = "3. Validate (templates, tutorials)"

    buildNumberPattern = "%version.COMPOSE%"
    artifactRules = """
        ci/templates/desktop-template/build/compose => desktop-template/build-compose
        ci/templates/multiplatform-template/build/compose => multiplatform-template/build-compose
    """.trimIndent()

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
        param("version.COMPOSE_MATERIAL3", testMaterial3Version ?: "${Task0GenerateVersion.depParamRefs["version.COMPOSE_MATERIAL3"]}")

        param("env.GRADLE_OPTS", "-Dorg.gradle.daemon=false -Dkotlin.incremental=false")
        checkoutDependencyDirs()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:ci", "+:tutorials")
    }

    steps {
        gradle {
            name = "Desktop template"
            tasks = "package packageReleaseDistributionForCurrentOS"
            workingDir = "ci/templates/desktop-template"
            gradleParams = "-Pcompose.version=%version.COMPOSE% -Pkotlin.version=${IntegrationTestVersions.kotlinForExamples}"
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = GradleBuildStep.ImagePlatform.Linux
            dockerPull = true
            param("org.jfrog.artifactory.selectedDeployableServer.defaultModuleVersionConfiguration", "GLOBAL")
        }

        gradle {
            name = "Multiplatform template"
            tasks = "package packageReleaseDistributionForCurrentOS"
            workingDir = "ci/templates/multiplatform-template"
            gradleParams = "-Pcompose.version=%version.COMPOSE% -Pkotlin.version=${IntegrationTestVersions.kotlinForExamples} --rerun-tasks"
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = GradleBuildStep.ImagePlatform.Linux
            dockerPull = true
        }

        val material3VersionArg = if (publishingLibraries.contains(Library.COMPOSE_MATERIAL3)) {
            "-Dcompose.material3.version=%version.COMPOSE_MATERIAL3%"
        } else {
            ""
        }
        script {
            name = "Maven test project"
            workingDir = "ci/templates/maven-test-project"
            scriptContent = """
                #!/bin/bash
                set -euo pipefail
                
                # Start X server
                Xvfb :1 -screen 0 1920x1080x24 -extension RANDR +extension GLX & export DISPLAY=:1.0
                
                ./check.sh -Dcompose.version=%version.COMPOSE% -Dkotlin.version=${IntegrationTestVersions.kotlinForMavenProjectTemplate} $material3VersionArg
            """.trimIndent()
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = ScriptBuildStep.ImagePlatform.Linux
            dockerPull = true
        }
        gradle {
            name = "Tutorials"
            tasks = "check"
            workingDir = "tutorials/checker"
            gradleParams = "-Pcompose.version=%version.COMPOSE%"
            jdkHome = "%env.JDK_21_0%"
        }
    }

    dependencies {
        runAfter(Task3ValidatePublicationGate)
    }

    features {
        composeDockerConnection()
        checkoutDependenciesCache("compose-validate-templates-tutorials", cacheMavenRepository = true)
    }

    requirements {
        linux()
        jdk()
    }
})

private object Task3ValidatePublicationJdk11 : BuildType({
    name = "3. Validate (JDK 11)"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
        param("version.COMPOSE_MATERIAL3", testMaterial3Version ?: "${Task0GenerateVersion.depParamRefs["version.COMPOSE_MATERIAL3"]}")
        checkoutDependencyDirs()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:ci")
    }

    steps {
        val material3VersionArg = if (publishingLibraries.contains(Library.COMPOSE_MATERIAL3)) {
            "-Dcompose.material3.version=%version.COMPOSE_MATERIAL3%"
        } else {
            ""
        }
        // JAVA_11_HOME is provided by the compose-linux-tests image.
        script {
            name = "Maven test project (JDK 11)"
            workingDir = "ci/templates/maven-test-project"
            scriptContent = """
                #!/bin/bash
                set -euo pipefail
                export JAVA_HOME=${'$'}JAVA_11_HOME PATH=${'$'}JAVA_11_HOME/bin:${'$'}PATH && java -version

                # Start X server
                Xvfb :1 -screen 0 1920x1080x24 -extension RANDR +extension GLX & export DISPLAY=:1.0

                ./check.sh -Dcompose.version=%version.COMPOSE% -Dkotlin.version=${IntegrationTestVersions.kotlinForMavenProjectTemplate} $material3VersionArg
            """.trimIndent()
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = ScriptBuildStep.ImagePlatform.Linux
            dockerPull = true
        }
        script {
            name = "Gradle test project (JDK 11)"
            workingDir = "ci/templates/gradle-jdk11-test"
            scriptContent = """
                #!/bin/bash
                set -euo pipefail
                export JAVA_HOME=${'$'}JAVA_11_HOME PATH=${'$'}JAVA_11_HOME/bin:${'$'}PATH && java -version

                # Start X server
                Xvfb :1 -screen 0 1920x1080x24 -extension RANDR +extension GLX & export DISPLAY=:1.0

                ./gradlew --no-daemon -Pcompose.version=%version.COMPOSE% -Pkotlin.version=${IntegrationTestVersions.kotlinForExamples} run
            """.trimIndent()
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = ScriptBuildStep.ImagePlatform.Linux
            dockerPull = true
        }
    }

    dependencies {
        runAfter(Task3ValidatePublicationGate)
    }

    features {
        composeDockerConnection()
        checkoutDependenciesCache("compose-validate-jdk11", cacheMavenRepository = true)
    }

    requirements {
        linux()
    }
})
