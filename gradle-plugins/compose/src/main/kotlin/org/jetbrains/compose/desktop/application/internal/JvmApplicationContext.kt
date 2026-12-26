/*
 * Copyright 2020-2022 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.internal

import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider
import org.jetbrains.compose.desktop.application.dsl.JvmApplicationBuildType
import org.jetbrains.compose.desktop.application.dsl.JvmApplicationBuildTypes
import org.jetbrains.compose.desktop.application.dsl.JvmPlatformSettings
import org.jetbrains.compose.internal.KOTLIN_JVM_PLUGIN_ID
import org.jetbrains.compose.internal.KOTLIN_MPP_PLUGIN_ID
import org.jetbrains.compose.internal.javaSourceSets
import org.jetbrains.compose.internal.mppExt
import org.jetbrains.compose.internal.utils.OS
import org.jetbrains.compose.internal.utils.currentOS
import org.jetbrains.compose.internal.utils.joinDashLowercaseNonEmpty
import org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget

internal data class JvmApplicationContext(
    val project: Project,
    private val appInternal: JvmApplicationInternal,
    val buildType: JvmApplicationBuildType,
    private val taskGroup: String = composeDesktopTaskGroup
) {
    val app: JvmApplicationData
        get() = appInternal.data

    val appDirName: String
        get() = joinDashLowercaseNonEmpty(appInternal.name, buildType.classifier)

    val appTmpDir: Provider<Directory>
        get() = project.layout.buildDirectory.dir(
            "compose/tmp/$appDirName"
        )

    val buildTypes: JvmApplicationBuildTypes
        get() = appInternal.buildTypes

    /**
     * The settings specific to the current OS, which is always also the target OS.
     */
    private val currentPlatformSettings: JvmPlatformSettings
        get() = when (currentOS) {
            OS.Linux -> app.nativeDistributions.linux
            OS.Windows -> app.nativeDistributions.windows
            OS.MacOS -> app.nativeDistributions.macOS
        }

    /**
     * The arguments to pass to the application, for the current OS and build type.
     */
    val args: List<String>
        get() = buildList {
            addAll(app.args)
            addAll(currentPlatformSettings.args)
            addAll(buildType.args)
        }

    /**
     * The user-specified arguments to pass to the JVM, for the current OS and build type.
     */
    val jvmArgs: List<String>
        get() = buildList {
            addAll(app.jvmArgs)
            addAll(currentPlatformSettings.jvmArgs)
            addAll(buildType.jvmArgs)
        }

    /**
     * The JDK modules to include in the runtime image, for the current OS.
     */
    val modules: List<String>
        get() = buildList {
            addAll(app.nativeDistributions.modules)
            addAll(currentPlatformSettings.modules)
        }

    /**
     * The application's description, for the current OS.
     */
    val description: String?
        get() = currentPlatformSettings.description ?: app.nativeDistributions.description

    fun <T : Task> T.useAppRuntimeFiles(fn: T.(JvmApplicationRuntimeFiles) -> Unit) {
        val runtimeFiles = app.jvmApplicationRuntimeFilesProvider?.jvmApplicationRuntimeFiles(project)
            ?: JvmApplicationRuntimeFiles(
                allRuntimeJars = app.fromFiles,
                mainJar = app.mainJar,
                taskDependencies = app.dependenciesTaskNames.toTypedArray()
            )
        runtimeFiles.configureUsageBy(this, fn)
    }

    val tasks = JvmTasks(project, buildType, taskGroup)

    val packageNameProvider: Provider<String>
        get() = project.provider { appInternal.nativeDistributions.packageName ?: project.name }

    inline fun <reified T> provider(noinline fn: () -> T): Provider<T> =
        project.provider(fn)

    @Suppress("UNCHECKED_CAST")
    inline fun <reified T : Any> nullableProvider(noinline fn: () -> T?): Provider<T> =
        project.provider(fn) as Provider<T>

    fun configureDefaultApp() {
        if (project.plugins.hasPlugin(KOTLIN_MPP_PLUGIN_ID)) {
            var isJvmTargetConfigured = false
            project.mppExt.targets.all { target ->
                if (target is KotlinJvmTarget) {
                    if (!isJvmTargetConfigured) {
                        appInternal.from(target)
                        isJvmTargetConfigured = true
                    } else {
                        project.logger.error("w: Default configuration for Compose Desktop Application is disabled: " +
                                "multiple Kotlin JVM targets definitions are detected. " +
                                "Specify, which target to use by using `compose.desktop.application.from(kotlinMppTarget)`")
                        appInternal.disableDefaultConfiguration()
                    }
                }
            }
        } else if (project.plugins.hasPlugin(KOTLIN_JVM_PLUGIN_ID)) {
            val mainSourceSet = project.javaSourceSets.getByName("main")
            appInternal.from(mainSourceSet)
        }
    }
}