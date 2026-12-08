package compose.docker

import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildFeatures
import jetbrains.buildServer.configs.kotlin.ProjectFeatures
import jetbrains.buildServer.configs.kotlin.buildFeatures.dockerRegistryConnections
import jetbrains.buildServer.configs.kotlin.buildFeatures.dockerSupport
import jetbrains.buildServer.configs.kotlin.projectFeatures.dockerRegistry

private const val ComposeDockerConnectionId = "PROJECT_EXT_COMPOSE_DOCKER_REGISTRY"
val ComposeDockerRegistryUrl = DslContext.getParameter("compose.docker.registry.url")

fun ProjectFeatures.composeDockerRegistry() = dockerRegistry {
    id = ComposeDockerConnectionId
    name = "Compose Space Docker Registry"
    url = "https://$ComposeDockerRegistryUrl"
    userName = DslContext.getParameter("compose.docker.registry.username")
    password = "credentialsJSON:7311e969-2062-4b4e-8860-0b109c04e725"
}

fun BuildFeatures.composeDockerConnection() = dockerRegistryConnections {
    loginToRegistry = on {
        dockerRegistryId = ComposeDockerConnectionId
    }
}
