package compose.publish.subtasks

import compose.Vcs
import compose.common.gradleConfigurationCacheWorkaround
import compose.common.jdk
import compose.common.linux
import compose.common.runAfter
import compose.pinnedMaterial3Version
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildFeatures.XmlReport
import jetbrains.buildServer.configs.kotlin.buildFeatures.xmlReport
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle

object Task1GradlePluginPublish : BuildType({
    name = "1. Gradle Plugin. Publish"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
        param("version.COMPOSE_MATERIAL3", pinnedMaterial3Version ?: "${Task0GenerateVersion.depParamRefs["version.COMPOSE_MATERIAL3"]}")

        jdk()
        gradleConfigurationCacheWorkaround()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:gradle-plugins")

        cleanCheckout = true
    }

    steps {
        gradle {
            name = "Publish"
            tasks = "publish"
            workingDir = "gradle-plugins"
            jdkHome = "%env.JDK_21_0%"
            gradleParams = "-Pcompose.version=%version.COMPOSE% " +
                    "-Pcompose.material3.version=%version.COMPOSE_MATERIAL3% " +
                    "-Pdeploy.version=%version.COMPOSE% " +
                    "-Pcompose.with.web=true --rerun-tasks"
            param("org.jfrog.artifactory.selectedDeployableServer.defaultModuleVersionConfiguration", "GLOBAL")
        }
    }

    features {
        xmlReport {
            reportType = XmlReport.XmlReportType.JUNIT
            rules = "**/build/test-results/**.xml"
        }
    }

    dependencies {
        runAfter(Task0GenerateVersion)
    }

    requirements {
        linux()
        jdk()
    }
})
