package compose.service

import compose.Vcs
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildStep.ExecutionMode.RUN_ON_SUCCESS
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildFeatures.notifications
import jetbrains.buildServer.configs.kotlin.buildFeatures.sshAgent
import jetbrains.buildServer.configs.kotlin.buildSteps.script
import jetbrains.buildServer.configs.kotlin.triggers.schedule

object PushAndroidxTags : BuildType({
    name = "Push androidx release tags"

    val vcs = Vcs.ComposeMultiplatformCore
    val sshUrl = vcs.url!!.replace("https://github.com/", "git@github.com:") + ".git"

    vcs {
        root(vcs)
        excludeDefaultBranchChanges = true
    }

    steps {
        script {
            name = "Run script"
            executionMode = RUN_ON_SUCCESS
            scriptContent = """
                #!/bin/bash
                
                set -euo pipefail
                
                export GIT_SSH_COMMAND="ssh -o UserKnownHostsFile=/dev/null -o StrictHostKeyChecking=no"
                git remote set-url origin $sshUrl
                git config --global user.email "${DslContext.getParameter("compose.git.email")}"
                git config --global user.name "Teamcity Bot"
                
                %teamcity.tool.kotlin.compiler.bundled%/bin/kotlin scripts/pushAndroidxTags.main.kts
            """.trimIndent()
            formatStderrAsError = true
        }
    }

    features {
        sshAgent {
            teamcitySshKey = DslContext.getParameter("compose.git.ssh.key.name")
        }
        notifications {
            notifierSettings = slackNotifier {
                connection = "PROJECT_EXT_254"
                sendTo = DslContext.getParameter("compose.slack.channel")
                messageFormat = simpleMessageFormat()
            }
            buildFailedToStart = true
            buildFailed = true
            firstFailureAfterSuccess = false
            newBuildProblemOccurred = false
            buildFinishedSuccessfully = false
            firstSuccessAfterFailure = true
        }
    }

    triggers {
        schedule {
            schedulingPolicy = daily {
                hour = 4
            }
            branchFilter = "+:<default>"
            triggerBuild = always()
            withPendingChangesOnly = false
        }
    }

    requirements {
        equals("teamcity.agent.jvm.os.name", "Linux")
        exists("env.JDK_21_0")
    }
})
