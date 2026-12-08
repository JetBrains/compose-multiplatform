package compose.storytale.subtasks

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("PublishStorytaleSubtasks")
    name = "Subtasks"

    buildType(Task0GenerateStorytaleVersion)
    buildType(Task1PublishAllStorytale)
})