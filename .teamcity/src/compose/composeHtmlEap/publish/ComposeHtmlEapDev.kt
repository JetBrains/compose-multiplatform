package compose.composeHtmlEap.publish

import compose.Vcs
import compose.composeHtmlEap.subtasks.Task0GenerateComposeHtmlEapVersion
import compose.composeHtmlEap.subtasks.Task1PublishComposeHtmlEap
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildFeatures.notifications

object ComposeHtmlEapDev : BuildType({
    val libName = compose.composeHtmlEap.libName

    name = "Dev"
    description = """
        On-demand Compose HTML EAP publication from the default branch. Example 0.0.1+dev101.
        Maven Dev only.
    """.trimIndent()

    type = Type.COMPOSITE
    buildNumberPattern = "%version.$libName%"

    params {
        param(Task0GenerateComposeHtmlEapVersion.reverseDepParamRefs["version.type"].name, "DEV")
        param(
            "version.$libName",
            "${Task0GenerateComposeHtmlEapVersion.depParamRefs["version.$libName"]}",
        )
    }

    vcs {
        root(Vcs.ComposeMultiplatform)
        root(DslContext.settingsRoot)

        branchFilter = "+:<default>"
        showDependenciesChanges = true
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
    }

    dependencies {
        snapshot(Task0GenerateComposeHtmlEapVersion) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
        snapshot(Task1PublishComposeHtmlEap) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }
})
