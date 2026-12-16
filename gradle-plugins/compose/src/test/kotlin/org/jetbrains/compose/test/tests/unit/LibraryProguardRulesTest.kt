/*
 * Copyright 2020-2026 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.test.tests.unit

import org.jetbrains.compose.desktop.application.internal.LibraryRulesExclusions
import org.jetbrains.compose.desktop.application.internal.extractLibraryProguardRules
import org.jetbrains.compose.desktop.application.internal.externalLibraryMatchesNotation
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryProguardRulesTest {
    @TempDir
    lateinit var tempDir: File

    @Test
    fun extractsOnlyRulesDirectlyInMetaInfProguard() {
        val jar = createJar(
            "META-INF/" to null,
            "META-INF/proguard/" to null,
            "META-INF/proguard/b.pro" to "-keep class B",
            "META-INF/proguard/a.txt" to "-keep class A",
            "META-INF/proguard/nested/" to null,
            "META-INF/proguard/nested/c.pro" to "-keep class C",
            "META-INF/proguard/../escape.pro" to "-keep class Escape",
            "META-INF/com.android.tools/r8/r8.pro" to "-r8OnlyOption",
            "META-INF/com.android.tools/r8-from-8.0.0/r8.pro" to "-r8OnlyOption",
            "META-INF/com.android.tools/proguard/d.pro" to "-keep class D",
            "proguard/e.pro" to "-keep class E",
            "Foo.class" to "",
        )
        val destinationDir = tempDir.resolve("out")

        val rules = extractLibraryProguardRules(jar, destinationDir)

        assertEquals(listOf("a.txt", "b.pro"), rules.map { it.name })
        assertEquals(listOf(destinationDir.resolve("0-a.txt"), destinationDir.resolve("1-b.pro")), rules.map { it.file })
        assertEquals("-keep class A", rules[0].file.readText())
        assertEquals("-keep class B", rules[1].file.readText())
        assertEquals(
            setOf("0-a.txt", "1-b.pro"),
            tempDir.walk().filter { it.isFile && it != jar }.mapTo(HashSet()) { it.relativeTo(destinationDir).path }
        )
    }

    @Test
    fun extractedFileNamesAreSafe() {
        val longName = "x".repeat(300) + ".pro"
        val names = listOf(".", "..", "C:evil.pro", "CON", "back\\slash.pro", longName, "\u00FCn\u00EFcode.pro")
        val jar = createJar(*names.map { "META-INF/proguard/$it" to "-keep class $it" }.toTypedArray())
        val destinationDir = tempDir.resolve("out")

        val rules = extractLibraryProguardRules(jar, destinationDir)

        // In the order of the entry names
        assertEquals(names, rules.map { it.name })
        assertEquals(
            listOf("0-", "1-", "2-C_evil.pro", "3-CON", "4-back_slash.pro", "5-" + "x".repeat(100), "6-_n_code.pro"),
            rules.map { it.file.name }
        )
        for (rule in rules) {
            assertEquals(destinationDir, rule.file.parentFile)
            assertEquals("-keep class ${rule.name}", rule.file.readText())
        }
        assertEquals(
            rules.mapTo(HashSet()) { it.file },
            tempDir.walk().filter { it.isFile && it != jar }.toSet()
        )
    }

    @Test
    fun jarWithoutRules() {
        val jar = createJar("Foo.class" to "", "META-INF/MANIFEST.MF" to "Manifest-Version: 1.0")
        assertEquals(emptyList(), extractLibraryProguardRules(jar, tempDir.resolve("out")))
    }

    @Test
    fun libraryNotations() {
        assertTrue(externalLibraryMatchesNotation("com.example:library:1.0", "com.example:library"))
        assertTrue(externalLibraryMatchesNotation("com.example:library:1.0", "com.example:library:1.0"))
        assertFalse(externalLibraryMatchesNotation("com.example:library:1.0", "com.example:library:2.0"))
        assertFalse(externalLibraryMatchesNotation("com.example:library:1.0", "com.example:other"))
        assertFalse(externalLibraryMatchesNotation("com.example:library-jvm:1.0", "com.example:library"))
        assertFalse(externalLibraryMatchesNotation("com.example:library:1.0", "com.example"))
    }

    @Test
    fun ignoreFrom() {
        val exclusions = LibraryRulesExclusions(
            ignoreFrom = setOf("com.example:library", "com.example:versioned:1.0", "com.example:kmp", "com.example:lib", "com.example:unused"),
            ignoreFromAllExternalDependencies = false,
        )

        assertEquals("ignoreFrom(\"com.example:library\")", exclusions.findExclusion("com.example:library:1.0", "x.jar"))
        assertEquals("ignoreFrom(\"com.example:versioned:1.0\")", exclusions.findExclusion("com.example:versioned:1.0", "x.jar"))
        assertNull(exclusions.findExclusion("com.example:versioned:2.0", "x.jar"))
        assertNull(exclusions.findExclusion("com.example:kmp-jvm:1.0", "x.jar"))
        assertNull(exclusions.findExclusion("com.example:other:1.0", "x.jar"))
        // Like in AGP, rules of projects and local jars can't be ignored
        assertNull(exclusions.findExclusion(":lib", "x.jar"))
        assertNull(exclusions.findExclusion(null, "x.jar"))

        val notMatched = "are specified to be ignored, but no such library is found in the application dependencies. " +
            "Note that only rules from external library dependencies can be ignored with ignoreFrom; " +
            "use ignoreFromProject for projects of the build, and ignoreFromJars for local jars."
        assertEquals(
            listOf(
                "Keep rules from 'com.example:kmp' $notMatched Did you mean 'com.example:kmp-jvm'?",
                "Keep rules from 'com.example:lib' $notMatched",
                "Keep rules from 'com.example:unused' $notMatched",
            ),
            exclusions.unusedExclusionsWarnings(
                listOf("com.example:library:1.0", "com.example:versioned:2.0", "com.example:kmp-jvm:1.0", ":lib", "com.example:other:1.0")
            )
        )
    }

    @Test
    fun ignoreFromAllExternalDependencies() {
        val exclusions = LibraryRulesExclusions(ignoreFrom = setOf("com.example:library"), ignoreFromAllExternalDependencies = true)
        assertEquals("ignoreFrom(\"com.example:library\")", exclusions.findExclusion("com.example:library:1.0", "x.jar"))
        assertEquals("ignoreFromAllExternalDependencies", exclusions.findExclusion("com.example:other:1.0", "x.jar"))
        assertNull(exclusions.findExclusion(":lib", "x.jar"))
        assertNull(exclusions.findExclusion(null, "x.jar"))
        assertEquals(emptyList(), exclusions.unusedExclusionsWarnings(listOf("com.example:library:1.0")))
    }

    @Test
    fun suggestionKeepsVersion() {
        val exclusions = LibraryRulesExclusions(ignoreFrom = setOf("com.example:kmp:1.0"), ignoreFromAllExternalDependencies = false)
        assertNull(exclusions.findExclusion("com.example:kmp-jvm:1.0", "x.jar"))
        assertTrue(
            exclusions.unusedExclusionsWarnings(listOf("com.example:kmp-jvm:1.0")).single()
                .endsWith("Did you mean 'com.example:kmp-jvm:1.0'?")
        )
    }

    @Test
    fun ignoreFromProjectsAndJars() {
        val exclusions = LibraryRulesExclusions(
            ignoreFrom = emptySet(),
            ignoreFromAllExternalDependencies = false,
            ignoreFromProjects = setOf(":lib", ":unused"),
            ignoreFromJars = setOf("local-*.jar", "external-?.jar", "unused-*.jar"),
        )

        assertEquals("ignoreFromProject(\":lib\")", exclusions.findExclusion(":lib", "lib.jar"))
        assertNull(exclusions.findExclusion(":lib:sub", "sub.jar"))
        // A project path doesn't match an external library
        assertNull(exclusions.findExclusion("com.example:lib:1.0", "lib-1.0.jar"))
        assertEquals("ignoreFromJars(\"local-*.jar\")", exclusions.findExclusion(null, "local-1.0.jar"))
        // Jar patterns apply to all the libraries
        assertEquals("ignoreFromJars(\"external-?.jar\")", exclusions.findExclusion("com.example:external:1", "external-1.jar"))
        assertEquals("ignoreFromJars(\"local-*.jar\")", exclusions.findExclusion(":local", "local-jvm.jar"))
        assertNull(exclusions.findExclusion(null, "other.jar"))

        assertEquals(
            listOf(
                "Keep rules from project ':unused' are specified to be ignored, " +
                    "but no such project is found in the application dependencies.",
                "Keep rules from jars 'unused-*.jar' are specified to be ignored, " +
                    "but no such jar is found in the application dependencies.",
            ),
            exclusions.unusedExclusionsWarnings(listOf(":lib", ":lib:sub", "com.example:lib:1.0", "com.example:external:1", ":local"))
        )
    }

    @Test
    fun ignoreFromAllExternalDependenciesDoesntAffectProjectsAndLocalJars() {
        val exclusions = LibraryRulesExclusions(
            ignoreFrom = emptySet(),
            ignoreFromAllExternalDependencies = true,
            ignoreFromProjects = setOf(":ignored"),
            ignoreFromJars = setOf("ignored-*.jar"),
        )
        assertEquals("ignoreFromAllExternalDependencies", exclusions.findExclusion("com.example:library:1.0", "library-1.0.jar"))
        assertNull(exclusions.findExclusion(":lib", "lib.jar"))
        assertNull(exclusions.findExclusion(null, "local.jar"))
        assertEquals("ignoreFromProject(\":ignored\")", exclusions.findExclusion(":ignored", "ignored.jar"))
        assertEquals("ignoreFromJars(\"ignored-*.jar\")", exclusions.findExclusion(null, "ignored-1.0.jar"))
    }

    private fun createJar(vararg entries: Pair<String, String?>): File {
        val jar = tempDir.resolve("lib.jar")
        ZipOutputStream(jar.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (content != null) zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return jar
    }
}
