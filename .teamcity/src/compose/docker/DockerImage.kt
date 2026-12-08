package compose.docker

import compose.Vcs
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.Requirements
import jetbrains.buildServer.configs.kotlin.buildSteps.DockerCommandStep
import jetbrains.buildServer.configs.kotlin.buildSteps.dockerCommand
import jetbrains.buildServer.configs.kotlin.triggers.vcs

abstract class DockerImage(
    buildTypeName: String,
    dockerfile: String,
    repository: String,
    imagePlatform: DockerCommandStep.ImagePlatform,
    extraCommandArgs: String = "",
    requirements: Requirements.() -> Unit
): BuildType({
    name = buildTypeName
    type = Type.DEPLOYMENT
    maxRunningBuilds = 1

    params {
        text(
            name = "compose-docker.tag",
            label = "A tag for publishing the image",
            description = "Note: be careful `latest` tag will overwrite the image that is used for builds from main branch",
            value = "latest",
            display = ParameterDisplay.PROMPT,
            allowEmpty = false
        )
    }

    vcs {
        root(Vcs.ComposeMultiplatform)
    }

    steps {
        dockerCommand {
            name = "Build image"
            commandType = build {
                source = file {
                    path = dockerfile
                }
                platform = imagePlatform
                namesAndTags = "$ComposeDockerRegistryUrl/$repository:%compose-docker.tag%"
                commandArgs = "--pull $extraCommandArgs"
            }
        }
        dockerCommand {
            name = "Publish image"
            commandType = push {
                namesAndTags = "$ComposeDockerRegistryUrl/$repository:%compose-docker.tag%"
            }
        }
    }

    triggers {
        vcs {
            enabled = false
        }
    }

    features {
        composeDockerConnection()
    }

    requirements(requirements)
})
