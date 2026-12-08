package compose.kotlinxBrowserCommonSubset.subtasks

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("PublishKotlinxBrowserCommonSubsetSubtasks")
    name = "Subtasks"

    buildType(Task0GenerateKotlinxBrowserCommonSubsetVersion)
    buildType(Task1PublishKotlinxBrowserCommonSubset)
})
