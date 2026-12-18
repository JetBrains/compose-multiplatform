/*
 * Copyright 2020-2022 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.tasks

import org.gradle.api.file.*
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.*
import org.gradle.api.tasks.Optional
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.compose.desktop.application.internal.*
import org.jetbrains.compose.desktop.application.internal.files.mangledName
import org.jetbrains.compose.desktop.application.internal.files.normalizedPath
import org.jetbrains.compose.desktop.tasks.AbstractComposeDesktopTask
import org.jetbrains.compose.internal.utils.*
import java.io.File
import java.io.Writer
import kotlin.collections.LinkedHashMap

@DisableCachingByDefault(because = "ProGuard processing is not reliably cacheable due to platform-specific optimizations")
abstract class AbstractProguardTask : AbstractComposeDesktopTask() {
    @get:InputFiles
    @get:Classpath
    val inputFiles: ConfigurableFileCollection = objects.fileCollection()

    @get:InputFile
    @get:Classpath
    val mainJar: RegularFileProperty = objects.fileProperty()

    @get:Internal
    internal val mainJarInDestinationDir: Provider<RegularFile> = mainJar.flatMap {
        destinationDir.file(it.asFile.name)
    }

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    val configurationFiles: ConfigurableFileCollection = objects.fileCollection()

    @get:Optional
    @get:Input
    val dontobfuscate: Property<Boolean> = objects.property()

    @get:Optional
    @get:Input
    val dontoptimize: Property<Boolean> = objects.property()

    @get:Optional
    @get:Input
    val joinOutputJars: Property<Boolean> = objects.property()

    // todo: DSL for excluding default rules
    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    val defaultComposeRulesFile: RegularFileProperty = objects.fileProperty()

    /**
     * Whether to apply the ProGuard rules bundled in library jars (files in `META-INF/proguard/`).
     */
    @get:Optional
    @get:Input
    val applyLibraryRules: Property<Boolean> = objects.property()

    /**
     * External libraries whose bundled rules are not applied: `group:module` or `group:module:version`.
     */
    @get:Input
    val ignoreLibraryRulesFrom: SetProperty<String> = objects.setProperty(String::class.java)

    /**
     * Project dependencies whose bundled rules are not applied, by path.
     */
    @get:Input
    val ignoreLibraryRulesFromProjects: SetProperty<String> = objects.setProperty(String::class.java)

    /**
     * Glob patterns of the names of the library jars whose bundled rules are not applied.
     */
    @get:Input
    val ignoreLibraryRulesFromJars: SetProperty<String> = objects.setProperty(String::class.java)

    /**
     * The library jars matched by [ignoreLibraryRulesFromJars].
     * They need to be tracked separately from [inputFiles], because [Classpath] inputs ignore the names of jars,
     * so renaming a jar wouldn't be detected, even if it changes whether the jar is matched.
     */
    @get:InputFiles
    @get:Classpath
    internal val jarsMatchedByIgnoreLibraryRules: FileCollection
        get() {
            val matchers = if (applyLibraryRules.getOrElse(false)) {
                ignoreLibraryRulesFromJars.get().map(::jarFileNameMatcher)
            } else {
                emptyList()
            }
            return inputFiles.filter { file ->
                matchers.any { matches -> matches(file.name) } && file != mainJar.ioFile
            }
        }

    /**
     * Whether the rules bundled in all the external libraries are not applied.
     */
    @get:Optional
    @get:Input
    val ignoreLibraryRulesFromAllExternalDependencies: Property<Boolean> = objects.property()

    /**
     * Maps the absolute paths of the input jars resolved from dependencies
     * to their library ids (`group:module:version`, or project paths).
     */
    @get:Input
    val libraryIds: MapProperty<String, String> = objects.mapProperty(String::class.java, String::class.java)

    @get:Input
    val proguardVersion: Property<String> = objects.property()

    @get:InputFiles
    @get:Classpath
    val proguardFiles: ConfigurableFileCollection = objects.fileCollection()

    @get:Input
    val javaHome: Property<String> = objects.property<String>().value(System.getProperty("java.home"))

    @get:Input
    val mainClass: Property<String> = objects.property()

    @get:Internal
    val maxHeapSize: Property<String> = objects.property()

    @get:OutputDirectory
    val destinationDir: DirectoryProperty = objects.directoryProperty()

    @get:LocalState
    protected val workingDir: Provider<Directory> = project.layout.buildDirectory.dir("compose/tmp/$name")

    private val rootConfigurationFile = workingDir.map { it.file("root-config.pro") }

    private val jarsConfigurationFile = workingDir.map { it.file("jars-config.pro") }

    private val libraryRulesDir = workingDir.map { it.dir("library-rules") }

    @TaskAction
    fun execute() {
        val javaHome = File(javaHome.get())

        fileOperations.clearDirs(destinationDir, workingDir)
        val destinationDir = destinationDir.ioFile.absoluteFile

        // todo: can be cached for a jdk
        val jmods = javaHome.resolve("jmods").walk().filter {
            it.isFile && it.path.endsWith("jmod", ignoreCase = true)
        }.toList()

        val inputToOutputJars = LinkedHashMap<File, File>()
        // avoid mangling mainJar
        inputToOutputJars[mainJar.ioFile] = mainJarInDestinationDir.ioFile
        for (inputFile in inputFiles) {
            if (inputFile.name.endsWith(".jar", ignoreCase = true)) {
                inputToOutputJars.putIfAbsent(inputFile, destinationDir.resolve(inputFile.mangledName()))
            } else {
                inputFile.copyTo(destinationDir.resolve(inputFile.name))
            }
        }

        jarsConfigurationFile.ioFile.bufferedWriter().use { writer ->
            val toSingleOutputJar = joinOutputJars.orNull == true
            for ((input, output) in inputToOutputJars.entries) {
                writer.writeLn("-injars '${input.normalizedPath()}'")
                if (!toSingleOutputJar)
                    writer.writeLn("-outjars '${output.normalizedPath()}'")
            }
            if (toSingleOutputJar)
                writer.writeLn("-outjars '${mainJarInDestinationDir.ioFile.normalizedPath()}'")

            for (jmod in jmods) {
                writer.writeLn("-libraryjars '${jmod.normalizedPath()}'(!**.jar;!module-info.class)")
            }
        }

        val libraryRulesFiles = if (applyLibraryRules.orNull == true) {
            extractLibraryRules(inputToOutputJars)
        } else {
            val hasKeepRulesSettings =
                ignoreLibraryRulesFrom.getOrElse(emptySet()).isNotEmpty() ||
                    ignoreLibraryRulesFromProjects.getOrElse(emptySet()).isNotEmpty() ||
                    ignoreLibraryRulesFromJars.getOrElse(emptySet()).isNotEmpty() ||
                    ignoreLibraryRulesFromAllExternalDependencies.getOrElse(false)
            if (hasKeepRulesSettings) {
                logger.warn(
                    "w: ProGuard keepRules settings have no effect, because applyLibraryRules is false. " +
                        "Set applyLibraryRules to true to apply the ProGuard rules bundled in libraries."
                )
            }
            emptyList()
        }

        rootConfigurationFile.ioFile.bufferedWriter().use { writer ->
            if (dontobfuscate.orNull == true) {
                writer.writeLn("-dontobfuscate")
            }

            if (dontoptimize.orNull == true) {
                writer.writeLn("-dontoptimize")
            }

            writer.writeLn("""
                -keep public class ${mainClass.get()} {
                    public static void main(java.lang.String[]);
                }
            """.trimIndent())

            val includeFiles = sequenceOf(
                jarsConfigurationFile.ioFile,
                defaultComposeRulesFile.ioFile
            ) + libraryRulesFiles.asSequence() + configurationFiles.files.asSequence()
            for (configFile in includeFiles.filterNotNull()) {
                writer.writeLn("-include '${configFile.normalizedPath()}'")
            }
        }

        val javaBinary = jvmToolFile(toolName = "java", javaHome = javaHome)
        val args = arrayListOf<String>().apply {
            val maxHeapSize = maxHeapSize.orNull
            if (maxHeapSize != null) {
                add("-Xmx$maxHeapSize")
            }
            // The arguments are passed to the process directly (not via an @argfile),
            // so the classpath must not be quoted: quotes would become part of the paths.
            add("-cp")
            add(proguardFiles.joinToString(File.pathSeparator) { it.normalizedPath() })
            add("proguard.ProGuard")
            // todo: consider separate flag
            cliArg("-verbose", verbose)
            cliArg("-include", rootConfigurationFile)
        }

        runExternalTool(
            tool = javaBinary,
            args = args,
            environment = emptyMap(),
            logToConsole = ExternalToolRunner.LogToConsole.Always
        ).assertNormalExitValue()
    }

    /**
     * Extracts the rules bundled in the library jars (all the input jars, except the main one),
     * the same way Android Gradle Plugin does for jar dependencies,
     * and returns the rules files to apply.
     */
    private fun extractLibraryRules(inputToOutputJars: Map<File, File>): List<File> {
        val mainJar = mainJar.ioFile
        val libraryRulesDir = libraryRulesDir.ioFile
        val libraryIds = libraryIds.getOrElse(emptyMap())
        val exclusions = LibraryRulesExclusions(
            ignoreFrom = ignoreLibraryRulesFrom.getOrElse(emptySet()),
            ignoreFromAllExternalDependencies = ignoreLibraryRulesFromAllExternalDependencies.getOrElse(false),
            ignoreFromProjects = ignoreLibraryRulesFromProjects.getOrElse(emptySet()),
            ignoreFromJars = ignoreLibraryRulesFromJars.getOrElse(emptySet()),
        )
        val result = inputToOutputJars.entries
            .filter { (input, _) -> input != mainJar }
            .flatMap { (input, output) ->
                val libraryId = libraryIds[input.absolutePath]
                val libraryDescription = if (libraryId != null) "'$libraryId' (${input.name})" else "'${input.name}'"
                val exclusion = exclusions.findExclusion(libraryId, input.name)

                // The output name is unique for each jar, and identifies the jar in ProGuard errors.
                // Rules of excluded libraries are extracted too, to make it easy to copy and fix them.
                val rulesDir = libraryRulesDir.resolve(output.nameWithoutExtension)
                val rules = extractLibraryProguardRules(input, rulesDir)
                when {
                    rules.isEmpty() -> emptyList()
                    exclusion != null -> {
                        logger.info(
                            "Not applying ProGuard rules bundled in $libraryDescription, ignored by $exclusion: " +
                                rules.joinToString { it.name } + ", extracted to '${rulesDir.normalizedPath()}'"
                        )
                        emptyList()
                    }
                    else -> {
                        logger.info("Applying ProGuard rules bundled in $libraryDescription: ${rules.joinToString { it.name }}")
                        rules.map { it.file }
                    }
                }
            }
        for (warning in exclusions.unusedExclusionsWarnings(libraryIds.values)) {
            logger.warn("w: $warning")
        }
        return result
    }

    private fun Writer.writeLn(s: String) {
        write(s)
        write("\n")
    }
}