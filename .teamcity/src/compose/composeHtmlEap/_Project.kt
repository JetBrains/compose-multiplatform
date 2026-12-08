package compose.composeHtmlEap

import jetbrains.buildServer.configs.kotlin.Project

object Project : Project({
    id("ComposeHtmlEapId")
    name = "Compose HTML EAP"

    subProject(compose.composeHtmlEap.publish.Project)
    subProject(compose.composeHtmlEap.subtasks.Project)
})

const val defaultVersion = "0.0.2"
const val libName = "COMPOSE_HTML_EAP"
