package compose.publish.subtasks

import compose.Vcs
import compose.common.jdk
import compose.common.linux
import compose.common.runAfter
import compose.publish.common.steps.uploadFromMavenSpaceToMavenCentral
import compose.publishingLibraries
import compose.registeredMavenCentralNamespaces
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildFeatures.notifications
import jetbrains.buildServer.configs.kotlin.buildSteps.script

val Task5PublicDraftPublicationGroup = listOf(
    Task5PublicDraftPublication,
    Task5PublicDraftPublicationGate,
    Task5PublishGitHubRelease,
    Task5UploadToMavenCentral,
)

object Task5PublicDraftPublication : BuildType({
    name = "5. Public Draft Publication"
    description = "Publish things to public repositories that are still not visible to the public"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(
            Task5PublishGitHubRelease,
            Task5UploadToMavenCentral,
        )
    }
})

private object Task5PublicDraftPublicationGate : BuildType({
    name = "5. Public Draft Publication (Gate)"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(
            Task4Artifacts
        )
    }
})

private object Task5PublishGitHubRelease : BuildType({
    name = "5. Publish GitHub Release"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:. => ./compose-multiplatform")
        root(Vcs.ComposeMultiplatformCore, "+:. => ./compose-multiplatform-core")

        showDependenciesChanges = true
    }

    steps {
        script {
            name = "GitHub Release"
            scriptContent = """
                #!/bin/bash
                set -euo pipefail
                
                MESSAGE=""
                DRAFT="true"
                
                if [[ "%version.COMPOSE%" =~ ^[0-9\.]*${'$'} ]]; then
                    PRE=false
                else
                    PRE=true
                fi
                
                VERSION=%version.COMPOSE%
                BRANCH=${Vcs.ComposeMultiplatform.paramRefs.buildVcsNumber}
                GH_ACCESS_TOKEN=${'$'}GH_COMPOSE_RELEASE_TOKEN
                
                REPO_OWNER=JetBrains
                REPO_NAME=compose-multiplatform
                
                API_JSON=${'$'}(printf '{"tag_name": "v%s","target_commitish": "%s","name": "%s","body": "%s","draft": %s,"prerelease": %s}' "${'$'}VERSION" "${'$'}BRANCH" "${'$'}VERSION" "${'$'}MESSAGE" "${'$'}DRAFT" "${'$'}PRE" )
                API_RESPONSE_STATUS=${'$'}(curl -H "Authorization: token ${'$'}GH_ACCESS_TOKEN" --data "${'$'}API_JSON" -s -i https://api.github.com/repos/${'$'}REPO_OWNER/${'$'}REPO_NAME/releases)
                echo "${'$'}API_RESPONSE_STATUS"
            """.trimIndent()
            formatStderrAsError = true
        }
    }

    features {
        notifications {
            enabled = false
            notifierSettings = slackNotifier {
                connection = "PROJECT_EXT_254"
                sendTo = DslContext.getParameter("compose.slack.channel")
                messageFormat = simpleMessageFormat()
            }
            branchFilter = """
                +:<default>
                +:release/*
            """.trimIndent()
            buildFailedToStart = true
            buildFailed = true
            buildFinishedSuccessfully = true
        }
    }

    dependencies {
        runAfter(Task5PublicDraftPublicationGate)
    }

    requirements {
        linux()
    }
})

private object Task5UploadToMavenCentral : BuildType({
    name = "5. Upload to Maven Central (Optional)"

    buildNumberPattern = "%version.COMPOSE%"

    vcs {
        root(Vcs.ComposeMultiplatform, "+:ci/build-helpers")
    }

    params {
        for (library in publishingLibraries) {
            val libName = library.name
            param("version.$libName", "${Task0GenerateVersion.depParamRefs["version.$libName"]}")
        }

        jdk()
        param("env.GRADLE_OPTS", "-Dorg.gradle.daemon=false")
    }

    steps {
        registeredMavenCentralNamespaces.map { namespace ->
            uploadFromMavenSpaceToMavenCentral(
                fullCoordinates = publishingLibraries
                    .filter { it.mavenCoordinates.startsWith(namespace, ignoreCase = true) }
                    .map {
                        val libName = it.name
                        it.mavenCoordinates + ":%version.$libName%"
                    },
                name = "CMP %version.COMPOSE% ($namespace)"
            )
        }
    }

    dependencies {
        runAfter(Task5PublicDraftPublicationGate)
    }

    requirements {
        linux()
        jdk()
    }
})
