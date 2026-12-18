import java.io.File
import java.nio.file.Files

// Fixtures live under testFolder: CHANGELOG.md, pull-requests/<repo>.json, repositories/<repo>, and versions/<commit>/.
val scriptFile = System.getProperty("sun.java.command")
    .split(" ")
    .first { it.endsWith(".kts") }
    .let(::File)
    .canonicalFile
val changelogScript = scriptFile.parentFile.resolve("changelog.main.kts")
val fixtureFolder = Files.createTempDirectory(scriptFile.parentFile.toPath(), "test-fixtures-").toFile()

fun runGit(folder: File, vararg arguments: String): String {
    val process = ProcessBuilder(listOf("git") + arguments)
        .directory(folder)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    check(process.waitFor() == 0) { "Git command failed: ${arguments.joinToString(" ")}\n$output" }
    return output.trim()
}

fun createRepository(repo: String): String {
    val folder = fixtureFolder.resolve("repositories/$repo").apply { mkdirs() }
    runGit(folder, "init")
    runGit(folder, "config", "user.name", "Changelog test")
    runGit(folder, "config", "user.email", "changelog-test@example.com")
    folder.resolve("history.txt").writeText("previous\n")
    runGit(folder, "add", ".")
    runGit(folder, "commit", "-m", "previous release")
    runGit(folder, "tag", "v1.0.0")
    folder.resolve("history.txt").appendText("released\n")
    runGit(folder, "add", ".")
    runGit(folder, "commit", "-m", "current release")
    val mergeCommit = runGit(folder, "rev-parse", "HEAD")
    runGit(folder, "tag", "v1.1.0")
    return mergeCommit
}

fun jsonString(value: String) = "\"" + value
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n") + "\""

fun writePullRequest(repo: String, number: Int, mergeCommit: String, title: String, change: String) {
    val pull = """
        [{
          "html_url": ${jsonString("https://github.com/$repo/pull/$number")},
          "number": $number,
          "title": ${jsonString(title)},
          "body": ${jsonString("## Release Notes\n### Features - Desktop\n- $change")},
          "merge_commit_sha": ${jsonString(mergeCommit)}
        }]
    """.trimIndent()
    fixtureFolder.resolve("pull-requests/$repo.json").apply {
        parentFile.mkdirs()
        writeText(pull)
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

fun runChangelog(expectSuccess: Boolean = true): String {
    val process = ProcessBuilder(
        "kotlin",
        changelogScript.absolutePath,
        "v1.0.0..v1.1.0",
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
    val coreRepo = "JetBrains/compose-multiplatform-core"
    val composeRepo = "JetBrains/compose-multiplatform"
    val coreCommit = createRepository(coreRepo)
    val composeCommit = createRepository(composeRepo)
    writePullRequest(coreRepo, 101, coreCommit, "Core change", "Core release feature")
    writePullRequest(composeRepo, 102, composeCommit, "Compose change", "Desktop release feature")
    writeVersions("v1.0.0", "1.0.0", "1.9.0", "1.0.0", "1.9.0")
    writeVersions("v1.1.0", "1.1.0", "2.0.0", "1.1.0", "2.0.0")
    fixtureFolder.resolve("CHANGELOG.md").writeText(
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

    runChangelog()
    val changelogFile = fixtureFolder.resolve("CHANGELOG.md")
    val release = changelogFile.readText().substringBefore("\n# 1.0.0")
    check("### Released libraries" in release)
    check("Core release feature" in release && "Desktop release feature" in release)
    check("| Runtime | `org.jetbrains.compose.runtime:runtime*:1.1.0` |" in release)
    check("| Navigation | `org.jetbrains.androidx.navigation:navigation-*:2.0.0` |" in release)
    check("| Material3 |" !in release && "| Lifecycle |" !in release && "| WindowManager Core |" !in release)

    val versionsFile = fixtureFolder.resolve("VERSIONS.md")
    val versions = versionsFile.readText()
    check("org.jetbrains.compose` version `1.1.0" in versions)
    check("runtime*:1.1.0" in versions)
    check("navigation-*:2.0.0" in versions)
    check("material3" !in versions)

    runChangelog()
    check(changelogFile.readText().lines().count { it.startsWith("# 1.1.0 ") } == 1)
    check(versionsFile.readText() == versions)

    fixtureFolder.resolve("pull-requests/$coreRepo.json").delete()
    val missingFixtureOutput = runChangelog(expectSuccess = false)
    check("Request https://" !in missingFixtureOutput && "Cloning https://" !in missingFixtureOutput)

    println("Changelog tests passed")
} finally {
    fixtureFolder.deleteRecursively()
}