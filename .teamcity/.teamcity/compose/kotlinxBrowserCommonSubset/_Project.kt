package compose.kotlinxBrowserCommonSubset

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("KotlinxBrowserCommonSubsetId")
    name = "Kotlinx Browser Common Subset"

    subProject(compose.kotlinxBrowserCommonSubset.publish.Project)
    subProject(compose.kotlinxBrowserCommonSubset.subtasks.Project)
})

const val defaultVersion = "0.0.1"
const val libName = "KOTLINX_BROWSER_COMMON_SUBSET"
