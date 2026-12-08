package compose.docker

import jetbrains.buildServer.configs.kotlin.Project
import jetbrains.buildServer.configs.kotlin.projectFeatures.dockerRegistry

object Project : Project({
    id("Docker")
    name = "Docker"

    buildType(DockerImageLinuxTests)
})
