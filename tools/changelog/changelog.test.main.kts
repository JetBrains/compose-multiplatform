import java.io.File
import java.nio.file.Files

// Tests

fun testPrereleaseUpdatesLatestOnly() {
    // State: VERSIONS.md is missing; history has only stable 1.0.0 versions.
    runChangelog("v1.0.0", "v1.1.0-alpha01")

    val release = changelogFile.readText().substringBefore("\n# 1.0.0")
    val stable = section("Stable")
    val latest = section("Latest")
    // Expected: release notes include only published libraries; prerelease plugin/runtime advance Latest.
    check("### Released libraries" in release)
    check("v1.1.0-alpha01 change" in release && "v1.1.0-alpha01 release feature" in release)
    check("| Runtime | `org.jetbrains.compose.runtime:runtime*:1.1.0-alpha01` |" in release)
    check("| Navigation | `org.jetbrains.androidx.navigation:navigation-*:2.0.0` |" in release)
    check("| Material3 |" !in release && "| Lifecycle |" !in release && "| WindowManager Core |" !in release)

    // Expected: stable Navigation advances both sections.
    check("version `1.0.0`" in stable && "runtime*:1.0.0" in stable)
    check("version `1.1.0-alpha01`" in latest && "runtime*:1.1.0-alpha01" in latest)
    check("navigation-*:2.0.0" in stable && "navigation-*:2.0.0" in latest)
    check("This file is generated" !in versionsFile.readText())
}

fun testNewerStableUpdatesBothSections() {
    // State: the old index has Latest 1.1.0-alpha01; history provides Stable 1.0.0.
    versionsFile.writeText(
        """
            `org.jetbrains.compose` version `1.1.0-alpha01`

            | Library group | Coordinates | Based on Jetpack |
            |---------------|-------------|------------------|
            | Runtime | `org.jetbrains.compose.runtime:runtime*:1.1.0-alpha01` | [Runtime 1.1.0-alpha01](https://developer.android.com/jetpack/androidx/releases/compose-runtime#1.1.0-alpha01) |
            | Navigation | `org.jetbrains.androidx.navigation:navigation-*:2.0.0` | [Navigation 2.0.0](https://developer.android.com/jetpack/androidx/releases/navigation#2.0.0) |
        """.trimIndent()
    )
    runChangelog("v1.1.0-alpha01", "v1.2.0")

    val stable = section("Stable")
    val latest = section("Latest")
    // Expected: stable plugin/runtime replace both sections; the Navigation prerelease stays Latest only.
    check("version `1.2.0`" in stable && "runtime*:1.2.0" in stable)
    check("version `1.2.0`" in latest && "runtime*:1.2.0" in latest)
    check("navigation-*:2.0.0" in stable && "navigation-*:2.2.0-alpha01" in latest)
}

fun testOlderStableHotfixAdvancesStableWithoutReplacingLatest() {
    // State: Navigation Latest is 2.2.0-alpha01; Stable is 2.0.0.
    runChangelog("v1.2.0", "v1.0.1")

    val stable = section("Stable")
    val latest = section("Latest")
    // Expected: Navigation stable hotfix advances Stable only; older plugin/runtime versions are retained.
    check("version `1.2.0`" in stable && "version `1.2.0`" in latest)
    check("runtime*:1.2.0" in stable && "runtime*:1.2.0" in latest)
    check("navigation-*:2.1.0" in stable && "navigation-*:2.2.0-alpha01" in latest)
}

fun testRerunningReleaseIsIdempotent() {
    // State: the hotfix release has already been generated.
    val previousVersions = versionsFile.readText()
    runChangelog("v1.2.0", "v1.0.1")

    // Expected: one changelog entry for the release and no versions-index changes.
    check(changelogFile.readText().lines().count { it.startsWith("# 1.0.1 ") } == 1)
    check(versionsFile.readText() == previousVersions)
}

fun testMissingFixtureFailsWithoutNetworkFallback() {
    // State: the core repository's pull-request fixture is missing.
    fixtureFolder.resolve("pull-requests/$coreRepo.json").delete()
    val output = runChangelog("v1.2.0", "v1.0.1", expectSuccess = false)

    // Expected: the run fails from its fixture and never requests or clones a remote resource.
    check("Request https://" !in output && "Cloning https://" !in output)
}

// Test framework

val scriptFile = System.getProperty("sun.java.command")
    .split(" ")
    .first { it.endsWith(".kts") }
    .let(::File)
    .canonicalFile
val changelogScript = scriptFile.parentFile.resolve("changelog.main.kts")
val fixtureFolder = Files.createTempDirectory(scriptFile.parentFile.toPath(), "test-fixtures-").toFile()
val coreRepo = "JetBrains/compose-multiplatform-core"
val composeRepo = "JetBrains/compose-multiplatform"
val changelogFile = fixtureFolder.resolve("CHANGELOG.md")
val versionsFile = fixtureFolder.resolve("VERSIONS.md")

fun section(heading: String): String = versionsFile.readText()
    .substringAfter("# $heading\n")
    .substringBefore("\n# ")

fun runGit(folder: File, vararg arguments: String): String {
    val process = ProcessBuilder(listOf("git") + arguments)
        .directory(folder)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    check(process.waitFor() == 0) { "Git command failed: ${arguments.joinToString(" ")}\n$output" }
    return output.trim()
}

fun createRepository(repo: String): Map<String, String> {
    val folder = fixtureFolder.resolve("repositories/$repo").apply { mkdirs() }
    runGit(folder, "init")
    runGit(folder, "config", "user.name", "Changelog test")
    runGit(folder, "config", "user.email", "changelog-test@example.com")
    folder.resolve("history.txt").writeText("initial\n")
    runGit(folder, "add", ".")
    runGit(folder, "commit", "-m", "initial release")

    val commits = mutableMapOf<String, String>()
    fun release(tag: String): String {
        folder.resolve("history.txt").appendText("$tag\n")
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

fun jsonString(value: String) = "\"" + value
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n") + "\""

fun writePullRequests(repo: String, commits: Map<String, String>, firstNumber: Int) {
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

fun writeVersions(commit: String, compose: String, navigation: String, composeRedirect: String, navigationRedirect: String) {
    val versionsFolder = fixtureFolder.resolve("versions/$commit")
    versionsFolder.resolve(".teamcity/compose/Library.kt").apply {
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
    versionsFolder.resolve("redirectversions.toml").writeText(
        """
            "androidx.compose" = "$composeRedirect"
            "androidx.navigation" = "$navigationRedirect"
        """.trimIndent()
    )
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

try {
    val coreCommits = createRepository(coreRepo)
    val composeCommits = createRepository(composeRepo)
    writePullRequests(coreRepo, coreCommits, 101)
    writePullRequests(composeRepo, composeCommits, 201)

    writeVersions("v1.0.0", "1.0.0", "1.9.0", "1.0.0", "1.9.0")
    writeVersions("v1.1.0-alpha01", "1.1.0-alpha01", "2.0.0", "1.1.0-alpha01", "2.0.0")
    writeVersions("v1.2.0", "1.2.0", "2.2.0-alpha01", "1.2.0", "2.2.0-alpha01")
    writeVersions("v1.0.1", "1.0.1", "2.1.0", "1.0.1", "2.1.0")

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
    testPrereleaseUpdatesLatestOnly()
    testNewerStableUpdatesBothSections()
    testOlderStableHotfixAdvancesStableWithoutReplacingLatest()
    testRerunningReleaseIsIdempotent()
    testMissingFixtureFailsWithoutNetworkFallback()
    println("Changelog tests passed")
} finally {
    fixtureFolder.deleteRecursively()
}