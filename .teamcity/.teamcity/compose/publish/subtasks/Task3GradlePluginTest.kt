package compose.publish.subtasks

import compose.IntegrationTestVersions
import compose.Vcs
import compose.common.gradleConfigurationCacheWorkaround
import compose.common.linuxWithMoreMemory
import compose.common.runAfter
import compose.docker.ComposeDockerRegistryUrl
import compose.docker.composeDockerConnection
import compose.testMaterial3Version
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildFeatures.XmlReport
import jetbrains.buildServer.configs.kotlin.buildFeatures.xmlReport
import jetbrains.buildServer.configs.kotlin.buildSteps.GradleBuildStep.ImagePlatform.Linux
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle

//Different build types to parallel it on CI
private val testVariants = buildList {
    var index = 0
    IntegrationTestVersions.gradle.forEach { gradle ->
        IntegrationTestVersions.agp.forEach { agp ->
            add(Task3GradlePluginTestVariant(index++, gradle, agp))
        }
    }
}.toTypedArray()


val Task3GradlePluginTestGroup = listOf(
    Task3GradlePluginTest,
    Task3GradlePluginTestGate,
    *testVariants
)

object Task3GradlePluginTest : BuildType({
    name = "3. Gradle Plugin Test"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(*testVariants)
    }
})


private object Task3GradlePluginTestGate : BuildType({
    name = "3. Gradle Plugin Test (Gate)"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(
            Task2ComponentsPublish,
            Task2HTMLPublish,
        )
    }
})

private class Task3GradlePluginTestVariant(
    val partNumber: Int,
    val partGradleVersion: String,
    val partAgpVersion: String
) : BuildType({
    id("Task3GradlePluginTest_$partNumber")
    name = "3. Gradle Plugin Test (Gradle=$partGradleVersion, AGP=$partAgpVersion)"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
        param("version.COMPOSE_MATERIAL3", testMaterial3Version ?: "${Task0GenerateVersion.depParamRefs["version.COMPOSE_MATERIAL3"]}")

        gradleConfigurationCacheWorkaround()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:gradle-plugins", "+:ci/cache-redirector.init.gradle")
    }

    steps {
        gradle {
            name = "Test"
            tasks = "check"
            workingDir = "gradle-plugins"
            gradleParams = "-Pcompose.version=%version.COMPOSE%" +
                            " -Pcompose.material3.version=%version.COMPOSE_MATERIAL3%" +
                            " -Pdeploy.version=%version.COMPOSE%" +
                            " -Pcompose.tests.kotlin.version=${IntegrationTestVersions.kotlinForGradleTests}" +
                            " -Pcompose.tests.gradle.versions=$partGradleVersion" +
                            " -Pcompose.tests.agp.versions=$partAgpVersion" +
                            " --rerun-tasks"
            dockerImage = "$ComposeDockerRegistryUrl/compose-linux-tests:latest"
            dockerImagePlatform = Linux
            dockerPull = true
        }
    }

    features {
        xmlReport {
            reportType = XmlReport.XmlReportType.JUNIT
            rules = "**/build/test-results/**.xml"
        }
        composeDockerConnection()
    }

    dependencies {
        runAfter(Task3GradlePluginTestGate)
    }

    requirements {
        linuxWithMoreMemory()
    }
})
