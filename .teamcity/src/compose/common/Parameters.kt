package compose.common

import jetbrains.buildServer.configs.kotlin.Parametrized

fun Parametrized.jdk() =
    param("env.JAVA_HOME", "%env.JDK_21_0%")

fun Parametrized.gradleConfigurationCacheWorkaround() =
    param("teamcity.internal.gradle.runner.launch.mode", "auto")
