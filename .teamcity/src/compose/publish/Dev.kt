package compose.publish

import compose.Vcs
import compose.publish.common.publishVcsLabelling
import compose.publish.common.publishVcsLabellingNeededParams
import compose.publish.subtasks.Task0GenerateVersion
import compose.publish.subtasks.Task4Artifacts
import compose.publishingLibraries
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildFeatures.notifications
import jetbrains.buildServer.configs.kotlin.triggers.retryBuild
import jetbrains.buildServer.configs.kotlin.triggers.schedule

object Dev : BuildType({
    name = "Dev"
    description = """
        Nightly and "by request" builds for users and QA. Example 1.4.0+dev476
        <default> branch. Example 1.4.0+dev476
        release/x.x.x-xxxxXX branches. Example 1.4.0-alpha01+dev476
        Maven Dev, Git tag.
    """.trimIndent()

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param(Task0GenerateVersion.reverseDepParamRefs["version.type"].name, "DEV")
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
        """.trimIndent()

        showDependenciesChanges = true
    }

    triggers {
        schedule {
            schedulingPolicy = daily {
                hour = 2
            }
            branchFilter =  buildString {
                appendLine("+:<default>")
            }
            triggerBuild = always()
        }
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
        snapshot(Task4Artifacts) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }
})
