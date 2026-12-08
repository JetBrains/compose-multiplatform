package compose.publish.subtasks

import compose.Vcs
import compose.common.gradleConfigurationCacheWorkaround
import compose.common.jdk
import compose.common.linux
import compose.common.runAfter
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildFeatures.XmlReport
import jetbrains.buildServer.configs.kotlin.buildFeatures.approval
import jetbrains.buildServer.configs.kotlin.buildFeatures.xmlReport
import jetbrains.buildServer.configs.kotlin.buildSteps.gradle
import kotlin.time.Duration.Companion.days

val Task6PublicPublicationGroup = listOf(
    Task6PublicPublication,
    Task6PublicPublicationGate,
    Task6GradlePluginPublishToPluginPortal,
)

object Task6PublicPublication : BuildType({
    name = "6. Public Publication"
    description = "Publish things to public repositories that are visible to the public"

    type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    dependencies {
        runAfter(
            Task6GradlePluginPublishToPluginPortal,
            // We need to explicitly run previous steps in parallel because
            // Task6PublicPublicationGate waits for approval and doesn't run these tasks in some cases until approved
            // (I didn't identify such cases, but it doesn't run it in a very simple case without this dependency)
            Task5PublicDraftPublication
        )
    }
})

private object Task6PublicPublicationGate : BuildType({
    name = "6. Public Publication (Gate)"

    // TODO uncomment when https://youtrack.jetbrains.com/issue/TW-99503/A-build-waits-for-approval-even-when-the-dependent-build-failed fixed
    // commenting this allow to fail the approval build if a dependency failed or a dependent build failed
    //type = Type.COMPOSITE
    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")
    }

    features {
        approval {
            approvalRules = "group:${DslContext.getParameter("compose.publication.approval.group")}:1"
            timeout = 7.days.inWholeMinutes.toInt()
            manualRunsApproved = false
        }
    }

    dependencies {
        runAfter(
            Task5PublicDraftPublication,
        )
    }
})

private object Task6GradlePluginPublishToPluginPortal : BuildType({
    name = "6. Gradle Plugin. Publish to Plugin Portal (Optional)"

    buildNumberPattern = "%version.COMPOSE%"

    params {
        param("version.COMPOSE", "${Task0GenerateVersion.depParamRefs["version.COMPOSE"]}")

        param("env.COMPOSE_GRADLE_PLUGIN_VERSION", "%version.COMPOSE%")
        param("env.COMPOSE_GRADLE_PLUGIN_COMPOSE_VERSION", "%version.COMPOSE%")

        jdk()
        gradleConfigurationCacheWorkaround()
    }

    vcs {
        root(Vcs.ComposeMultiplatform, "+:gradle-plugins")
    }

    steps {
        gradle {
            name = "Publish"
            tasks = "publishPlugins"
            workingDir = "gradle-plugins"
            jdkHome = "%env.JDK_21_0%"
            gradleParams = "--rerun-tasks " +
                    "-Pcompose.version=%version.COMPOSE% " +
                    "-Pdeploy.version=%version.COMPOSE% " +
                    "-Pcompose.with.web=true " +
                    "-Pgradle.publish.key=%env.GRADLE_PLUGIN_PORTAL_KEY% " +
                    "-Pgradle.publish.secret=%env.GRADLE_PLUGIN_PORTAL_SECRET%"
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
        runAfter(Task6PublicPublicationGate)
    }

    requirements {
        linux()
        jdk()
    }
})
