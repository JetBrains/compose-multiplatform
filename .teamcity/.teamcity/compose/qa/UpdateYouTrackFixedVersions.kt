package compose.qa

import compose.publish.Dev
import compose.publish.Release
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildStep.ExecutionMode.RUN_ON_SUCCESS
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildSteps.kotlinScript
import jetbrains.buildServer.configs.kotlin.triggers.finishBuildTrigger
import java.io.File

object UpdateYouTrackFixedVersions : BuildType({
    name = "Update YouTrack Fix Versions"
    description = """
        Automatically updates the "Fixed versions" field in YouTrack for CMP tickets mentioned in build changes.
        
        Automatic mode (triggered after successful builds):
        - Dev build (<default> branch only)
        - Release build (all branches)
        - Processes ONLY the build that triggered this job
        
        Manual testing mode (run manually):
        - Processes last 1 successful build from test.build.type.id (default: Dev)
        - Set dry.run=true to preview changes without updating YouTrack
        
        Limitation: Only processes issue IDs from commit messages (and PR descriptions included at merge time).
        Issue IDs added to PR descriptions AFTER merge are not tracked, as commits are immutable.
        PRs must include issue IDs before merging.
    """.trimIndent()

    params {
        param("youtrack.url", "https://youtrack.jetbrains.com")
        param("youtrack.project", "CMP")
        param("youtrack.field.id", DslContext.getParameter("compose.youtrack.field.id"))
        param("youtrack.bundle.id", DslContext.getParameter("compose.youtrack.bundle.id"))
        // Pattern identifies lines starting with "Fix", then extracts all CMP-X from that SAME line
        param("issue.pattern", "^Fix.*(?i)CMP-[0-9]+")
        
        // Test parameter: Build type to fetch last 5 builds from (only for manual runs)
        param("test.build.type.id", "${Dev.id}")
        
        // Dry run mode: if true, only logs actions without updating YouTrack
        param("dry.run", "false")
    }

    triggers {
        // Note: We monitor only builds from the MAIN project/TC branch
        // Builds from separate BranchRelease projects are not monitored
        
        // Trigger from Dev (only <default> branch, only successful builds)
        finishBuildTrigger {
            buildType = "${Dev.id}"
            successfulOnly = true
            branchFilter = "+:<default>"
        }
        
        // Trigger from Release (all branches, only successful builds)
        finishBuildTrigger {
            buildType = "${Release.id}"
            successfulOnly = true
        }
    }

    steps {
        kotlinScript {
            name = "Update Fixed Versions in YouTrack"
            executionMode = RUN_ON_SUCCESS
            content = File("compose/qa/scripts/update-youtrack-versions.main.kts").readText()
        }
    }

    requirements {
        exists("teamcity.agent.jvm.os.name")
    }
    
    failureConditions {
        executionTimeoutMin = 10
    }
})

