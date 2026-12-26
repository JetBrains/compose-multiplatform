/*
 * Copyright 2020-2022 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.test.tests.integration

import org.gradle.internal.jvm.inspection.JvmVendor
import org.jetbrains.compose.desktop.application.dsl.AotMode
import org.jetbrains.compose.internal.utils.MacUtils
import org.jetbrains.compose.internal.utils.OS
import org.jetbrains.compose.internal.utils.UnixUtils
import org.jetbrains.compose.internal.utils.currentArch
import org.jetbrains.compose.internal.utils.currentOS
import org.jetbrains.compose.internal.utils.currentTarget
import org.jetbrains.compose.internal.utils.uppercaseFirstChar
import org.jetbrains.compose.test.utils.GradlePluginTestBase
import org.jetbrains.compose.test.utils.JDK_11_BYTECODE_VERSION
import org.jetbrains.compose.test.utils.ProcessRunResult
import org.jetbrains.compose.test.utils.TestProject
import org.jetbrains.compose.test.utils.appendOnNewLine
import org.jetbrains.compose.test.utils.assertEqualTextFiles
import org.jetbrains.compose.test.utils.assertNotEqualTextFiles
import org.jetbrains.compose.test.utils.checkContains
import org.jetbrains.compose.test.utils.checkExists
import org.jetbrains.compose.test.utils.checkNotExists
import org.jetbrains.compose.test.utils.checks
import org.jetbrains.compose.test.utils.modify
import org.jetbrains.compose.test.utils.readClassFileVersion
import org.jetbrains.compose.test.utils.runProcess
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import java.io.File
import java.util.*
import java.util.jar.JarFile
import kotlin.test.assertTrue

class DesktopApplicationTest : GradlePluginTestBase() {
    @Test
    fun smokeTestRunTask() = with(testProject("application/jvm")) {
        file("build.gradle").appendOnNewLine(
            """
                afterEvaluate {
                    tasks.getByName("run").doFirst {
                        throw new StopExecutionException("Skip run task")
                    }
                    tasks.getByName("runRelease").doFirst {
                        throw new StopExecutionException("Skip runRelease task")
                    }
                    
                    tasks.getByName("runDistributable").doFirst {
                        throw new StopExecutionException("Skip runDistributable task")
                    }
                    tasks.getByName("runReleaseDistributable").doFirst {
                        throw new StopExecutionException("Skip runReleaseDistributable task")
                    }
                }
            """.trimIndent()
        )
        gradle("run").checks {
            check.taskSuccessful(":run")
        }
        gradle("runRelease").checks {
            check.taskSuccessful(":runRelease")
        }
        gradle("runDistributable").checks {
            check.taskSuccessful(":createDistributable")
            check.taskSuccessful(":runDistributable")
        }
        gradle("runReleaseDistributable").checks {
            check.taskSuccessful(":createReleaseDistributable")
            check.taskSuccessful(":runReleaseDistributable")
        }
    }

    @Test
    fun testRunMpp() = with(testProject("application/mpp")) {
        val logLine = "Kotlin MPP app is running!"
        gradle("run").checks {
            check.taskSuccessful(":run")
            check.logContains(logLine)
        }
        gradle("runRelease").checks {
            check.taskSuccessful(":runRelease")
            check.logContains(logLine)
        }
        gradle("runDistributable").checks {
            check.taskSuccessful(":createDistributable")
            check.taskSuccessful(":runDistributable")
            check.logContains(logLine)
        }
        gradle("runReleaseDistributable").checks {
            check.taskSuccessful(":createReleaseDistributable")
            check.taskSuccessful(":runReleaseDistributable")
            check.logContains(logLine)
        }
    }

    @Test
    fun kotlinDsl(): Unit = with(testProject("application/jvmKotlinDsl")) {
        gradle(":packageDistributionForCurrentOS", "--dry-run")
        gradle(":packageReleaseDistributionForCurrentOS", "--dry-run")
    }

    @Test
    fun proguard(): Unit = with(
        testProject(
            "application/proguard",
            testEnvironment = defaultTestEnvironment.copy(composeVerbose = false))
    ) {
        val enableObfuscation = """
                compose.desktop {
                    application {
                        buildTypes.release.proguard {
                            obfuscate.set(true)
                        }
                    }
                }
            """.trimIndent()

        val actualMainImage = file("main-image.actual.png")
        val expectedMainImageOld = file("main-image.expected-old.png")
        val expectedMainImageNew = file("main-image.expected-new.png")

        fun checkImageBeforeBuild() {
            assertFalse(actualMainImage.exists(), "'$actualMainImage' exists")
        }
        fun checkImageAfterBuild() {
            val actual = actualMainImage.readBytes()
            val expectedOld = expectedMainImageOld.readBytes()
            val expectedNew = expectedMainImageNew.readBytes()
            assert(
                actual.contentEquals(expectedOld) || actual.contentEquals(expectedNew)
            ) {
                "The actual image '$actualMainImage' does not match either " +
                        "'$expectedMainImageOld' or '$expectedMainImageNew'"
            }
        }

        fun checkNoUnexpectedProguardDiagnostics(log: String) {
            // TODO https://youtrack.jetbrains.com/issue/CMP-7778/Fix-Proguard-note-Note-duplicate-definition-of-resource-file-META-INF-MANIFEST.MF
            val expectedNotes = setOf(
                "Note: duplicate definition of resource file [META-INF/MANIFEST.MF]",
                "Note: duplicate definition of resource file [META-INF/androidx/navigationevent/navigationevent-compose/LICENSE.txt]",
                "Note: duplicate definition of resource file [META-INF/lifecycle-runtime-compose.kotlin_module]",
                "Note: duplicate definition of resource file [META-INF/navigationevent-compose.kotlin_module]",
                "Note: duplicate definition of resource file [META-INF/runtime-saveable.kotlin_module]",
                "Note: duplicate definition of resource file [META-INF/runtime.kotlin_module]",
                "Note: duplicate definition of resource file [META-INF/savedstate-compose.kotlin_module]",
            )
            val expectedNotePatterns = listOf(
                Regex("""Note: there were \d+ duplicate class definitions\."""),
            )
            val unexpectedDiagnostics = log.lineSequence()
                .filter { it.startsWith("Warning:") || it.startsWith("Note:") }
                .filterNot { diagnostic ->
                    diagnostic in expectedNotes || expectedNotePatterns.any { it.matches(diagnostic) }
                }
                .toList()

            assertEquals(emptyList<String>(), unexpectedDiagnostics, "Unexpected ProGuard diagnostics")
        }

        checkImageBeforeBuild()
        gradle(":runReleaseDistributable").checks {
            check.taskSuccessful(":proguardReleaseJars")
            checkNoUnexpectedProguardDiagnostics(check.log)
            checkImageAfterBuild()
            assertEqualTextFiles(file("main-methods.actual.txt"), file("main-methods.expected.txt"))
        }

        file("build.gradle").appendOnNewLine("\n$enableObfuscation")
        actualMainImage.delete()
        checkImageBeforeBuild()
        gradle(":runReleaseDistributable").checks {
            check.taskSuccessful(":proguardReleaseJars")
            checkNoUnexpectedProguardDiagnostics(check.log)
            checkImageAfterBuild()
            assertNotEqualTextFiles(file("main-methods.actual.txt"), file("main-methods.expected.txt"))
        }
        checkMacAppSignatureIsValid(release = true)
    }

    @Test
    fun proguardInDevBuildType(): Unit = with(testProject("application/proguard")) {
        file("build.gradle").appendOnNewLine(
            """
                compose.desktop {
                    application {
                        buildTypes.dev.proguard {
                            isEnabled().set(true)
                            configurationFiles.from("rules.pro")
                        }
                    }
                }
            """.trimIndent()
        )

        gradle(":runDistributable").checks {
            check.taskSuccessful(":proguardJars")
            check.taskSuccessful(":runDistributable")
            assertEqualTextFiles(file("main-methods.actual.txt"), file("main-methods.expected.txt"))
        }
    }

    @Test
    fun proguardMaxHeapSize(): Unit = with(testProject("application/proguard")) {
        file("build.gradle").appendOnNewLine(
            """
                compose.desktop {
                    application {
                        buildTypes.release.proguard {
                            maxHeapSize.set("1g")
                        }
                    }
                }
            """.trimIndent()
        )
        gradle(":proguardReleaseJars").checks {
            check.taskSuccessful(":proguardReleaseJars")
        }
    }

    @Test
    fun joinOutputJarsJvm() = with(testProject("application/jvm")) {
        joinOutputJars()
    }

    @Test
    fun joinOutputJarsMpp() = with(testProject("application/mpp")) {
        joinOutputJars()
    }

    private fun TestProject.joinOutputJars() {
        enableJoinOutputJars()
        gradle(":createReleaseDistributable").checks {
            check.taskSuccessful(":createReleaseDistributable")

            val distributionPathPattern = "The distribution is written to (.*)".toRegex()
            val m = distributionPathPattern.find(check.log)
            val distributionDir = m?.groupValues?.get(1)?.let(::File)
            if (distributionDir == null || !distributionDir.exists()) {
                error("Invalid distribution path: $distributionDir")
            }
            val appDir = distributionDir.resolve(testPackageAppDirSubPath)
            val jarsCount = appDir.listFiles()?.count { it.name.endsWith(".jar", ignoreCase = true) } ?: 0
            assert(jarsCount == 1)
        }
        checkMacAppSignatureIsValid(release = true)
    }

    private val testPackageAppDirSubPath: String
        get() = when (currentOS) {
            OS.Linux -> "TestPackage/lib/app"
            OS.Windows -> "TestPackage/app"
            OS.MacOS -> "TestPackage.app/Contents/app"
        }

    @Test
    fun createDistributableOutputs() = with(testProject("application/jvm")) {
        file("build.gradle").appendOnNewLine(
            """
                tasks.register("syncReleaseDistributable", Sync) {
                    from(tasks.named("createReleaseDistributable"))
                    into(layout.buildDirectory.dir("syncedReleaseDistributable"))
                }
                tasks.register("syncReleaseDistributableDir", Sync) {
                    from(
                        tasks.named(
                            "createReleaseDistributable",
                            org.jetbrains.compose.desktop.application.tasks.AbstractCreateDistributableTask
                        ).flatMap { it.destinationDir }
                    )
                    into(layout.buildDirectory.dir("syncedReleaseDistributableDir"))
                }
            """.trimIndent()
        )

        gradle(":syncReleaseDistributable", ":syncReleaseDistributableDir").checks {
            check.taskSuccessful(":createReleaseDistributable")
            check.taskSuccessful(":syncReleaseDistributable")
            check.taskSuccessful(":syncReleaseDistributableDir")

            for (syncedDir in listOf("syncedReleaseDistributable", "syncedReleaseDistributableDir")) {
                val appDir = file("build/$syncedDir/$testPackageAppDirSubPath")
                val jars = appDir.listFiles()?.filter { it.name.endsWith(".jar", ignoreCase = true) }.orEmpty()
                assertTrue(jars.isNotEmpty(), "No jars in the synced distributable at $appDir")
            }
        }
        checkMacAppSignatureIsValid(release = true)

        // Check that there are no problems in Gradle's validation of task outputs (e.g. implicit dependencies)
        gradle(":clean", ":createReleaseDistributable", ":packageReleaseDistributionForCurrentOS").checks {
            check.taskSuccessful(":createReleaseDistributable")
            check.taskSuccessful(":packageReleaseDistributionForCurrentOS")
        }
        gradle(":clean", ":packageReleaseDistributionForCurrentOS", ":syncReleaseDistributable").checks {
            check.taskSuccessful(":packageReleaseDistributionForCurrentOS")
            check.taskSuccessful(":syncReleaseDistributable")
        }
    }

    @Test
    fun gradleBuildCache() = with(testProject("application/jvm")) {
        modifyGradleProperties {
            setProperty("org.gradle.caching", "true")
        }
        file("settings.gradle").appendOnNewLine(
            """
                buildCache {
                    local {
                        directory = new File(rootDir, 'build-cache')
                    }
                }
            """.trimIndent()
        )

        val packagingTask = ":packageDistributionForCurrentOS"
        gradle(packagingTask).checks {
            check.taskSuccessful(packagingTask)
        }

        gradle("clean", packagingTask).checks {
            check.taskFromCache(":checkRuntime")
            check.taskSuccessful(packagingTask)
        }
    }

    @Test
    fun packageJvm() = with(testProject("application/jvm")) {
        testPackageJvmDistributions()
    }

    @Test
    fun packageMpp() = with(testProject("application/mpp")) {
        testPackageJvmDistributions()
    }


    private fun TestProject.testPackageJvmDistributions() {
        val result = gradle(":packageDistributionForCurrentOS")

        val mainClass = file("build/classes").walk().single { it.isFile && it.name == "MainKt.class" }
        val bytecodeVersion = readClassFileVersion(mainClass)
        assertEquals(JDK_11_BYTECODE_VERSION, bytecodeVersion, "$mainClass bytecode version")

        val ext = when (currentOS) {
            OS.Linux -> "deb"
            OS.Windows -> "msi"
            OS.MacOS -> "dmg"
        }
        val packageDir = file("build/compose/binaries/main/$ext")
        val packageDirFiles = packageDir.listFiles() ?: arrayOf()
        check(packageDirFiles.size == 1) {
            "Expected single package in $packageDir, got [${packageDirFiles.joinToString(", ") { it.name }}]"
        }
        val packageFile = packageDirFiles.single()

        if (currentOS == OS.Linux) {
            // The default naming scheme was changed in JDK 18
            // https://bugs.openjdk.org/browse/JDK-8276084
            // This test might be used with different JDKs,
            // so as a workaround we check that the
            // package name is either one of two expected values.
            // TODO: Check a corresponding value for each JDK
            val possibleNames = listOf(
                "test-package_1.0.0-1_amd64.$ext",
                "test-package_1.0.0_amd64.$ext",
            )
            check(possibleNames.any { packageFile.name.equals(it, ignoreCase = true) }) {
                "Unexpected package name '${packageFile.name}' in $packageDir\n" +
                        "Possible names: ${possibleNames.joinToString(", ") { "'$it'" }}"
            }

            // Verify the presence of a .desktop file in the .deb
            val packagedFiles = runProcess(UnixUtils.dpkgDeb, listOf("-c", packageFile.absolutePath))
                .out
                .lines()
            assertTrue("Packaged .deb did not contain `.desktop` file") {
                packagedFiles.any { it.endsWith(".desktop") }
            }
        } else {
            assertEquals("TestPackage-1.0.0.$ext", packageFile.name, "Unexpected package name")
        }
        result.checks {
            check.taskSuccessful(":package${ext.uppercaseFirstChar()}")
            check.taskSuccessful(":packageDistributionForCurrentOS")
        }
        checkMacAppSignatureIsValid(release = false)
    }

    @Test
    fun testJdk19() = with(customJdkProject(javaVersion = 19)) {
        testPackageJvmDistributions()
    }

    @Test
    fun testFontStripping() =
        // JBR25 comes with bundled fonts, so we can check stripping them on it
        with(
            customJdkProject(
                javaVendor = "JETBRAINS",
                javaVersion = 25,
                extraConfig = """
                    nativeDistributions {
                        stripJreFonts = false
                    }
                """.replaceIndent("    ") + "\n"
            )
        ) {
            val runtimeDir = file("build/compose/tmp/main/runtime")
            val fontsDir = runtimeDir.resolve("lib/fonts")

            // Make sure the fonts are present without stripping, to avoid a false positive
            gradle(":createRuntimeImage")
            assertTrue(runtimeDir.isDirectory)
            assertTrue(fontsDir.isDirectory, "Expected fonts in the runtime when stripJreFonts = false")

            file("build.gradle").modify {
                it.replace("stripJreFonts = false", "stripJreFonts = true")
            }
            gradle(":createRuntimeImage")
            assertTrue(runtimeDir.isDirectory)
            assertFalse(fontsDir.exists(), "Expected runtime fonts to be stripped")
        }

    private fun customJdkProject(
        javaVendor: String? = null,
        javaVersion: Int? = null,
        extraConfig: String? = null,
    ): TestProject =
        testProject("application/jvm").apply {
            file("build.gradle").appendOnNewLine(
                buildString {
                    append(
                        """
                        compose.desktop.application {
                            javaHome = javaToolchains.launcherFor {
                        """.trimIndent()
                    )
                    appendLine()
                    if (javaVendor != null) {
                        append(
                            """
                            vendor.set(
                                org.gradle.jvm.toolchain.internal.DefaultJvmVendorSpec.of(
                                    org.gradle.internal.jvm.inspection.JvmVendor.KnownJvmVendor.$javaVendor
                                )
                            )
                            """.replaceIndent("        ")
                        )
                        appendLine()
                    }
                    if (javaVersion != null) {
                        append(
                            """
                            languageVersion.set(JavaLanguageVersion.of($javaVersion))
                            """.replaceIndent("        ")
                        )
                        appendLine()
                    }
                    append(
                        """
                            }.get().metadata.installationPath.asFile.absolutePath
                        """.replaceIndent("    ")
                    )
                    if (extraConfig != null) {
                        appendLine()
                        append(extraConfig)
                    }
                    append("}")
                }
            )
        }

    @Test
    fun packageUberJarForCurrentOSJvm() = with(testProject("application/jvm")) {
        testPackageUberJarForCurrentOS(false)
    }

    @Test
    fun packageUberJarForCurrentOSMpp() = with(testProject("application/mpp")) {
        testPackageUberJarForCurrentOS(false)
    }

    @Test
    fun packageReleaseUberJarForCurrentOSJvm() = with(testProject("application/jvm")) {
        testPackageUberJarForCurrentOS(true)
    }

    @Test
    fun packageReleaseUberJarForCurrentOSMpp() = with(testProject("application/mpp")) {
        testPackageUberJarForCurrentOS(true)
    }

    private fun TestProject.testPackageUberJarForCurrentOS(release: Boolean) {
        val task = when {
            release -> ":packageReleaseUberJarForCurrentOS"
            else -> ":packageUberJarForCurrentOS"
        }

        val jarFileName = when {
            release -> "build/compose/jars/TestPackage-${currentTarget.id}-1.0.0-release.jar"
            else -> "build/compose/jars/TestPackage-${currentTarget.id}-1.0.0.jar"
        }

        gradle(task).checks {
            check.taskSuccessful(task)

            val resultJarFile = file(jarFileName)
            resultJarFile.checkExists()

            JarFile(resultJarFile).use { jar ->
                val mainClass = jar.manifest.mainAttributes.getValue("Main-Class")
                assertEquals("MainKt", mainClass, "Unexpected main class")

                jar.entries().toList().mapTo(HashSet()) { it.name }.apply {
                    checkContains("MainKt.class", "org/jetbrains/skiko/SkiaLayer.class")
                }
            }
        }
    }

    @Test
    fun testModuleClash() = with(testProject("application/moduleClashCli")) {
        gradle(":app:runDistributable").checks {
            check.taskSuccessful(":app:createDistributable")
            check.taskSuccessful(":app:runDistributable")
            check.logContains("Called lib1#util()")
            check.logContains("Called lib2#util()")
        }
    }

    @Test
    fun testJavaLogger() = with(testProject("application/javaLogger")) {
        gradle(":runDistributable").checks {
            check.taskSuccessful(":runDistributable")
            check.logContains("Compose Gradle plugin test log warning!")
        }
    }

    private fun macOptionsProject(appStore: Boolean) = testProject("application/macOptions").apply {
        file("build.gradle").modify {
            it.replace("%APP_STORE%", appStore.toString())
        }
    }

    @Test
    fun testMacOptions() {
        fun String.normalized(): String =
            trim().replace(
                "Copyright (C) ${Calendar.getInstance().get(Calendar.YEAR)}",
                "Copyright (C) CURRENT_YEAR"
            )

        Assumptions.assumeTrue(currentOS == OS.MacOS)

        with(macOptionsProject(appStore = false)) {
            gradle(":runDistributable").checks {
                check.taskSuccessful(":runDistributable")
                check.logContains("Hello, from Mac OS!")
                val appDir = testWorkDir.resolve("build/compose/binaries/main/app/TestPackage.app/Contents/")
                val actualInfoPlist = appDir.resolve("Info.plist").checkExists()
                val expectedInfoPlist = testWorkDir.resolve("Expected-Info.Plist")
                val actualInfoPlistNormalized = actualInfoPlist.readText().normalized()
                val expectedInfoPlistNormalized = expectedInfoPlist.readText().normalized()
                assertEquals(expectedInfoPlistNormalized, actualInfoPlistNormalized)
            }
            checkMacAppSignatureIsValid(release = false)
        }
    }

    @Test
    fun testMacAppStorePkgUsesMinimumSystemVersion() {
        Assumptions.assumeTrue(currentOS == OS.MacOS)

        with(macOptionsProject(appStore = true)) {
            gradle(":packagePkg").checks {
                check.taskSuccessful(":packagePkg")
                val pkgFile = testWorkDir.resolve("build/compose/binaries/main/pkg/TestPackage-1.0.0.pkg").checkExists()
                val expandedDir = testWorkDir.resolve("build/expanded-pkg")
                runProcess(MacUtils.pkgutil, listOf("--expand", pkgFile.absolutePath, expandedDir.absolutePath))
                // The minimum OS version in the product definition must match LSMinimumSystemVersion,
                // otherwise App Store Connect rejects the package
                val distribution = expandedDir.resolve("Distribution").checkExists().readText()
                val osVersions = Regex("<os-version\\s[^>]*>").findAll(distribution).map { it.value }.toList()
                assertEquals(
                    listOf("""<os-version min="12.0"/>"""),
                    osVersions,
                    "Unexpected OS versions in the product definition:\n$distribution"
                )
            }
        }
    }

    private fun macSignProject(
        identity: String,
        keychainFilename: String,
        javaVersion: String = "17"
    ) = testProject("application/macSign").apply {
        file("build.gradle").modify {
            it
                .replace("%IDENTITY%", identity)
                .replace("%KEYCHAIN%", keychainFilename)
                .replace("%JAVA_VERSION%", javaVersion)
        }
    }

    @Test
    fun testMacSignConfiguration() {
        Assumptions.assumeTrue(currentOS == OS.MacOS)

        with(macSignProject(identity = "Compose Test", keychainFilename = "compose.test.keychain")) {
            gradle("--dry-run", ":createDistributable")
        }
    }

    @Test
    fun testMacNotarizationConfiguration() {
        Assumptions.assumeTrue(currentOS == OS.MacOS)

        with(macSignProject(identity = "Compose Test", keychainFilename = "compose.test.keychain")) {
            gradle("--dry-run", ":notarizeDmg")
        }
    }

    private fun testMacSign(
        identity: String,
        keychainFilename: String,
        keychainPassword: String,
        javaVersion: String = "17"
    ) {
        Assumptions.assumeTrue(currentOS == OS.MacOS)

        fun security(vararg args: Any): ProcessRunResult {
            val args = args.map {
                if (it is File) it.absolutePath else it.toString()
            }
            return runProcess(MacUtils.security, args)
        }

        fun withNewDefaultKeychain(newKeychain: File, fn: () -> Unit) {
            val originalKeychain =
                security("default-keychain")
                    .out
                    .trim()
                    .trim('"')

            try {
                security("default-keychain", "-s", newKeychain)
                fn()
            } finally {
                security("default-keychain", "-s", originalKeychain)
            }
        }

        with(macSignProject(identity = identity, keychainFilename = keychainFilename, javaVersion = javaVersion)) {
            val keychain = file(keychainFilename)

            withNewDefaultKeychain(keychain) {
                security("default-keychain", "-s", keychain)
                security("unlock-keychain", "-p", keychainPassword, keychain)

                gradle(":createDistributable").checks {
                    check.taskSuccessful(":createDistributable")
                    val appDir = testWorkDir.resolve("build/compose/binaries/main/app/TestPackage.app/")
                    val result = runProcess(MacUtils.codesign, args = listOf("--verify", "--verbose", appDir.absolutePath))
                    val actualOutput = result.err.trim()
                    val expectedOutput = """
                        |${appDir.absolutePath}: valid on disk
                        |${appDir.absolutePath}: satisfies its Designated Requirement
                    """.trimMargin().trim()
                    assertEquals(actualOutput, expectedOutput)
                }

                gradle(":runDistributable").checks {
                    check.taskSuccessful(":runDistributable")
                    check.logContains("Signed app successfully started!")
                }
            }
        }
    }

    @Test
    @Disabled
    // the test does not work on CI and locally unless test keychain is opened manually
    fun testMacSign() {
        testMacSign(
            identity = "Compose Test",
            keychainFilename = "compose.test.keychain",
            keychainPassword = "compose.test"
        )
    }

    @Test
    @Disabled
    // the test does not work on CI and locally unless test keychain is opened manually
    fun testMacSignWithNonAsciiDeveloperId() {
        testMacSign(
            identity = "Cömpose Test",
            keychainFilename = "compose.test-non-ascii.keychain",
            keychainPassword = "compose.test",
            javaVersion = "21",  // https://bugs.openjdk.org/browse/JDK-8308042 fixed in JDK 21
        )
    }

    @Test
    fun testOptionsWithSpaces() {
        with(testProject("application/optionsWithSpaces")) {
            fun testRunTask(runTask: String) {
                gradle(runTask).checks {
                    check.taskSuccessful(runTask)
                    check.logContains("Running test options with spaces!")
                    check.logContains("Arg #1=Value 1!")
                    check.logContains("Arg #2=Value 2!")
                    check.logContains("JVM system property arg=Value 3!")
                }
            }

            testRunTask(":runDistributable")
            testRunTask(":run")

            gradle(":packageDistributionForCurrentOS").checks {
                check.taskSuccessful(":packageDistributionForCurrentOS")
            }
        }
    }

    @Test
    fun testDefaultArgs() {
        with(testProject("application/defaultArgs")) {
            fun testRunTask(runTask: String) {
                gradle(runTask).checks {
                    check.taskSuccessful(runTask)
                    check.logContains("compose.application.configure.swing.globals=true")
                }
            }

            testRunTask(":runDistributable")
            testRunTask(":run")

            gradle(":packageDistributionForCurrentOS").checks {
                check.taskSuccessful(":packageDistributionForCurrentOS")
            }
        }
    }

    @Test
    fun testDefaultArgsOverride() {
        with(testProject("application/defaultArgsOverride")) {
            fun testRunTask(runTask: String) {
                gradle(runTask).checks {
                    check.taskSuccessful(runTask)
                    check.logContains("compose.application.configure.swing.globals=false")
                }
            }

            testRunTask(":runDistributable")
            testRunTask(":run")

            gradle(":packageDistributionForCurrentOS").checks {
                check.taskSuccessful(":packageDistributionForCurrentOS")
            }
        }
    }

    @Test
    fun testSuggestModules() {
        with(testProject("application/jvm")) {
            gradle(":suggestRuntimeModules").checks {
                check.taskSuccessful(":suggestRuntimeModules")
                check.logContains("Suggested runtime modules to include:")
                check.logContains("modules(\"java.instrument\", \"jdk.unsupported\")")
            }
        }
    }

    @Test
    fun testUnpackSkiko() = with(testProject("application/unpackSkiko")) {
        testUnpackSkiko(":runDistributable")
    }

    @Test
    fun testUnpackSkikoFromUberJar() = with(testProject("application/unpackSkiko")) {
        enableJoinOutputJars()
        testUnpackSkiko(":runReleaseDistributable")
    }

    private fun TestProject.testUnpackSkiko(runDistributableTask: String) {
        gradle(runDistributableTask).checks {
            check.taskSuccessful(runDistributableTask)

            val libraryPathPattern = "Read skiko library path: '(.*)'".toRegex()
            val m = libraryPathPattern.find(check.log)
            val skikoDir = m?.groupValues?.get(1)?.let(::File)
            if (skikoDir == null || !skikoDir.exists()) {
                error("Invalid skiko path: $skikoDir")
            }
            val filesToFind = when (currentOS) {
                OS.Linux -> listOf("libskiko-linux-${currentArch.id}.so")
                OS.Windows -> listOf("skiko-windows-${currentArch.id}.dll", "icudtl.dat")
                OS.MacOS -> listOf("libskiko-macos-${currentArch.id}.dylib")
            }
            for (fileName in filesToFind) {
                skikoDir.resolve(fileName).checkExists()
            }
        }
    }

    @Test
    fun resources() = with(testProject("application/resources")) {
        gradle(":run").checks {
            check.taskSuccessful(":run")
        }

        gradle(":runDistributable").checks {
            check.taskSuccessful(":runDistributable")
        }
    }

    @Test
    fun emptyResources() = with(testProject("application/emptyAppResources")) {
        gradle(":run").checks {
            check.taskSuccessful(":run")
        }

        gradle(":runDistributable").checks {
            check.taskSuccessful(":runDistributable")
        }
    }

    @Test
    fun testWixUnzip() {
        Assumptions.assumeTrue(currentOS == OS.Windows) { "The test is only relevant for Windows" }

        with(testProject("application/jvm")) {
            gradle(":unzipWix").checks {
                check.taskSuccessful(":unzipWix")

                file("build/wix311").checkExists()
                file("build/wix311/light.exe").checkExists()
                file("wix311").checkNotExists()
            }
        }
    }

    @Suppress("SameParameterValue")
    private fun aotProject(
        aotMode: AotMode,
        javaVersion: Int,
        javaVendor: JvmVendor.KnownJvmVendor = JvmVendor.KnownJvmVendor.AMAZON,
        buildType: String = "release"
    ) : TestProject {
        return testProject("application/aot").apply {
            file("build.gradle.kts").modify {
                it
                    .replace("%AOT_MODE%", "AotMode.$aotMode")
                    .replace("buildTypes.release", "buildTypes.$buildType")
                    .replace("%JAVA_VERSION%", "$javaVersion")
                    .replace("%JVM_VENDOR%", javaVendor.name)
            }
        }
    }

    @Test
    fun testAppCdsNoneOnJdk17() {
        with(aotProject(AotMode.None, javaVendor = JvmVendor.KnownJvmVendor.AMAZON, javaVersion = 17)) {
            gradle(":packageReleaseDmg")
        }
    }

    @Test
    fun testAppCdsAutoFailsOnJdk17() = with(aotProject(AotMode.AppCdsAuto, javaVersion = 17)) {
        fun testRunTask(runTask: String) {
            gradleFailure(runTask).checks {
                check.logContains("AotMode '${AotMode.AppCdsAuto.name}' is not supported on JDK earlier than 19; current is 17")
            }
        }

        testRunTask(":runReleaseDistributable")
    }

    private val appCdsLoggedArchivePathRegex =
        Regex("\\[cds] Opened archive " +
                listOf(
                    ".*",
                    "build",
                    "compose",
                    "binaries",
                    ".*",
                    "app",
                    ".*",
                    AotMode.AppCdsMode.ARCHIVE_FILE_ARGUMENT
                        .replace("\$APPDIR", "app")
                        .replace(".", "\\.")
                ).joinToString(File.separator.replace("\\", "\\\\"))
        )

    @Test
    fun testAppCdsAuto() = with(aotProject(AotMode.AppCdsAuto, javaVersion = 21)) {
        fun testRunTask(taskName: String) {
            gradle(taskName).checks {
                check.taskSuccessful(taskName)
                check.logContains("[cds] Dumping shared data to file")
            }
            gradle(taskName).checks {
                check.taskSuccessful(taskName)
                check.logContainsMatch(appCdsLoggedArchivePathRegex)
                check.logDoesntContain("[cds] Specified shared archive not found")
                check.logDoesntContain("[cds] Dumping shared data to file")
                check.logDoesntContain("[cds] Initialize dynamic archive failed")
                check.logDoesntContain("[cds] An error has occurred while processing the shared archive file")
                check.logDoesntContain("[cds] Failed to initialize dynamic archive")
            }
            gradle(":clean")
        }

        testRunTask(":runReleaseDistributable")
    }

    @Test
    fun testAppCdsPrebuild() = with(aotProject(AotMode.AppCdsPrebuild, javaVersion = 21)) {
        fun testPackageAndRun(release: Boolean) {
            val releaseTag = if (release) "Release" else ""
            val packageTaskName = ":package${releaseTag}DistributionForCurrentOS"
            val createDistributableImplTaskName = ":create${releaseTag}DistributableImpl"
            val runDistributableTaskName = ":run${releaseTag}Distributable"
            gradle(packageTaskName).checks {
                check.taskSuccessful(packageTaskName)
                check.taskSuccessful(createDistributableImplTaskName)
                check.logContains("[cds] Dumping shared data to file")
                check.logContains("Running app to create archive: true")
            }
            checkMacAppSignatureIsValid(release)
            checkMacAppRunsFromDmg(release)
            checkMacAppRunsFromPkg(release)
            checkLinuxAppRunsFromPackages(release)

            gradle(runDistributableTaskName).checks {
                check.taskSuccessful(runDistributableTaskName)
                check.taskUpToDate(createDistributableImplTaskName)
                check.logContainsMatch(appCdsLoggedArchivePathRegex)
                check.logContains("Running app to create archive: false")
                check.logDoesntContain("[cds] Specified shared archive not found")
                check.logDoesntContain("[cds] Dumping shared data to file")
                check.logDoesntContain("[cds] Initialize dynamic archive failed")
                check.logDoesntContain("[cds] An error has occurred while processing the shared archive file")
                check.logDoesntContain("[cds] Failed to initialize dynamic archive")
            }
        }

        testPackageAndRun(release = true)
    }

    @Test
    fun testAppCdsCreateDistributable() = with(aotProject(AotMode.AppCdsPrebuild, javaVersion = 21)) {
        fun testPackageAndRun(release: Boolean) {
            val releaseTag = if (release) "Release" else ""
            val createDistributableTaskName = ":create${releaseTag}Distributable"
            val createDistributableImplTaskName = ":create${releaseTag}DistributableImpl"
            gradle(createDistributableTaskName).checks {
                check.taskSuccessful(createDistributableTaskName)
                check.taskSuccessful(createDistributableImplTaskName)
                check.logContains("[cds] Dumping shared data to file")
                check.logContains("Running app to create archive: true")
            }
            checkMacAppSignatureIsValid(release)
        }

        testPackageAndRun(release = true)
    }

    @Test
    fun testAppCdsCreateDistributableOutputs() = with(aotProject(AotMode.AppCdsPrebuild, javaVersion = 21)) {
        file("build.gradle.kts").appendOnNewLine(
            """
                tasks.register<Sync>("syncReleaseDistributable") {
                    from(tasks.named("createReleaseDistributable"))
                    into(layout.buildDirectory.dir("syncedReleaseDistributable"))
                }
            """.trimIndent()
        )

        gradle(":syncReleaseDistributable").checks {
            check.taskSuccessful(":createReleaseDistributable")
            check.taskSuccessful(":createReleaseDistributableImpl")
            check.taskSuccessful(":syncReleaseDistributable")

            val syncedDir = file("build/syncedReleaseDistributable")
            assertTrue(
                syncedDir.walk().any { it.name == AotMode.AppCdsMode.ARCHIVE_NAME },
                "No AppCDS archive in the synced distributable at $syncedDir"
            )
        }

        // Check that there are no problems in Gradle's validation of task outputs (e.g. implicit dependencies)
        gradle(":clean", ":createReleaseDistributable", ":packageReleaseDistributionForCurrentOS").checks {
            check.taskSuccessful(":createReleaseDistributable")
            check.taskSuccessful(":packageReleaseDistributionForCurrentOS")
        }
    }

    @Test
    fun testAotPrebuild() = with(aotProject(AotMode.AotPrebuild, javaVersion = 25)) {
        fun testPackageAndRun(release: Boolean) {
            val releaseTag = if (release) "Release" else ""
            val packageTaskName = ":package${releaseTag}DistributionForCurrentOS"
            val createDistributableImplTaskName = ":create${releaseTag}DistributableImpl"
            val runDistributableTaskName = ":run${releaseTag}Distributable"
            gradle(packageTaskName).checks {
                check.taskSuccessful(packageTaskName)
                check.taskSuccessful(createDistributableImplTaskName)
                check.logContains("[aot] Selected AOTMode=record because AOTCacheOutput is specified")
                check.logContains("AOTCache creation is complete")
                check.logContains("Running app to create archive: true")
            }
            checkMacAppSignatureIsValid(release)
            checkMacAppRunsFromDmg(release)
            checkMacAppRunsFromPkg(release)
            checkLinuxAppRunsFromPackages(release)

            gradle(runDistributableTaskName).checks {
                check.taskSuccessful(runDistributableTaskName)
                check.taskUpToDate(createDistributableImplTaskName)
                check.logContains("[aot] Opened AOT cache")
                check.logContains("[aot] Using AOT-linked classes: true")
                check.logContains("Running app to create archive: false")
            }
        }

        testPackageAndRun(release = true)
    }

    /**
     * Checks the packages with an installation path for which jpackage lays out the app's files differently from the
     * app image, and with a package name different from the app's name.
     */
    @Test
    fun testAotPrebuildWithUsrInstallationPathAndLinuxPackageName() {
        Assumptions.assumeTrue(currentOS == OS.Linux)

        with(aotProject(AotMode.AotPrebuild, javaVersion = 25)) {
            file("build.gradle.kts").appendOnNewLine(
                """
                compose.desktop {
                    application {
                        nativeDistributions {
                            linux {
                                installationPath = "/usr"
                                packageName = "simple-package"
                            }
                        }
                    }
                }
                """.trimIndent()
            )

            gradle(":packageReleaseDeb", ":packageReleaseRpm").checks {
                check.taskSuccessful(":packageReleaseDeb")
                check.taskSuccessful(":packageReleaseRpm")
            }
            checkLinuxPackagesHaveAppImageModificationTimes(release = true)
        }
    }

    @Test
    fun testAotCreateDistributable() = with(aotProject(AotMode.AotPrebuild, javaVersion = 25)) {
        fun testPackageAndRun(release: Boolean) {
            val releaseTag = if (release) "Release" else ""
            val createDistributableTaskName = ":create${releaseTag}Distributable"
            val createDistributableImplTaskName = ":create${releaseTag}DistributableImpl"
            gradle(createDistributableTaskName).checks {
                check.taskSuccessful(createDistributableTaskName)
                check.taskSuccessful(createDistributableImplTaskName)
                check.logContains("[aot] Selected AOTMode=record because AOTCacheOutput is specified")
                check.logContains("AOTCache creation is complete")
                check.logContains("Running app to create archive: true")
            }
            checkMacAppSignatureIsValid(release)
        }

        testPackageAndRun(release = true)
    }

    /**
     * Checks that the signature of the packaged macOS app is valid, if the app is signed.
     *
     * Note that without a signing identity, the app is signed ad hoc on Apple Silicon, but is left unsigned on Intel.
     */
    private fun TestProject.checkMacAppSignatureIsValid(release: Boolean) {
        if (currentOS != OS.MacOS) return

        val appImageRootDir = file("build/compose/binaries/main${if (release) "-release" else ""}/app")
        val appDir = appImageRootDir.listFiles { file -> file.name.endsWith(".app") }!!.single()

        // A signed bundle always has the seal of its resources.
        // Note that removing the signature deletes the file, but leaves the (empty) _CodeSignature directory.
        if (!appDir.resolve("Contents/_CodeSignature/CodeResources").isFile) return

        val result = runProcess(
            tool = MacUtils.codesign,
            args = listOf("--verify", "--deep", "--strict", "--verbose", appDir.absolutePath),
            checkExitCodeIsNormal = false
        )
        assertEquals(0, result.exitCode, "Invalid app signature:\n${result.err}")
    }

    /**
     * Checks that the macOS app runs from the packaged DMG.
     *
     * The test project is configured with `exitAppOnAotFailure = true`, so this also checks that the app's class
     * archive can be used when the app is installed from the DMG.
     */
    private fun TestProject.checkMacAppRunsFromDmg(release: Boolean) {
        if (currentOS != OS.MacOS) return

        val dmgDir = file("build/compose/binaries/main${if (release) "-release" else ""}/dmg")
        val dmg = dmgDir.listFiles { file -> file.extension == "dmg" }!!.single()
        val mountPoint = file("build/dmg-mount").apply { mkdirs() }
        runProcess(
            tool = MacUtils.hdiutil,
            args = listOf("attach", "-readonly", "-nobrowse", "-noautoopen", "-mountpoint", mountPoint.absolutePath, dmg.absolutePath)
        )
        try {
            val appDir = mountPoint.listFiles { file -> file.name.endsWith(".app") }!!.single()
            val result = runProcess(
                tool = appDir.resolve("Contents/MacOS/${appDir.nameWithoutExtension}"),
                args = emptyList(),
                checkExitCodeIsNormal = false
            )
            assertEquals(0, result.exitCode, "Running the app from the DMG failed:\n${result.out}\n${result.err}")
            assertTrue(
                "Running app to create archive: false" in result.out,
                "Unexpected output when running the app from the DMG:\n${result.out}"
            )
        } finally {
            runProcess(tool = MacUtils.hdiutil, args = listOf("detach", mountPoint.absolutePath))
        }
    }

    /**
     * Checks that the macOS app runs from the packaged PKG.
     *
     * The PKG is expanded rather than installed; like installing, expanding keeps the modification times of the files
     * in it. The test project is configured with `exitAppOnAotFailure = true`, so this also checks that the app's class
     * archive can be used when the app is installed from the PKG.
     */
    private fun TestProject.checkMacAppRunsFromPkg(release: Boolean) {
        if (currentOS != OS.MacOS) return

        val pkg = binariesDir(release).resolve("pkg").listFiles { file -> file.extension == "pkg" }!!.single()
        val expandedDir = file("build/expanded-pkg").apply { deleteRecursively() }
        runProcess(tool = MacUtils.pkgutil, args = listOf("--expand-full", pkg.absolutePath, expandedDir.absolutePath))
        val appDir = expandedDir.walk().single { file -> file.isDirectory && file.name.endsWith(".app") }
        val result = runProcess(
            tool = appDir.resolve("Contents/MacOS/${appDir.nameWithoutExtension}"),
            args = emptyList(),
            checkExitCodeIsNormal = false
        )
        assertEquals(0, result.exitCode, "Running the app from the PKG failed:\n${result.out}\n${result.err}")
        assertTrue(
            "Running app to create archive: false" in result.out,
            "Unexpected output when running the app from the PKG:\n${result.out}"
        )
    }

    /**
     * Checks that the Linux app runs from the packaged DEB and RPM.
     *
     * The packages are extracted rather than installed; like installing, extracting keeps the modification times of the
     * files in them. The test project is configured with `exitAppOnAotFailure = true`, so this also checks that the
     * app's class archive can be used when the app is installed from the packages.
     */
    private fun TestProject.checkLinuxAppRunsFromPackages(release: Boolean) {
        if (currentOS != OS.Linux) return

        // Check all the packages before failing, to report all the broken ones
        val failures = linuxPackageFormats.mapNotNull { format ->
            val extractedDir = extractLinuxPackage(format, release)
            val launcher = extractedDir.walk().single { file ->
                file.isFile && (file.parentFile.name == "bin") &&
                    file.parentFile.resolveSibling("lib/app/${file.name}.cfg").isFile
            }
            val result = runProcess(tool = launcher, args = emptyList(), checkExitCodeIsNormal = false)
            when {
                result.exitCode != 0 ->
                    "Running the app from the $format package failed:\n${result.out}\n${result.err}"
                "Running app to create archive: false" !in result.out ->
                    "Unexpected output when running the app from the $format package:\n${result.out}"
                else -> null
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n\n"))
    }

    /**
     * Checks that the files of the app's content directory (the one with `app` and `runtime`) in the packaged DEB and
     * RPM have the same modification times, in whole seconds, as in the app image.
     *
     * This is for packages the app can't be run from without installing them, e.g. with the `/usr` installation path,
     * where the launcher looks for the app's files at their installed location.
     */
    private fun TestProject.checkLinuxPackagesHaveAppImageModificationTimes(release: Boolean) {
        if (currentOS != OS.Linux) return

        fun File.contentDir() = walk()
            .single { file -> file.isFile && (file.extension == "cfg") && (file.parentFile.name == "app") }
            .parentFile.parentFile

        fun File.modificationTimesInSeconds() = walk()
            .filter { it.isFile }
            .associate { it.relativeTo(this).path to it.lastModified() / 1000 }

        val appImageModificationTimes = binariesDir(release).resolve("app").contentDir().modificationTimesInSeconds()
        // Check all the packages before failing, to report all the broken ones
        val failures = linuxPackageFormats.mapNotNull { format ->
            val packageModificationTimes = extractLinuxPackage(format, release).contentDir().modificationTimesInSeconds()
            // Files laid out differently in the package than in the app image (e.g. libapplauncher.so) are skipped; the
            // JVM doesn't check them
            val mismatchedPaths = packageModificationTimes.keys.filter { path ->
                (path in appImageModificationTimes) && (packageModificationTimes[path] != appImageModificationTimes[path])
            }
            when {
                "app/${AotMode.AotPrebuild.ARCHIVE_NAME}" !in packageModificationTimes ->
                    "No AOT cache in the $format package"
                mismatchedPaths.isNotEmpty() ->
                    "Modification times of ${mismatchedPaths.size} files in the $format package differ from the app " +
                        "image, e.g. ${mismatchedPaths.first()}"
                else -> null
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n\n"))
    }

    private val linuxPackageFormats = listOf("deb", "rpm")

    private fun TestProject.binariesDir(release: Boolean) =
        file("build/compose/binaries/main${if (release) "-release" else ""}")

    /**
     * Extracts the packaged DEB or RPM, keeping the modification times of its files, and returns the directory it was
     * extracted into.
     */
    private fun TestProject.extractLinuxPackage(format: String, release: Boolean): File {
        val packageFile = binariesDir(release).resolve(format).listFiles { file -> file.extension == format }!!.single()
        val extractedDir = file("build/extracted-$format").apply {
            deleteRecursively()
            mkdirs()
        }
        if (format == "deb") {
            runProcess(UnixUtils.dpkgDeb, listOf("-x", packageFile.absolutePath, extractedDir.absolutePath))
        } else {
            runProcess(
                tool = File("/bin/sh"),
                args = listOf(
                    "-c",
                    "rpm2archive - < '${packageFile.absolutePath}' | tar -xzf - -C '${extractedDir.absolutePath}'"
                )
            )
        }
        return extractedDir
    }

    @Test
    fun testAppCdsInDevBuildType(): Unit =
        with(aotProject(AotMode.AppCdsPrebuild, javaVersion = 21, buildType = "dev")) {
            gradle(":createDistributable").checks {
                check.taskSuccessful(":createDistributableImpl")
                check.logContains("Running app to create archive: true")
            }
            checkMacAppSignatureIsValid(release = false)
            gradle(":runDistributable").checks {
                check.taskSuccessful(":runDistributable")
                check.logContainsMatch(appCdsLoggedArchivePathRegex)
                check.logContains("Running app to create archive: false")
            }
        }

    @Test
    fun buildTypeArgs(): Unit = with(testProject("application/jvmKotlinDsl")) {
        file("build.gradle.kts").appendOnNewLine(
            """
                compose.desktop {
                    application {
                        args += "common"
                        jvmArgs += "-Dtest.common"
                        buildTypes.dev {
                            args += "dev"
                            jvmArgs += "-Dtest.dev"
                        }
                        buildTypes.release {
                            args += "release1"
                            args("release2")
                            jvmArgs += "-Dtest.release1"
                            jvmArgs("-Dtest.release2")
                        }
                    }
                }

                afterEvaluate {
                    fun printArgs(taskName: String, args: List<String>, jvmArgs: List<String>) {
                        println("args of ${'$'}taskName: ${'$'}args")
                        println("jvmArgs of ${'$'}taskName: ${'$'}{jvmArgs.filter { it.startsWith("-Dtest.") }}")
                    }

                    tasks.withType<JavaExec>().forEach { printArgs(it.name, it.args.orEmpty(), it.jvmArgs.orEmpty()) }
                    tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().forEach {
                        printArgs(it.name, it.launcherArgs.get(), it.launcherJvmArgs.get())
                    }
                }
            """.trimIndent()
        )

        gradle("help").checks {
            for (taskName in listOf("run", "packageDmg")) {
                check.logContains("\nargs of $taskName: [common, dev]")
                check.logContains("jvmArgs of $taskName: [-Dtest.common, -Dtest.dev]")
            }
            for (taskName in listOf("runRelease", "packageReleaseDmg")) {
                check.logContains("\nargs of $taskName: [common, release1, release2]")
                check.logContains("jvmArgs of $taskName: [-Dtest.common, -Dtest.release1, -Dtest.release2]")
            }
        }
    }

    @Test
    fun perOsSettings(): Unit = with(testProject("application/jvmKotlinDsl")) {
        fun osSettings(os: String) = """
            $os {
                args += "$os-arg1"
                args("$os-arg2")
                jvmArgs += "-Dtest.$os-1"
                jvmArgs("-Dtest.$os-2")
                modules += "test.$os.module1"
                modules("test.$os.module2")
                description = "$os description"
            }
        """

        file("build.gradle.kts").appendOnNewLine(
            """
                compose.desktop {
                    application {
                        args += "common-arg"
                        jvmArgs += "-Dtest.common"
                        buildTypes.release {
                            args += "release-arg"
                            jvmArgs += "-Dtest.release"
                        }
                        nativeDistributions {
                            modules("test.common.module")
                            description = "Common description"
                            ${osSettings("macOS")}
                            ${osSettings("windows")}
                            ${osSettings("linux")}
                        }
                    }
                }

                afterEvaluate {
                    fun List<String>.testValues() = filter { it.startsWith("-Dtest.") || it.startsWith("test.") }

                    tasks.named<JavaExec>("runRelease").get().let {
                        println("run args: ${'$'}{it.args}")
                        println("run jvmArgs: ${'$'}{it.jvmArgs.orEmpty().testValues()}")
                    }
                    tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>()
                        .getByName("packageReleaseDmg").let {
                        println("package args: ${'$'}{it.launcherArgs.get()}")
                        println("package jvmArgs: ${'$'}{it.launcherJvmArgs.get().testValues()}")
                        println("package description: ${'$'}{it.packageDescription.get()}")
                    }
                    tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask>()
                        .getByName("createRuntimeImage").let {
                        println("runtime image modules: ${'$'}{it.modules.get().testValues()}")
                    }
                }
            """.trimIndent()
        )

        val os = when (currentOS) {
            OS.MacOS -> "macOS"
            OS.Windows -> "windows"
            OS.Linux -> "linux"
        }
        val args = "[common-arg, $os-arg1, $os-arg2, release-arg]"
        val jvmArgs = "[-Dtest.common, -Dtest.$os-1, -Dtest.$os-2, -Dtest.release]"
        gradle("help").checks {
            check.logContains("run args: $args")
            check.logContains("run jvmArgs: $jvmArgs")
            check.logContains("package args: $args")
            check.logContains("package jvmArgs: $jvmArgs")
            check.logContains("package description: $os description")
            check.logContains("runtime image modules: [test.common.module, test.$os.module1, test.$os.module2]")
        }
    }

    @Test
    fun outerDslScopeIsNotImplicitlyAccessible(): Unit = with(testProject("application/jvmKotlinDsl")) {
        val buildFile = file("build.gradle.kts")
        val originalBuildScript = buildFile.readText()

        fun setApplicationConfiguration(configuration: String) = buildFile.writeText(
            "$originalBuildScript\ncompose.desktop { application { $configuration } }"
        )

        fun checkFails(configuration: String, inaccessibleMember: String) {
            setApplicationConfiguration(configuration)
            gradleFailure("help").checks {
                check.logContainsMatch(Regex("'[^']*\\b$inaccessibleMember\\b[^']*' cannot be called in this context"))
            }
        }

        checkFails("""buildTypes.release { mainClass = "Main" }""", "mainClass")
        checkFails("""buildTypes.release.proguard { mainClass = "Main" }""", "mainClass")
        checkFails("""nativeDistributions { macOS { vendor = "Test" } }""", "vendor")
        checkFails("""nativeDistributions { windows { packageName = "Test" } }""", "packageName")
        checkFails("""nativeDistributions { macOS { signing { bundleID = "test" } } }""", "bundleID")

        // Explicit access to the outer scope, and implicit access to the project, are allowed
        setApplicationConfiguration(
            """
                nativeDistributions {
                    windows {
                        this@nativeDistributions.packageName = "Test"
                        iconFile.set(rootProject.file("icon.ico"))
                    }
                }
                buildTypes.release.proguard {
                    maxHeapSize.set(providers.gradleProperty("test.maxHeapSize"))
                }
            """.trimIndent()
        )
        gradle("help").checks {
            check.taskSuccessful(":help")
        }
    }

    private fun TestProject.enableJoinOutputJars() {
        val enableJoinOutputJars = """
                    compose.desktop {
                        application {
                            buildTypes.release.proguard {
                                joinOutputJars.set(true)
                            }
                        }
                    }
                """.trimIndent()
        file("build.gradle").modify { "$it\n$enableJoinOutputJars" }
    }
}
