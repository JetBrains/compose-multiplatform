/*
 * Copyright 2020-2022 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.internal

import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.file.FileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.SourceSet
import org.gradle.jvm.tasks.Jar
import org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget

internal class JvmApplicationRuntimeFiles(
    val allRuntimeJars: FileCollection,
    val mainJar: Provider<RegularFile>,
    private val taskDependencies: Array<Any>,
    /**
     * Maps the absolute paths of the runtime jars resolved from dependencies
     * to the library ids (`group:module:version`, or the project path for project dependencies).
     * `null` when unknown, e.g. for jars set by `fromFiles`.
     */
    val libraryIds: Provider<Map<String, String>>? = null,
) {
    operator fun component1() = allRuntimeJars
    operator fun component2() = mainJar

    fun <T : Task> configureUsageBy(task: T, fn: T.(JvmApplicationRuntimeFiles) -> Unit) {
        task.dependsOn(taskDependencies)
        task.fn(this)
    }
}

internal sealed class JvmApplicationRuntimeFilesProvider {
    abstract fun jvmApplicationRuntimeFiles(project: Project): JvmApplicationRuntimeFiles

    abstract class GradleJvmApplicationRuntimeFilesProvider : JvmApplicationRuntimeFilesProvider() {
        protected abstract val jarTaskName: String
        protected abstract val runtimeFiles: FileCollection
        protected abstract val runtimeConfigurationName: String?

        override fun jvmApplicationRuntimeFiles(project: Project): JvmApplicationRuntimeFiles {
            val jarTask = project.tasks.named(jarTaskName, Jar::class.java)
            val mainJar = jarTask.flatMap { it.archiveFile }
            val runtimeJarFiles = project.objects.fileCollection().apply {
                from(mainJar)
                from(runtimeFiles.filter { it.path.endsWith(".jar") })
            }
            val libraryIds = runtimeConfigurationName?.let { configurationName ->
                project.configurations.getByName(configurationName)
                    .incoming.artifacts.resolvedArtifacts
                    .map { artifacts -> artifacts.libraryIds() }
            }
            return JvmApplicationRuntimeFiles(runtimeJarFiles, mainJar, arrayOf(jarTask), libraryIds)
        }
    }

    class FromGradleSourceSet(private val sourceSet: SourceSet) : GradleJvmApplicationRuntimeFilesProvider() {
        override val jarTaskName: String
            get() = sourceSet.jarTaskName

        override val runtimeFiles: FileCollection
            get() = sourceSet.runtimeClasspath

        override val runtimeConfigurationName: String
            get() = sourceSet.runtimeClasspathConfigurationName
    }

    class FromKotlinMppTarget(private val target: KotlinJvmTarget) : GradleJvmApplicationRuntimeFilesProvider() {
        override val jarTaskName: String
            get() = target.artifactsTaskName

        override val runtimeFiles: FileCollection
            get() = target.compilations.getByName("main").runtimeDependencyFiles

        override val runtimeConfigurationName: String
            get() = target.compilations.getByName("main").runtimeDependencyConfigurationName
    }

    class Custom(
        private val runtimeJarFiles: FileCollection,
        private val mainJar: Provider<RegularFile>,
        private val taskDependencies: Array<Any>
    ) : JvmApplicationRuntimeFilesProvider() {
        override fun jvmApplicationRuntimeFiles(project: Project): JvmApplicationRuntimeFiles =
            JvmApplicationRuntimeFiles(runtimeJarFiles, mainJar, taskDependencies)
    }
}

private fun Set<ResolvedArtifactResult>.libraryIds(): Map<String, String> =
    mapNotNull { artifact ->
        val libraryId = when (val id = artifact.id.componentIdentifier) {
            is ModuleComponentIdentifier -> "${id.group}:${id.module}:${id.version}"
            is ProjectComponentIdentifier -> id.projectPath
            else -> null
        }
        libraryId?.let { artifact.file.absolutePath to it }
    }.toMap()
