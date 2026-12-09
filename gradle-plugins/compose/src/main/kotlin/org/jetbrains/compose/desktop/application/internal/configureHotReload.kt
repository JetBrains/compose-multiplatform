package org.jetbrains.compose.desktop.application.internal

import org.gradle.api.Project
import org.jetbrains.compose.internal.AGP_APPLICATION_PLUGIN_ID
import org.jetbrains.compose.internal.AGP_LIBRARY_PLUGIN_ID
import org.jetbrains.compose.internal.KOTLIN_JVM_PLUGIN_ID
import org.jetbrains.compose.internal.KOTLIN_MPP_PLUGIN_ID
import org.jetbrains.compose.internal.mppExt
import org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget

private fun Project.applyHotReload() {
    // We add an explicit runtime dependency to the Compose Hot Reload Gradle plugin of a
    // specific preferred version (https://docs.gradle.org/current/userguide/dependency_versions.html),
    // so we are able to apply the plugin by id here at least of that preferred version
    // (because the plugin is present on the class-path),
    // until a user explicitly specifies their own version.
    project.pluginManager.apply("org.jetbrains.compose.hot-reload")
}

fun Project.configureHotReload() {
    if (!ComposeProperties.disableHotReload(providers).get()) {
        plugins.withId(KOTLIN_MPP_PLUGIN_ID) {
            mppExt.targets.withType(KotlinJvmTarget::class.java) {
                applyHotReload()
            }
        }
        plugins.withId(KOTLIN_JVM_PLUGIN_ID) {
            applyHotReload()
        }
        plugins.withId(AGP_APPLICATION_PLUGIN_ID) {
            applyHotReload()
        }
        plugins.withId(AGP_LIBRARY_PLUGIN_ID) {
            applyHotReload()
        }
    }
}