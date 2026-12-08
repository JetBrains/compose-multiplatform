package compose.storytale.publish

import compose.Vcs
import compose.storytale.subtasks.Task0GenerateStorytaleVersion
import compose.storytale.subtasks.Task1PublishAllStorytale
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.FailureAction
import jetbrains.buildServer.configs.kotlin.buildFeatures.notifications

object StorytaleDev : BuildType({
    val libName = compose.storytale.libName

    name = "Storytale-Dev"
    description = """
        Nightly and "by request" builds for external users and QA. Example 0.0.1+dev101.
        main and release/* branches.
        Maven Dev, Git tag.
    """.trimIndent()

    type = Type.COMPOSITE
    buildNumberPattern = "%version.$libName%"

    params {
        param(Task0GenerateStorytaleVersion.reverseDepParamRefs["version.type"].name, "DEV")
        param("version.$libName", "${Task0GenerateStorytaleVersion.depParamRefs["version.$libName"]}")
    }

    vcs {
        root(Vcs.Storytale)
        root(DslContext.settingsRoot)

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
        snapshot(Task0GenerateStorytaleVersion) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
        snapshot(Task1PublishAllStorytale) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }
})