package compose.composeHtmlEap.subtasks

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("PublishComposeHtmlEapSubtasks")
    name = "Subtasks"

    buildType(Task0GenerateComposeHtmlEapVersion)
    buildType(Task1PublishComposeHtmlEap)
})
