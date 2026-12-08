package compose.pullRequests

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("PullRequestsId")
    name = "PullRequests"

    buildType(IntegrationComposableTests)
})
