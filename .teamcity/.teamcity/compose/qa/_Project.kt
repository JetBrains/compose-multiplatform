package compose.qa

import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("QA")
    name = "QA"
    description = """
        Quality Assurance automation and tools.
        
        Automated YouTrack integration:
        - Monitors Dev and Release builds and automatically updates "Fix versions" field in YouTrack for CMP-XXX issues
        - Manual run: processes last 10 Dev builds
        - No notifications from QA builds
    """.trimIndent()

    buildType(UpdateYouTrackFixedVersions)
})

