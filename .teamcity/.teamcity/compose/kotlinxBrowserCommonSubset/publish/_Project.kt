package compose.kotlinxBrowserCommonSubset.publish

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("PublishKotlinxBrowserCommonSubsetId")
    name = "Publish"

    buildType(KotlinxBrowserCommonSubsetDev)
})
