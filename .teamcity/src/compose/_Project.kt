package compose

import compose.docker.composeDockerRegistry
import jetbrains.buildServer.configs.kotlin.DslContext
import jetbrains.buildServer.configs.kotlin.ParameterDisplay
import jetbrains.buildServer.configs.kotlin.Project
import jetbrains.buildServer.configs.kotlin.projectFeatures.slackConnection
import util.enablePseudoExecution

/**
 * Projects assigned for "main" branches
 */
private val mainProjectId = DslContext.getParameter("compose.project.main.id")

/**
 * Projects assigned for "release/..." branches
 */
private val latestReleaseBranchProjectId = DslContext.getParameter("compose.project.release.id")

private val activeProjectIds = listOf(mainProjectId)
private val activePublishingProjectIds = listOf(mainProjectId, latestReleaseBranchProjectId)

/**
 * Replaces real build steps by pseudo build steps just to write commands to the console.
 *
 * Needed to test new builds quickly
 */
const val PseudoExecutionEnabled = false

val reposDefaultBranch = DslContext.getParameter("reposDefaultBranch", "").takeIf { it.isNotBlank() }

object Project : Project({
    description = "Compose Multiplatform" +
            if (reposDefaultBranch != null) {
                " (branch $reposDefaultBranch)"
            } else {
                ""
            }

    vcsRoot(Vcs.ComposeMultiplatformCore)
    vcsRoot(Vcs.ComposeMultiplatform)
    vcsRoot(Vcs.Storytale)

    params {
        password("env.MAVEN_CENTRAL_USER", "credentialsJSON:8115218b-9079-444c-b5a6-919e53824f50", display = ParameterDisplay.HIDDEN)
        password("env.GRADLE_PLUGIN_PORTAL_KEY", "credentialsJSON:60153f17-4e9b-41e5-a28c-d2b60f8284a0", display = ParameterDisplay.HIDDEN)
        password("env.MAVEN_CENTRAL_SIGN_PASSWORD", "credentialsJSON:9fc9ae91-df92-4a7e-9d49-cbc787a84e85", display = ParameterDisplay.HIDDEN)
        password("env.MAVEN_CENTRAL_PASSWORD", "credentialsJSON:308f7186-6dbf-4dda-9845-d68b8a8acbf4", display = ParameterDisplay.HIDDEN)
        password("env.GRADLE_PLUGIN_PORTAL_SECRET", "credentialsJSON:909dbc32-e3e9-4eab-b2d6-ca58ece03ae6", display = ParameterDisplay.HIDDEN)
        password("env.GH_COMPOSE_RELEASE_TOKEN", "credentialsJSON:51f48ab2-3baf-48fb-b074-2bdee84c85db", display = ParameterDisplay.HIDDEN)
        text("env.COMPOSE_REPO_URL", "https://packages.jetbrains.team/maven/p/cmp/dev", display = ParameterDisplay.HIDDEN, readOnly = true)
        password("env.COMPOSE_REPO_USERNAME", "credentialsJSON:d5c98c79-886f-46d4-b582-3b518bd8797e", display = ParameterDisplay.HIDDEN)
        password("env.COMPOSE_REPO_KEY", "credentialsJSON:390b8901-f5a0-44da-b478-70fbfb3645d7", display = ParameterDisplay.HIDDEN)
        text("env.COMPOSE_DEV_REPO_PROJECT_ID", DslContext.getParameter("compose.maven.repo.project.id"), display = ParameterDisplay.HIDDEN, allowEmpty = true)
        text("env.COMPOSE_DEV_REPO_REPO_ID", DslContext.getParameter("compose.maven.repo.id"), display = ParameterDisplay.HIDDEN, allowEmpty = true)
        password("env.IDE_PLUGIN_PUBLISH_TOKEN", "credentialsJSON:6f4b7df8-31cb-4610-b5b9-e8f38e006e74", display = ParameterDisplay.HIDDEN)
        password("env.MAVEN_CENTRAL_SIGN_KEY", "credentialsJSON:8c92a59b-8577-4a35-ae99-8ad74390f351", display = ParameterDisplay.HIDDEN)
        password("youtrack.token", "credentialsJSON:f1cb78cc-a974-43c7-bf64-75cfad32d607", display = ParameterDisplay.HIDDEN, description = "YouTrack API token")
        password("teamcity.token", "credentialsJSON:b0518d57-026f-44b6-863f-206563eaf4c1", display = ParameterDisplay.HIDDEN, description = "TeamCity API token")
    }

    features {
        slackConnection {
            id = "PROJECT_EXT_254"
            displayName = "Slack"
            // Allow one custom Slack service-message notification per build (used in benchmarkNotificationScript).
            serviceMessageMaxNotificationsPerBuild = "1"
            botToken = "credentialsJSON:03ee1c02-f81d-4a51-b38f-e67a435a525b"
            clientId = DslContext.getParameter("compose.slack.client.id")
            clientSecret = "credentialsJSON:618d3185-6979-4f44-8d49-fa353ce11449"
        }
        composeDockerRegistry()
    }

    subProject(compose.publish.Project)
    subProject(compose.pullRequests.Project)
    subProject(compose.benchmarks.Project)
    subProject(compose.service.Project)
    if (id!!.value == latestReleaseBranchProjectId) {
        // Keep service builds visible in the release project, but prevent them
        // from being run there.
        setProjectPaused(compose.service.Project, true)
    }
    subProject(compose.docker.Project)
    subProject(compose.storytale.Project)
    subProject(compose.kotlinxBrowserCommonSubset.Project)
    subProject(compose.composeHtmlEap.Project)
    subProject(compose.qa.Project)

    if (id!!.value !in activeProjectIds) {
        setProjectPaused(this, true)
    }
    if (id!!.value in activePublishingProjectIds) {
        setProjectPaused(compose.publish.Project, false)
    }

    if (PseudoExecutionEnabled) {
        enablePseudoExecution()
    }
})

private fun setProjectPaused(project: Project, paused: Boolean) {
    project.buildTypes.forEach { buildType ->
        buildType.paused = paused
    }
    project.subProjects.forEach { subProject ->
        setProjectPaused(subProject, paused)
    }
}
