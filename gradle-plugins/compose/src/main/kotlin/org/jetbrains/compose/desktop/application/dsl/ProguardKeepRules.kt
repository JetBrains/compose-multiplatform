/*
 * Copyright 2020-2026 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.dsl

import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.jetbrains.compose.internal.utils.property
import java.nio.file.FileSystems
import java.util.regex.PatternSyntaxException
import javax.inject.Inject

/**
 * Configures the ProGuard rules bundled in library dependencies,
 * like `optimization.keepRules` of Android Gradle Plugin.
 *
 * Like in AGP, [ignoreFrom] and [ignoreFromAllExternalDependencies] only apply to external (remote) libraries.
 * Use [ignoreFromProject] for projects of the build, and [ignoreFromJars] for local jars.
 */
abstract class ProguardKeepRules @Inject constructor(
    objects: ObjectFactory,
) {
    internal val ignoredLibraries: SetProperty<String> = objects.setProperty(String::class.java)

    /**
     * Ignores the rules bundled in the listed external library dependencies.
     *
     * A library is specified with `"group:module"`, or `"group:module:version"` to ignore only a specific version.
     * Kotlin Multiplatform libraries are specified with their JVM module, e.g.
     * `"org.jetbrains.kotlinx:kotlinx-serialization-core-jvm"`.
     * The libraries whose rules are applied are logged with `--info`.
     */
    fun ignoreFrom(vararg ids: String) {
        for (id in ids) {
            val parts = id.split(":")
            require(parts.size in 2..3 && parts.none { it.isBlank() }) {
                "Invalid library '$id'. Expected 'group:module' or 'group:module:version', " +
                        "for example 'com.example:library'."
            }
        }
        ignoredLibraries.addAll(*ids)
    }

    internal val ignoredProjects: SetProperty<String> = objects.setProperty(String::class.java)

    /**
     * Ignores the rules bundled in the listed project dependencies, specified with their paths, e.g. `":library"`.
     */
    fun ignoreFromProject(vararg paths: String) {
        for (path in paths) {
            require(path.startsWith(":") && path.split(":").drop(1).none { it.isBlank() } || path == ":") {
                "Invalid project path '$path'. Expected a path like ':library'."
            }
        }
        ignoredProjects.addAll(*paths)
    }

    internal val ignoredJars: SetProperty<String> = objects.setProperty(String::class.java)

    /**
     * Ignores the rules bundled in the library jars with the given file names.
     *
     * A pattern is a glob matched against the jar file name, e.g. `"library-*.jar"`.
     * It applies to all the library jars, including local ones that can't be ignored with [ignoreFrom].
     */
    fun ignoreFromJars(vararg fileNamePatterns: String) {
        for (pattern in fileNamePatterns) {
            require(pattern.isNotBlank() && '/' !in pattern && '\\' !in pattern) {
                "Invalid jar file name pattern '$pattern'. Expected a file name glob, for example 'library-*.jar'."
            }
            try {
                FileSystems.getDefault().getPathMatcher("glob:$pattern")
            } catch (e: PatternSyntaxException) {
                throw IllegalArgumentException("Invalid jar file name pattern '$pattern': ${e.description}", e)
            }
        }
        ignoredJars.addAll(*fileNamePatterns)
    }

    /**
     * Ignores the rules bundled in all the external library dependencies.
     *
     * Doesn't affect project dependencies and local jars.
     */
    val ignoreFromAllExternalDependencies: Property<Boolean> = objects.property<Boolean>().value(false)

    /**
     * Ignores the rules bundled in all the external library dependencies.
     */
    fun ignoreFromAllExternalDependencies(ignore: Boolean) {
        ignoreFromAllExternalDependencies.set(ignore)
    }
}
