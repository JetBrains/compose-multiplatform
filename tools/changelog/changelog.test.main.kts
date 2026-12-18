import java.io.File
import java.nio.file.Files

// Tests

val tests = listOf(
    test("test prerelease updates Latest only") {
        // State: VERSIONS.md is missing; history has only stable 1.0.0 versions.
        runChangelog("v1.0.0", "v1.1.0-alpha01")

        val release = changelogFile.readText().substringBefore("\n# 1.0.0")
        val features = release.substringAfter("## Features\n\n").substringBefore("\n## Components").trimEnd()
        // Expected: both fixture PRs appear in the complete Features section.
        check(features == """
            ### Desktop

            - v1.1.0-alpha01 release feature [#101](https://github.com/JetBrains/compose-multiplatform-core/pull/101)
            - v1.1.0-alpha01 release feature [#201](https://github.com/JetBrains/compose-multiplatform/pull/201)
        """.trimIndent())

        val releasedLibraries = release.substringAfter("### Released libraries\n\n").substringBefore("\n\n---")
        // Expected: the complete note and table contain only published library rows.
        check(releasedLibraries == """
            > [!NOTE]
            > See all libraries in [VERSIONS.md](https://github.com/JetBrains/compose-multiplatform/blob/master/VERSIONS.md)

            | Library group | Coordinates | Based on Jetpack |
            |---------------|-------------|------------------|
            | Runtime | `org.jetbrains.compose.runtime:runtime*:1.1.0-alpha01` | [Runtime 1.1.0-alpha01](https://developer.android.com/jetpack/androidx/releases/compose-runtime#1.1.0-alpha01) |
            | UI | `org.jetbrains.compose.ui:ui*:1.1.0-alpha01` | [UI 1.1.0-alpha01](https://developer.android.com/jetpack/androidx/releases/compose-ui#1.1.0-alpha01) |
            | Foundation | `org.jetbrains.compose.foundation:foundation*:1.1.0-alpha01` | [Foundation 1.1.0-alpha01](https://developer.android.com/jetpack/androidx/releases/compose-foundation#1.1.0-alpha01) |
            | Material | `org.jetbrains.compose.material:material*:1.1.0-alpha01` | [Material 1.1.0-alpha01](https://developer.android.com/jetpack/androidx/releases/compose-material#1.1.0-alpha01) |
            | Navigation | `org.jetbrains.androidx.navigation:navigation-*:2.0.0` | [Navigation 2.0.0](https://developer.android.com/jetpack/androidx/releases/navigation#2.0.0) |
        """.trimIndent())
        check(versionsFile.readText() == versionsMarkdown("1.0.0", "1.0.0", "2.0.0", "1.1.0-alpha01", "1.1.0-alpha01", "2.0.0"))
    },
    test("test newer stable updates both sections") {
        // State: the index is in Stable/Latest format, with Latest 1.1.0-alpha01.
        seedVersions("1.0.0", "1.0.0", "2.0.0", "1.1.0-alpha01", "1.1.0-alpha01", "2.2.0-alpha01")
        runChangelog("v1.1.0-alpha01", "v1.2.0")

        // Expected: stable plugin/runtime advance both sections; the Navigation prerelease stays Latest only.
        check(versionsFile.readText() == versionsMarkdown("1.2.0", "1.2.0", "2.0.0", "1.2.0", "1.2.0", "2.2.0-alpha01"))
    },
    test("test older stable hotfix advances Stable without replacing Latest") {
        // State: Latest is Compose 1.2.0 with Navigation 2.2.0-alpha01; Stable Navigation is 2.0.0.
        seedVersions("1.2.0", "1.2.0", "2.0.0", "1.2.0", "1.2.0", "2.2.0-alpha01")
        runChangelog("v1.2.0", "v1.0.1")

        // Expected: Navigation advances to 2.1.0 in Stable while Latest retains the prerelease.
        check(versionsFile.readText() == versionsMarkdown("1.2.0", "1.2.0", "2.1.0", "1.2.0", "1.2.0", "2.2.0-alpha01"))
    },
    test("test rerunning a release is idempotent") {
        // State: the hotfix release has not yet been generated.
        seedVersions("1.2.0", "1.2.0", "2.0.0", "1.2.0", "1.2.0", "2.2.0-alpha01")
        runChangelog("v1.2.0", "v1.0.1")
        val firstChangelog = changelogFile.readText()
        val firstVersions = versionsFile.readText()
        runChangelog("v1.2.0", "v1.0.1")

        // Expected: a single entry is retained and the version index is unchanged.
        check(changelogFile.readText().lines().count { it.startsWith("# 1.0.1 ") } == 1)
        check(versionsFile.readText() == firstVersions)
        check(changelogFile.readText() == firstChangelog)
    },
    test("test missing fixture fails without network fallback") {
        // State: the core repository's pull-request fixture is missing.
        fixtureFolder.resolve("pull-requests/$coreRepo.json").delete()
        val output = runChangelog("v1.2.0", "v1.0.1", expectSuccess = false)

        // Expected: the run fails from its fixture and never requests or clones a remote resource.
        check("Request https://" !in output && "Cloning https://" !in output)
    },
    test("test missing library config fails without working-copy fallback") {
        // State: the current Compose Multiplatform commit has no Library.kt.
        tagWithoutLibraryKt("vMissingConfig")
        val output = runChangelog("v1.2.0", "vMissingConfig", expectSuccess = false)

        // Expected: the requested commit fails instead of using this checkout's Library.kt.
        check("Can't read .teamcity/src/compose/Library.kt" in output)
    },
)

//region Test framework

// Avoid using __FILE__ here since it has a caching bug
// https://youtrack.jetbrains.com/issue/KT-77524/
val scriptFile: File =
    System.getProperty("sun.java.command")
        ?.split(" ")
        ?.find { it.endsWith(".kts") }
        ?.let { File(it).canonicalFile }
        ?: error("Can't find script path from args: ${System.getProperty("sun.java.command")}")
val changelogScript = scriptFile.parentFile.resolve("changelog.main.kts")

data class ChangelogTest(val name: String, val body: TestFixture.() -> Unit)

fun test(name: String, body: TestFixture.() -> Unit) = ChangelogTest(name, body)

class TestFixture {
    val fixtureFolder: File = Files.createTempDirectory(scriptFile.parentFile.toPath(), "test-fixtures-").toFile()
    val changelogFile = fixtureFolder.resolve("CHANGELOG.md")
    val versionsFile = fixtureFolder.resolve("VERSIONS.md")
    val coreRepo = "JetBrains/compose-multiplatform-core"
    private val composeRepo = "JetBrains/compose-multiplatform"
    private val libraryKtPath = ".teamcity/src/compose/Library.kt"

    init {
        val coreCommits = createRepository(coreRepo)
        val composeCommits = createRepository(composeRepo) { repository, commit ->
            when (commit) {
                "v1.0.0" -> writeVersions(repository, commit, "1.0.0", "1.9.0", "1.0.0", "1.9.0")
                "v1.1.0-alpha01" -> writeVersions(repository, commit, "1.1.0-alpha01", "2.0.0", "1.1.0-alpha01", "2.0.0")
                "v1.2.0" -> writeVersions(repository, commit, "1.2.0", "2.2.0-alpha01", "1.2.0", "2.2.0-alpha01")
                "v1.0.1" -> writeVersions(repository, commit, "1.0.1", "2.1.0", "1.0.1", "2.1.0")
            }
        }
        writePullRequests(coreRepo, coreCommits, 101)
        writePullRequests(composeRepo, composeCommits, 201)

        changelogFile.writeText(
            """
                # 1.0.0 (October 2024)

                ## Components

                ### Gradle plugin

                `org.jetbrains.compose` version `1.0.0`

                ### Libraries

                | Library group | Coordinates | Based on Jetpack |
                |---------------|-------------|------------------|
                | Runtime | `org.jetbrains.compose.runtime:runtime*:1.0.0` | [Runtime 1.0.0](https://developer.android.com/jetpack/androidx/releases/compose-runtime#1.0.0) |
                | Navigation | `org.jetbrains.androidx.navigation:navigation-*:1.9.0` | [Navigation 1.9.0](https://developer.android.com/jetpack/androidx/releases/navigation#1.9.0) |

                ---
            """.trimIndent()
        )
    }

    fun close() {
        fixtureFolder.deleteRecursively()
    }

    fun seedVersions(
        stablePlugin: String,
        stableRuntime: String,
        stableNavigation: String,
        latestPlugin: String,
        latestRuntime: String,
        latestNavigation: String,
    ) {
        versionsFile.writeText(versionsMarkdown(stablePlugin, stableRuntime, stableNavigation, latestPlugin, latestRuntime, latestNavigation))
    }

    fun versionsMarkdown(
        stablePlugin: String,
        stableRuntime: String,
        stableNavigation: String,
        latestPlugin: String,
        latestRuntime: String,
        latestNavigation: String,
    ) = versionSection("Stable", stablePlugin, stableRuntime, stableNavigation) + "\n" +
            versionSection("Latest", latestPlugin, latestRuntime, latestNavigation)

    private fun versionSection(heading: String, plugin: String, runtime: String, navigation: String) = buildString {
        appendLine("# $heading")
        appendLine()
        appendLine("`org.jetbrains.compose` version `$plugin`")
        appendLine()
        appendLine("| Library group | Coordinates | Based on Jetpack |")
        appendLine("|---------------|-------------|------------------|")
        appendLine("| Runtime | `org.jetbrains.compose.runtime:runtime*:$runtime` | [Runtime $runtime](https://developer.android.com/jetpack/androidx/releases/compose-runtime#$runtime) |")
        appendLine("| Navigation | `org.jetbrains.androidx.navigation:navigation-*:$navigation` | [Navigation $navigation](https://developer.android.com/jetpack/androidx/releases/navigation#$navigation) |")
    }

    fun runChangelog(previousTag: String, currentTag: String, expectSuccess: Boolean = true): String {
        val process = ProcessBuilder(
            "kotlin",
            changelogScript.absolutePath,
            "$previousTag..$currentTag",
            "--testFolder=${fixtureFolder.absolutePath}"
        )
            .directory(scriptFile.parentFile.parentFile.parentFile)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exitCode = process.waitFor()
        check((exitCode == 0) == expectSuccess) { "Changelog script exited with $exitCode\n$output" }
        return output
    }

    fun tagWithoutLibraryKt(tag: String) {
        val repository = fixtureFolder.resolve("repositories/$composeRepo")
        runGit(repository, "checkout", "--detach", "v1.2.0")
        runGit(repository, "rm", libraryKtPath)
        runGit(repository, "commit", "-m", "$tag release")
        runGit(repository, "tag", tag)
    }

    private fun runGit(folder: File, vararg arguments: String): String {
        val process = ProcessBuilder(listOf("git") + arguments)
            .directory(folder)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { "Git command failed: ${arguments.joinToString(" ")}\n$output" }
        return output.trim()
    }

    private fun createRepository(repo: String, writeVersion: (File, String) -> Unit = { _, _ -> }): Map<String, String> {
        val folder = fixtureFolder.resolve("repositories/$repo").apply { mkdirs() }
        runGit(folder, "init")
        runGit(folder, "config", "user.name", "Changelog test")
        runGit(folder, "config", "user.email", "changelog-test@example.com")
        folder.resolve("history.txt").writeText("initial\n")
        writeVersion(folder, "v1.0.0")
        runGit(folder, "add", ".")
        runGit(folder, "commit", "-m", "initial release")

        val commits = mutableMapOf<String, String>()
        fun release(tag: String): String {
            folder.resolve("history.txt").appendText("$tag\n")
            writeVersion(folder, tag)
            runGit(folder, "add", ".")
            runGit(folder, "commit", "-m", "$tag release")
            runGit(folder, "tag", tag)
            return runGit(folder, "rev-parse", "HEAD").also { commits[tag] = it }
        }
        runGit(folder, "tag", "v1.0.0")
        commits["v1.0.0"] = runGit(folder, "rev-parse", "HEAD")
        release("v1.1.0-alpha01")
        release("v1.2.0")
        release("v1.0.1")
        return commits
    }

    private fun jsonString(value: String) = "\"" + value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n") + "\""

    private fun writePullRequests(repo: String, commits: Map<String, String>, firstNumber: Int) {
        val pulls = commits.entries.drop(1).mapIndexed { index, (tag, commit) ->
            val number = firstNumber + index
            """
                {
                  "html_url": ${jsonString("https://github.com/$repo/pull/$number")},
                  "number": $number,
                  "title": ${jsonString("$tag change")},
                  "body": ${jsonString("## Release Notes\n### Features - Desktop\n- $tag release feature")},
                  "merge_commit_sha": ${jsonString(commit)}
                }
            """.trimIndent()
        }
        fixtureFolder.resolve("pull-requests/$repo.json").apply {
            parentFile.mkdirs()
            writeText(pulls.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n"))
        }
    }

    private fun writeVersions(
        repository: File,
        commit: String,
        compose: String,
        navigation: String,
        composeRedirect: String,
        navigationRedirect: String,
    ) {
        repository.resolve(libraryKtPath).apply {
            parentFile.mkdirs()
            writeText(
                """
                    val Library.publishingVersion: String
                        get() = when (this) {
                            Library.COMPOSE -> "$compose"
                            Library.NAVIGATION -> "$navigation"
                        }

                    val excludedLibraries = setOf(Library.COMPOSE_MATERIAL3)
                """.trimIndent()
            )
        }
        val versionsFolder = fixtureFolder.resolve("versions/$commit")
        versionsFolder.mkdirs()
        versionsFolder.resolve("redirectversions.toml").writeText(
            """
                "androidx.compose" = "$composeRedirect"
                "androidx.navigation" = "$navigationRedirect"
            """.trimIndent()
        )
    }
}

for (test in tests) {
    val fixture = TestFixture()
    try {
        test.body(fixture)
        println("${test.name} passed")
    } finally {
        fixture.close()
    }
}
println("Changelog tests passed")

//endregion