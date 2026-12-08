package compose.service

import compose.Vcs
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.buildFeatures.notifications
import jetbrains.buildServer.configs.kotlin.buildFeatures.vcsLabeling
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle
import jetbrains.buildServer.configs.kotlin.triggers.vcs

object PublishBuildHelpers : BuildType({
    name = "Publish Build Helpers"
    description = """
        Helper tasks for Gradle to publish artifacts to Maven repositories.
        
        Can be used in multiple projects (for example, in Skiko).
    """.trimIndent()

    buildNumberPattern = "%deploy.version%"

    params {
        text("deploy.version", "0.1.%build.counter%", label = "Version", allowEmpty = false, display = ParameterDisplay.PROMPT)
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:ci/build-helpers")
    }

    steps {
        gradle {
            name = "Publish"
            tasks = "publish"
            workingDir = "ci/build-helpers"
            gradleParams = "-Pdeploy.version=%deploy.version% --rerun-tasks"
        }
    }

    triggers {
        vcs {
            branchFilter = "+:<default>"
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
            buildFinishedSuccessfully = false
        }
        vcsLabeling {
            vcsRootId = Vcs.ComposeMultiplatform.id.toString()
            labelingPattern = "buildHelpers_v%deploy.version%"
            successfulOnly = true
            branchFilter = "+:*"
        }
    }

    requirements {
        equals("teamcity.agent.jvm.os.name", "Linux")
    }
})
