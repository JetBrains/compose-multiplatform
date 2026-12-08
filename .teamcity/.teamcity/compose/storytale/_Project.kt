package compose.storytale

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("StorytaleId")
    name = "Storytale"

    subProject(compose.storytale.publish.Project)
    subProject(compose.storytale.subtasks.Project)
})

val defaultVersion = "0.1.0-alpha02"
val libName = "STORYTALE"
