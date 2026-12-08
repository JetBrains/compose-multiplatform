package compose.publish.common

import compose.Library
import compose.publishingLibraries
import jetbrains.buildServer.configs.kotlin.BuildFeatures
import jetbrains.buildServer.configs.kotlin.ParametrizedWithType
import jetbrains.buildServer.configs.kotlin.VcsRoot
import jetbrains.buildServer.configs.kotlin.buildFeatures.vcsLabeling

/**
 * TeamCity runs vcs labeling using the main branch of teamcity config.
 *
 * This means, if we removed some libraries, for example, in release/1.9, it won't find some params, and will crash.
 *
 * We need to specify these params, and set to N/A
 */
fun ParametrizedWithType.publishVcsLabellingNeededParams() {
    Library.entries.forEach {
        val paramName = "version.${it.name}"
        if (!params.any { it.name == paramName }) {
            param(paramName, "<not published>")
        }
    }
}

fun BuildFeatures.publishVcsLabelling(root: VcsRoot) = vcsLabeling {
    vcsRootId = root.id.toString()
    labelingPattern = "v%version.COMPOSE%"
    messageFormat = buildString {
        appendLine("Details")
        appendLine("")
        publishingLibraries.forEach {
            appendLine(it.visualFormat.replace("@version", "%version.${it.name}%"))
        }
    }

    successfulOnly = true
    branchFilter = "+:*"
}
