package compose.service

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("Service")
    name = "Service"

    buildType(CommitDumpApi)
    buildType(PushAndroidxTags)
    buildType(UploadToMavenCentralManually)
    buildType(PublishBuildHelpers)
})
