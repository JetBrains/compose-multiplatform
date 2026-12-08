package util

import jetbrains.buildServer.configs.kotlin.BuildFeature
import jetbrains.buildServer.configs.kotlin.BuildStep
import jetbrains.buildServer.configs.kotlin.Project
import jetbrains.buildServer.configs.kotlin.buildFeatures.Approval
import jetbrains.buildServer.configs.kotlin.buildFeatures.DockerSupportFeature
import jetbrains.buildServer.configs.kotlin.buildFeatures.XmlReport
import jetbrains.buildServer.configs.kotlin.buildFeatures.approval
import jetbrains.buildServer.configs.kotlin.buildSteps.GradleBuildStep
import jetbrains.buildServer.configs.kotlin.buildSteps.KotlinScriptCustomBuildStep
import jetbrains.buildServer.configs.kotlin.buildSteps.KotlinScriptFileBuildStep
import jetbrains.buildServer.configs.kotlin.buildSteps.ScriptBuildStep
import jetbrains.buildServer.configs.kotlin.copy

/**
 * Line which started with these values,
 * to which will be added "echo " in the start to simulate execution.
 *
 * Can be modified in the steps
 */
val LineStartsToEchoInPseudoExecution = mutableSetOf(
    "./"
)

/**
 * Commands which should be replaced by "echo" to simulate execution.
 *
 * Can be modified in the steps
 */
val CommandsToEchoInPseudoExecution = mutableSetOf(
    "find",
    "curl",
)

/**
 * Replaces real build steps by pseudo build steps just to write commands to the console.
 *
 * Needed to test new builds quickly
 */
fun Project.enablePseudoExecution() {
    buildTypes.forEach { buildType ->
        val newSteps = buildType.steps.items.mapNotNull { it.toPseudoStep() }
        buildType.steps.items.clear()
        buildType.steps.items.addAll(newSteps)

        val newFeatures = buildType.features.items.mapNotNull { it.toPseudoFeature() }
        buildType.features.items.clear()
        buildType.features.items.addAll(newFeatures)
    }
    subProjects.forEach { subProject ->
        subProject.enablePseudoExecution()
    }
}

private fun BuildFeature.toPseudoFeature(): BuildFeature?= when (this) {
    is DockerSupportFeature -> this
    is XmlReport -> this
    is Approval -> this
    else -> null
}

fun BuildStep.toPseudoStep(): BuildStep? = when (this) {
    is GradleBuildStep -> toPseudoStep()
    is ScriptBuildStep -> toPseudoStep()
    is KotlinScriptFileBuildStep -> this // make conversion to a pseudo step when needed
    is KotlinScriptCustomBuildStep -> this // make conversion to a pseudo step when needed
    else -> null
}

fun GradleBuildStep.toPseudoStep() = ScriptBuildStep().also {
    it.name = name
    it.scriptContent = """
        #!/bin/bash
        echo "[dir=$workingDir] ./gradlew $tasks $gradleParams"
    """.trimIndent()
    it.formatStderrAsError = true
}

fun ScriptBuildStep.toPseudoStep() = copy().also { step ->
    fun String.replaceLineStarts() =
        LineStartsToEchoInPseudoExecution.fold(this) { acc, lineStart ->
            if (acc.trimStart().startsWith(lineStart)) {
                "echo \"${acc.replace("\"", "").replace("\$(", "S(")}\""
            } else {
                acc
            }
        }
    fun String.replaceCommands() =
        CommandsToEchoInPseudoExecution.fold(this) { acc, command ->
            acc.replace(command, "echo")
        }

    step.scriptContent = scriptContent!!
        .replace(Regex("\\\\\\s*\n"), " ") // join continuations of the lines into the first line
        .lineSequence()
        .map { it.replaceLineStarts().replaceCommands() }
        .joinToString("\n")
}
