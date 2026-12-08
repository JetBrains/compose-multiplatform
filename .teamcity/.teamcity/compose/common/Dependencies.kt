package compose.common

import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.Dependencies
import jetbrains.buildServer.configs.kotlin.FailureAction

fun Dependencies.runAfter(vararg buildTypes: BuildType) {
    for (buildType in buildTypes) {
        snapshot(buildType) {
            onDependencyFailure = FailureAction.FAIL_TO_START
        }
    }
}
