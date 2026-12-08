package compose.service

import compose.Library
import compose.Vcs
import compose.publish.common.steps.uploadFromMavenSpaceToMavenCentral
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.buildFeatures.perfmon

object UploadToMavenCentralManually : BuildType({
    name = "Upload to Maven Central (manually)"
    description = "Use this to manually upload from the dev Maven repo to Maven Central (https://oss.sonatype.org/#stagingRepositories)"

    buildNumberPattern = "%maven.version%"

    vcs {
        root(Vcs.ComposeMultiplatform, "+:ci/build-helpers")
    }

    params {
        select(
            "maven.coordinates",
            "",
            label = "Maven coordinates",
            options = (Library.entries.map { it.mavenCoordinates } + "org.jetbrains.compose.storytale:*").distinct(),
            display = ParameterDisplay.PROMPT
        )
        text("maven.version", "", label = "Maven version", allowEmpty = false, display = ParameterDisplay.PROMPT)

        param("env.JAVA_HOME", "%env.JDK_21_0%")
        param("env.GRADLE_OPTS", "-Xmx10536m -Dorg.gradle.daemon=false")
    }

    steps {
        uploadFromMavenSpaceToMavenCentral(
            fullCoordinates = listOf("%maven.coordinates%:%maven.version%"),
            name = "Manual upload %maven.coordinates%:%maven.version%"
        )
    }

    features {
        perfmon {
        }
    }

    requirements {
        equals("teamcity.agent.jvm.os.name", "Linux")
        noLessThan("teamcity.agent.hardware.memorySizeMb", "15000")
        exists("env.JDK_21_0")
    }
})
