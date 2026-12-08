package compose.publish.subtasks

import compose.Vcs
import compose.common.jdk
import compose.common.linux
import compose.common.runAfter
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle

object Task2UberJar : BuildType({
    name = "2. Uber Jar"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")

        jdk()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:ci")
    }

    steps {
        gradle {
            name = "Publish"
            tasks = "clean publishToComposeRepo"
            jdkHome = "%env.JDK_21_0%"
            buildFile = "ci/compose-uber-jar/build.gradle.kts"
            gradleParams = "-Pcompose.version=%version.COMPOSE% --info --rerun-tasks"
            gradleWrapperPath = "ci/compose-uber-jar"
            enableStacktrace = true
            param("org.jfrog.artifactory.selectedDeployableServer.defaultModuleVersionConfiguration", "GLOBAL")
        }
    }

    dependencies {
        runAfter(Task1ComposePublishMain)
    }

    requirements {
        linux()
        jdk()
    }
})
