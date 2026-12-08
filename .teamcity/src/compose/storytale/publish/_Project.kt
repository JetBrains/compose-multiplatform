package compose.storytale.publish

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("PublishStorytaleId")
    name = "Publish Storytale"

    buildType(StorytaleDev)
    buildType(StorytaleRelease)
})
