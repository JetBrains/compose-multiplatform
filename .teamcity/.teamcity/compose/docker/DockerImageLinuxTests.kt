package compose.docker

import jetbrains.buildServer.configs.kotlin.buildSteps.DockerCommandStep

object DockerImageLinuxTests : DockerImage(
    "Docker Linux Tests",
    dockerfile = "ci/docker/linux-tests/Dockerfile",
    repository = "compose-linux-tests",
    imagePlatform = DockerCommandStep.ImagePlatform.Linux,
    requirements  = {
        equals("teamcity.agent.jvm.os.name", "Linux")
        equals("teamcity.agent.jvm.os.arch", "amd64")
    })
