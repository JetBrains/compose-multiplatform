/*
 * Copyright 2020-2026 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.internal

import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * The location of ProGuard rules bundled in a library jar.
 *
 * This is the same "legacy" location Android Gradle Plugin reads rules from in jar dependencies.
 * Rules under `META-INF/com.android.tools/` are deliberately not read:
 * - `r8*` directories are targeted at R8 and may contain options ProGuard doesn't support;
 * - `proguard` directories are only read by very old AGP versions,
 *   and in practice duplicate the content of `META-INF/proguard/`.
 */
private const val LIBRARY_PROGUARD_RULES_DIR = "META-INF/proguard/"

/**
 * A rules file bundled in a library jar.
 *
 * @param name The name of the file in the jar.
 * @param file The extracted file.
 */
internal class LibraryProguardRulesFile(val name: String, val file: File)

/**
 * Extracts the ProGuard rules bundled in [jar] (files directly under `META-INF/proguard/`)
 * into [destinationDir], and returns them, in the order of their names.
 *
 * The names of the extracted files are generated, rather than taken from the jar,
 * so that no entry name can make them written outside [destinationDir],
 * or have a special meaning for the file system.
 */
internal fun extractLibraryProguardRules(jar: File, destinationDir: File): List<LibraryProguardRulesFile> {
    val result = ArrayList<LibraryProguardRulesFile>()
    ZipFile(jar).use { zip ->
        val ruleEntries = zip.entries().asSequence()
            .filter { !it.isDirectory && isLibraryProguardRulesEntry(it.name) }
            .sortedBy { it.name }
            .toList()
        if (ruleEntries.isNotEmpty()) {
            destinationDir.mkdirs()
        }
        for ((index, entry) in ruleEntries.withIndex()) {
            val name = entry.name.removePrefix(LIBRARY_PROGUARD_RULES_DIR)
            val destinationFile = destinationDir.resolve(extractedRulesFileName(index, name))
            zip.getInputStream(entry).use { input ->
                destinationFile.outputStream().use { output -> input.copyTo(output) }
            }
            result.add(LibraryProguardRulesFile(name, destinationFile))
        }
    }
    return result
}

/**
 * Whether the zip entry is a file directly in `META-INF/proguard/`, like in Android Gradle Plugin.
 * Zip entry names always use `/` as the separator.
 */
private fun isLibraryProguardRulesEntry(entryName: String): Boolean {
    if (!entryName.startsWith(LIBRARY_PROGUARD_RULES_DIR)) return false
    val name = entryName.removePrefix(LIBRARY_PROGUARD_RULES_DIR)
    return name.isNotEmpty() && '/' !in name
}

private const val MAX_RULES_FILE_NAME_LENGTH = 100

/**
 * A unique file name, made only of characters that are safe on all file systems.
 * The original name is kept as far as possible, to make the extracted files recognizable in ProGuard errors.
 * Trailing dots are removed, because Windows drops them, and the file would have another name than expected.
 */
private fun extractedRulesFileName(index: Int, name: String): String =
    "$index-" + name.take(MAX_RULES_FILE_NAME_LENGTH).replace(Regex("[^A-Za-z0-9._-]"), "_").trimEnd('.')

/**
 * Decides which libraries' bundled ProGuard rules must not be applied.
 *
 * [ignoreFrom] and [ignoreFromAllExternalDependencies] work like `optimization.keepRules` of Android Gradle Plugin:
 * they only apply to external (remote) libraries.
 * Rules from projects of the build and from local jars are ignored only with [ignoreFromProjects] and [ignoreFromJars].
 *
 * @param ignoreFrom External libraries identified by `group:module` or `group:module:version`.
 * @param ignoreFromProjects Project dependencies identified by their path, e.g. `:lib`.
 * @param ignoreFromJars Glob patterns of library jar file names, e.g. `library-*.jar`.
 */
internal class LibraryRulesExclusions(
    private val ignoreFrom: Set<String>,
    private val ignoreFromAllExternalDependencies: Boolean,
    private val ignoreFromProjects: Set<String> = emptySet(),
    ignoreFromJars: Set<String> = emptySet(),
) {
    private val jarFileNameMatchers = ignoreFromJars.associateWith(::jarFileNameMatcher)
    private val usedIgnoreFrom = HashSet<String>()
    private val usedIgnoreFromProjects = HashSet<String>()
    private val usedIgnoreFromJars = HashSet<String>()

    /**
     * Returns the reason not to apply the rules of the library, or `null` if they should be applied.
     *
     * @param libraryId `group:module:version` of an external library, the project path of a project dependency,
     * or `null` for a local jar.
     * @param jarFileName The name of the library jar.
     */
    fun findExclusion(libraryId: String?, jarFileName: String): String? {
        if (libraryId != null && isExternalLibraryId(libraryId)) {
            val notation = ignoreFrom.firstOrNull { externalLibraryMatchesNotation(libraryId, it) }
            if (notation != null) {
                usedIgnoreFrom.add(notation)
                return "ignoreFrom(\"$notation\")"
            }
        }
        if (libraryId != null && !isExternalLibraryId(libraryId) && libraryId in ignoreFromProjects) {
            usedIgnoreFromProjects.add(libraryId)
            return "ignoreFromProject(\"$libraryId\")"
        }
        val pattern = jarFileNameMatchers.entries.firstOrNull { (_, matcher) -> matcher(jarFileName) }?.key
        if (pattern != null) {
            usedIgnoreFromJars.add(pattern)
            return "ignoreFromJars(\"$pattern\")"
        }
        if (ignoreFromAllExternalDependencies && libraryId != null && isExternalLibraryId(libraryId)) {
            return "ignoreFromAllExternalDependencies"
        }
        return null
    }

    /**
     * Returns warnings about the exclusions that didn't match any of the libraries passed to [findExclusion].
     *
     * @param libraryIds The ids of all the libraries, to suggest a similar one.
     */
    fun unusedExclusionsWarnings(libraryIds: Collection<String>): List<String> {
        val unusedIgnoreFrom = ignoreFrom.filter { it !in usedIgnoreFrom }.map { notation ->
            // Kotlin Multiplatform libraries are resolved to their platform-specific module, e.g. `library-jvm`
            val (group, module) = notation.split(":")
            val version = notation.split(":").getOrNull(2)
            val suggestions = libraryIds
                .filter(::isExternalLibraryId)
                .map { it.split(":") }
                .filter { (idGroup, idModule) -> idGroup == group && idModule.startsWith("$module-") }
                .map { (idGroup, idModule) -> listOfNotNull(idGroup, idModule, version).joinToString(":") }
                .distinct()
                .sorted()
            buildString {
                append("Keep rules from '$notation' are specified to be ignored, ")
                append("but no such library is found in the application dependencies. ")
                append("Note that only rules from external library dependencies can be ignored with ignoreFrom; ")
                append("use ignoreFromProject for projects of the build, and ignoreFromJars for local jars.")
                if (suggestions.isNotEmpty()) {
                    append(" Did you mean ${suggestions.joinToString(" or ") { "'$it'" }}?")
                }
            }
        }
        val unusedIgnoreFromProjects = ignoreFromProjects.filter { it !in usedIgnoreFromProjects }.map { path ->
            "Keep rules from project '$path' are specified to be ignored, " +
                "but no such project is found in the application dependencies."
        }
        val unusedIgnoreFromJars = jarFileNameMatchers.keys.filter { it !in usedIgnoreFromJars }.map { pattern ->
            "Keep rules from jars '$pattern' are specified to be ignored, " +
                "but no such jar is found in the application dependencies."
        }
        return buildList {
            addAll(unusedIgnoreFrom)
            addAll(unusedIgnoreFromProjects)
            addAll(unusedIgnoreFromJars)
        }
    }
}

/**
 * Returns a function that checks whether a jar file name matches the glob [pattern].
 */
internal fun jarFileNameMatcher(pattern: String): (String) -> Boolean {
    val matcher = FileSystems.getDefault().getPathMatcher("glob:$pattern")
    return { jarFileName -> matcher.matches(Path.of(jarFileName)) }
}

/**
 * Whether [libraryId] (as passed to [LibraryRulesExclusions.findExclusion]) is of an external library,
 * rather than of a project.
 */
private fun isExternalLibraryId(libraryId: String): Boolean = !libraryId.startsWith(":")

/**
 * Whether the external library `group:module:version` matches `group:module:version` or `group:module`.
 */
internal fun externalLibraryMatchesNotation(libraryId: String, notation: String): Boolean =
    libraryId == notation || libraryId.substringBeforeLast(":") == notation
