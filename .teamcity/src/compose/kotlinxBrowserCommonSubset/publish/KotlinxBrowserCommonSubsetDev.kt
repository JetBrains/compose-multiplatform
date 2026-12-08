package compose.kotlinxBrowserCommonSubset.publish

import compose.Vcs
import compose.kotlinxBrowserCommonSubset.subtasks.Task0GenerateKotlinxBrowserCommonSubsetVersion
import compose.kotlinxBrowserCommonSubset.subtasks.Task1PublishKotlinxBrowserCommonSubset
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildFeatures.notifications

object KotlinxBrowserCommonSubsetDev : BuildType({
    val libName = compose.kotlinxBrowserCommonSubset.libName

    name = "Dev"
    description = """
        On-demand development publication from the default branch. Example 0.0.1+dev101.
        Maven Dev only.
    """.trimIndent()

    type = Type.COMPOSITE
    buildNumberPattern = "%version.$libName%"

    params {
        param(Task0GenerateKotlinxBrowserCommonSubsetVersion.reverseDepParamRefs["version.type"].name, "DEV")
        param(
            "version.$libName",
            "${Task0GenerateKotlinxBrowserCommonSubsetVersion.depParamRefs["version.$libName"]}",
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
        snapshot(Task0GenerateKotlinxBrowserCommonSubsetVersion) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
        snapshot(Task1PublishKotlinxBrowserCommonSubset) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }
})
