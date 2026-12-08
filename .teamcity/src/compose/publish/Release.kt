package compose.publish

import compose.Vcs
import compose.publish.common.publishVcsLabelling
import compose.publish.common.publishVcsLabellingNeededParams
import compose.publish.subtasks.Task0GenerateVersion
import compose.publish.subtasks.Task6PublicPublication
import compose.publishingLibraries
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.buildFeatures.notifications
import jetbrains.buildServer.configs.kotlin.triggers.retryBuild

object Release : BuildType({
    id("AllPublicRelease")
    name = "Release"
    description = """
        Alpha, Beta, RC, Stable, Hotfix builds. Example 1.4.0-alpha01, 1.5.0
        <default> and release/* branches.
        Maven Dev, Git tag, Github Release, Maven Central, Gradle Plugin Portal, JetBrains Marketplace.
    """.trimIndent()

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        text("iamsure", "", label = "Are you sure?", description = "It will publish a public release for users", display = ParameterDisplay.PROMPT,
            regex = "iamsure", validationMessage = "The value should be iamsure")
        param(Task0GenerateVersion.reverseDepParamRefs["version.type"].name, "RELEASE")
        for (library in publishingLibraries) {
            val libName = library.name
            param("version.$libName", "${Task0GenerateVersion.depParamRefs["version.$libName"]}")
        }
        publishVcsLabellingNeededParams()
    }

    vcs {
        root(Vcs.ComposeMultiplatform)
        root(Vcs.ComposeMultiplatformCore)
        root(DslContext.settingsRoot)

        branchFilter = """
            +:<default>
            +:release/*
            +:v*
        """.trimIndent()

        showDependenciesChanges = true
    }

    triggers {
        retryBuild {
            attempts = 2
            moveToTheQueueTop = true
        }
    }

    features {
        notifications {
            notifierSettings = slackNotifier {
                connection = "PROJECT_EXT_254"
                sendTo = DslContext.getParameter("compose.slack.channel")
                messageFormat = simpleMessageFormat()
            }
            branchFilter = "+:*"
            buildFailedToStart = true
            buildFailed = true
            buildFinishedSuccessfully = true
        }
        publishVcsLabelling(Vcs.ComposeMultiplatform)
        publishVcsLabelling(Vcs.ComposeMultiplatformCore)
        publishVcsLabelling(DslContext.settingsRoot)
    }

    dependencies {
        snapshot(Task6PublicPublication) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }
})
