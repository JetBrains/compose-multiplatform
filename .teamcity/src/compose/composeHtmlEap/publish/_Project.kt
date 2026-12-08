package compose.composeHtmlEap.publish

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("PublishComposeHtmlEapId")
    name = "Publish"

    buildType(ComposeHtmlEapDev)
})
