package compose.storytale.subtasks

import compose.Vcs
import jetbrains.buildServer.configs.kotlin.BuildStep.ExecutionMode
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildSteps.script
import java.io.File

object Task1PublishAllStorytale : BuildType({
    val libName = compose.storytale.libName

    name = "Publish All Storytale"
    buildNumberPattern = "%version.${libName}%"

    vcs {
        root(Vcs.Storytale)
        cleanCheckout = true
    }

    params {
        param("version.${libName}", "${Task0GenerateStorytaleVersion.depParamRefs["version.${libName}"]}")

        param("env.JAVA_HOME", "%env.JDK_21_0%")
    }

    dependencies {
        snapshot(Task0GenerateStorytaleVersion) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }

    requirements {
        contains("teamcity.agent.jvm.os.name", "Mac OS X")
        contains("teamcity.agent.jvm.os.arch", "aarch64")
        exists("env.JDK_21_0")
    }

    steps {
        script {
            name = "Download Android SDK"
            executionMode = ExecutionMode.RUN_ON_SUCCESS
            scriptContent = File("compose/scripts/downloadAndroidSdk.sh").readText()
        }
        script {
            name = "Publish All Storytale to MavenLocal And Build Examples"
            executionMode = ExecutionMode.RUN_ON_SUCCESS
            scriptContent = """
                ./gradlew publishToMavenLocal -Pstorytale.deploy.version=%version.$libName% --rerun-tasks
                
                cd examples 
                ../gradlew wasmJsBrowserStoriesProductionExecutableDistribution -Pstorytale.deploy.version=%version.$libName% --rerun-tasks
                ../gradlew desktopStorytaleGenerate -Pstorytale.deploy.version=%version.$libName% --rerun-tasks
            """.trimIndent()
        }

        script {
            name = "Publish All Storytale to ComposeRepo Maven"
            executionMode = ExecutionMode.RUN_ON_SUCCESS
            scriptContent = """
                TEAMCITY_PUBLICATION=1 ./gradlew publishAllPublicationsToComposeRepoRepository -Pstorytale.deploy.version=%version.$libName% --rerun-tasks
            """.trimIndent()
        }

        script {
            name = "GitHub Release"
            scriptContent = """
                #!/bin/bash
                set -euo pipefail
                
                MESSAGE=""
                DRAFT="true"
                
                if [[ "%version.${libName}%" =~ ^[0-9\.]*${'$'} ]]; then
                    PRE=false
                else
                    PRE=true
                fi
                
                VERSION=%version.${libName}%
                BRANCH=${Vcs.Storytale.paramRefs.buildVcsNumber}
                GH_ACCESS_TOKEN=${'$'}GH_COMPOSE_RELEASE_TOKEN
                
                REPO_OWNER=Kotlin
                REPO_NAME=Storytale
                
                API_JSON=${'$'}(printf '{"tag_name": "v%s","target_commitish": "%s","name": "%s","body": "%s","draft": %s,"prerelease": %s}' "${'$'}VERSION" "${'$'}BRANCH" "${'$'}VERSION" "${'$'}MESSAGE" "${'$'}DRAFT" "${'$'}PRE" )
                API_RESPONSE_STATUS=${'$'}(curl -H "Authorization: token ${'$'}GH_ACCESS_TOKEN" --data "${'$'}API_JSON" -s -i https://api.github.com/repos/${'$'}REPO_OWNER/${'$'}REPO_NAME/releases)
                echo "${'$'}API_RESPONSE_STATUS"
            """.trimIndent()
            formatStderrAsError = true
        }
    }
})