package compose.publish.subtasks

import compose.Vcs
import compose.common.jdk
import compose.common.linux
import compose.common.runAfter
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildFeatures.XmlReport
import jetbrains.buildServer.configs.kotlin.buildFeatures.xmlReport
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle

object Task3ComponentsTest : BuildType({
    name = "3. Components. Test"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:components")
    }

    steps {
        gradle {
            name = "Desktop Test"
            tasks = "desktopTest"
            workingDir = "components"
            jdkHome = "%env.JDK_21_0%"
            gradleParams = "--rerun-tasks " +
                    "-Pcompose.version=%version.COMPOSE% " +
                    "-Pdeploy.version=%version.COMPOSE%"
        }
    }

    features {
        xmlReport {
            reportType = XmlReport.XmlReportType.JUNIT
            rules = "**/build/test-results/**.xml"
        }
    }

    dependencies {
        runAfter(Task2ComponentsPublish)
    }

    requirements {
        linux()
        jdk()
    }
})
