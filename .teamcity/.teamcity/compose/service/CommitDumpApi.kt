package compose.service

import compose.Vcs.ComposeMultiplatformCore
import compose.common.jdk
import compose.common.macOS
import compose.common.steps.downloadAndroidSdk
import compose.common.xcode
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildStep.ExecutionMode.RUN_ON_SUCCESS
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.buildFeatures.sshAgent
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle
import jetbrains.buildServer.configs.kotlin.buildSteps.script

object CommitDumpApi : BuildType({
    name = "Commit \"Dump API\""
    description = """
        Creates commit "Dump API" for a specific branch running `./gradle jbApiDump`.
        Runs on macOs, as it supports all targets for the API.
        Needed for Linux/Windows users.
    """.trimIndent()

    params {
        text(
            "commit.user.email",
            "<from_last_commit>",
            label = "user.email for the commit",
            description="Needed a real email contributor for CLA check",
            allowEmpty = false,
            display = ParameterDisplay.PROMPT
        )

        param("env.JAVA_HOME", "%env.JDK_21_0%")
        param("env.GRADLE_OPTS", "-Xmx10536m -Dorg.gradle.daemon=false")
    }

    val vcs = ComposeMultiplatformCore
    val sshUrl = vcs.url!!.replace("https://github.com/", "git@github.com:") + ".git"

    vcs {
        root(vcs)
        branchFilter = """
            +:*
            -:<default>
        """.trimIndent()
        excludeDefaultBranchChanges = true
    }

    steps {
        downloadAndroidSdk()
        gradle {
            name = "./gradlew jbApiDump"
            executionMode = RUN_ON_SUCCESS
            tasks = "jbApiDump"
            jdkHome = "%env.JDK_21_0%"
            gradleParams = "--rerun-tasks"
        }
        script {
            name = "git commit"
            executionMode = RUN_ON_SUCCESS
            scriptContent = """
                #!/bin/bash
                set -euo pipefail

                if [[ "%commit.user.email%" == "<from_last_commit>" ]]; then
                    USER_EMAIL="$(git log -1 --pretty=format:"%ce")"
                else
                    USER_EMAIL="%commit.user.email%"
                fi

                export GIT_SSH_COMMAND="ssh -o UserKnownHostsFile=/dev/null -o StrictHostKeyChecking=no"
                git remote set-url origin $sshUrl
                git config --global user.email "${'$'}USER_EMAIL"
                git config --global user.name "TeamCity"

                git add --all
                git commit -m "Dump API"
                git push
            """.trimIndent()
            formatStderrAsError = true
        }
    }

    features {
        sshAgent {
            teamcitySshKey = DslContext.getParameter("compose.git.ssh.key.name")
        }
    }

    requirements {
        macOS()
        xcode()
        jdk()
    }
})
