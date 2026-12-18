import java.io.File
import java.nio.file.Files

// Tests

val tests = listOf(
    test("test version index compares major minor patch and suffix") {
        // State: Stable is 1.9.0; Latest has plugin 1.10.1-alpha01, Compose 1.10.0-alpha99, and Navigation 1.10.0-alpha01.
        // The release publishes plugin and Compose 1.10.1, and Navigation 1.10.0-beta01.
        prepareReleases(
            release(
                tag = "v1.9.0",
                pluginVersion = "1.9.0",
                composeVersion = "1.9.0",
                material3Version = "1.9.0",
                navigationVersion = "1.9.0",
            ),
            release(
                tag = "v1.10.1",
                pluginVersion = "1.10.1",
                composeVersion = "1.10.1",
                material3Version = "1.10.1",
                navigationVersion = "1.10.0-beta01",
            ),
        )
        createVersionsMd(
            stablePlugin = "1.9.0",
            stableCompose = "1.9.0",
            stableNavigation = "1.9.0",
            latestPlugin = "1.10.1-alpha01",
            latestCompose = "1.10.0-alpha99",
            latestNavigation = "1.10.0-alpha01",
        )
        runChangelog("v1.9.0", "v1.10.1")

        // Expected: Stable advances by minor version; Latest replaces same-core prerelease with stable,
        // advances Compose by patch, and advances Navigation by suffix.
        check(versionsFile.readText() == versionsMarkdown("1.10.1", "1.10.1", "1.9.0", "1.10.1", "1.10.1", "1.10.0-beta01"))
    },
    test("test latest adds a missing library from stable") {
        // State: Latest has no Navigation row; the current release does not publish Navigation.
        prepareReleases(
            release(
                tag = "v1.0.0",
                pluginVersion = "1.0.0",
                composeVersion = "1.0.0",
                material3Version = "1.0.0",
                navigationVersion = "2.0.0",
            ),
            release(
                tag = "v1.1.0-alpha01",
                pluginVersion = "1.1.0-alpha01",
                composeVersion = "1.1.0-alpha01",
                material3Version = "1.1.0-alpha01",
                navigationVersion = "2.0.0",
                excludedLibraries = setOf("COMPOSE_MATERIAL3", "NAVIGATION"),
            ),
        )
        createVersionsMd(
            stablePlugin = "1.0.0",
            stableCompose = "1.0.0",
            stableNavigation = "2.0.0",
            latestPlugin = "1.0.0",
            latestCompose = "1.0.0",
            latestNavigation = null,
        )
        runChangelog(previousTag = "v1.0.0", currentTag = "v1.1.0-alpha01")

        // Expected: Latest keeps its published Compose update and fills Navigation from Stable.
        check(versionsFile.readText() == versionsMarkdown("1.0.0", "1.0.0", "2.0.0", "1.1.0-alpha01", "1.1.0-alpha01", "2.0.0"))
    },
    test("test stable adds a missing library from latest only when stable") {
        // State: Stable has no Navigation row; Latest has stable Navigation 2.1.0.
        // The current release is a prerelease and does not publish Navigation.
        prepareReleases(
            release(
                tag = "v1.0.0",
                pluginVersion = "1.0.0",
                composeVersion = "1.0.0",
                material3Version = "1.0.0",
                navigationVersion = "2.0.0",
            ),
            release(
                tag = "v1.1.0-alpha01",
                pluginVersion = "1.1.0-alpha01",
                composeVersion = "1.1.0-alpha01",
                material3Version = "1.1.0-alpha01",
                navigationVersion = "2.2.0-alpha01",
                excludedLibraries = setOf("COMPOSE_MATERIAL3", "NAVIGATION"),
            ),
        )
        createVersionsMd(
            stablePlugin = "1.0.0",
            stableCompose = "1.0.0",
            stableNavigation = null,
            latestPlugin = "1.1.0-alpha01",
            latestCompose = "1.1.0-alpha01",
            latestNavigation = "2.1.0",
        )
        val stableRuntimeRow = "| Runtime | `org.jetbrains.compose.runtime:runtime*:1.0.0` | [Runtime 1.0.0](https://developer.android.com/jetpack/androidx/releases/compose-runtime#1.0.0) |\n"
        versionsFile.writeText(text = versionsFile.readText().replace(stableRuntimeRow, ""))
        runChangelog(previousTag = "v1.0.0", currentTag = "v1.1.0-alpha01")

        // Expected: Stable fills Navigation from Latest, but neither the existing Runtime prerelease nor the current prerelease fills Stable Runtime.
        val expectedVersions = versionsMarkdown("1.0.0", "1.0.0", "2.1.0", "1.1.0-alpha01", "1.1.0-alpha01", "2.1.0")
            .replace(stableRuntimeRow, "")
        check(versionsFile.readText() == expectedVersions)
    },
    test("test prerelease updates Latest and preserves existing Stable prereleases") {
        // State: Stable has prerelease plugin/Compose versions and an older Navigation prerelease.
        // COMPOSE publishes Runtime, UI, Foundation, and Material; NAVIGATION publishes the fifth row.
        // COMPOSE_MATERIAL3 has a publishing version, but is excluded from release rows.
        prepareReleases(
            release(
                tag = "v1.0.0",
                pluginVersion = "1.0.0",
                composeVersion = "1.0.0",
                material3Version = "1.0.0",
                navigationVersion = "2.0.0",
            ),
            release(
                tag = "v1.1.0-alpha01",
                pluginVersion = "1.1.0-alpha01",
                composeVersion = "1.1.0-alpha01",
                material3Version = "1.1.0-alpha01",
                navigationVersion = "2.0.0",
                excludedLibraries = setOf("COMPOSE_MATERIAL3"),
                corePullRequest = 101,
                composePullRequest = 201,
            ),
        )
        createVersionsMd(
            stablePlugin = "1.0.0-alpha01",
            stableCompose = "1.0.0-alpha01",
            stableNavigation = "1.9.0-alpha01",
            latestPlugin = "1.0.0",
            latestCompose = "1.0.0",
            latestNavigation = "2.0.0",
        )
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
        // Expected: four rows come from COMPOSE and one from NAVIGATION; the excluded Material3 row is absent.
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
        // Expected: prerelease plugin/Compose values do not replace Stable; stable Navigation advances to 2.0.0.
        check(versionsFile.readText() == versionsMarkdown("1.0.0-alpha01", "1.0.0-alpha01", "2.0.0", "1.1.0-alpha01", "1.1.0-alpha01", "2.0.0"))
    },
    test("test missing versions index is created from current release only") {
        // State: history contains stable 1.0.0; current Compose is a prerelease and Navigation is stable 2.0.0.
        // VERSIONS.md does not exist.
        prepareReleases(
            release(
                tag = "v1.0.0",
                pluginVersion = "1.0.0",
                composeVersion = "1.0.0",
                material3Version = "1.0.0",
                navigationVersion = "2.0.0",
            ),
            release(
                tag = "v1.1.0-alpha01",
                pluginVersion = "1.1.0-alpha01",
                composeVersion = "1.1.0-alpha01",
                material3Version = "1.1.0-alpha01",
                navigationVersion = "2.0.0",
            ),
        )
        runChangelog("v1.0.0", "v1.1.0-alpha01")

        // Expected: history is not imported; Stable gets current Navigation and Latest gets the current release.
        check(versionsFile.readText() == versionsMarkdown(null, null, "2.0.0", "1.1.0-alpha01", "1.1.0-alpha01", "2.0.0"))
    },
    test("test newer stable updates both sections") {
        // State: stable versions are 1.0.0/2.0.0; Latest has Compose 1.1.0-alpha01 and Navigation 2.2.0-alpha01.
        prepareReleases(
            release(
                tag = "v1.1.0-alpha01",
                pluginVersion = "1.1.0-alpha01",
                composeVersion = "1.1.0-alpha01",
                material3Version = "1.1.0-alpha01",
                navigationVersion = "2.0.0",
            ),
            release(
                tag = "v1.2.0",
                pluginVersion = "1.2.0",
                composeVersion = "1.2.0",
                material3Version = "1.2.0",
                navigationVersion = "2.2.0-alpha01",
            ),
        )
        createVersionsMd(
            stablePlugin = "1.0.0",
            stableCompose = "1.0.0",
            stableNavigation = "2.0.0",
            latestPlugin = "1.1.0-alpha01",
            latestCompose = "1.1.0-alpha01",
            latestNavigation = "2.2.0-alpha01",
        )
        runChangelog("v1.1.0-alpha01", "v1.2.0")

        // Expected: the four Compose rows advance in both sections; the Navigation prerelease stays Latest only.
        check(versionsFile.readText() == versionsMarkdown("1.2.0", "1.2.0", "2.0.0", "1.2.0", "1.2.0", "2.2.0-alpha01"))
    },
    test("test older stable hotfix advances Stable without replacing Latest") {
        // State: Latest has Compose 1.2.0 and Navigation 2.2.0-alpha01; Stable Navigation is 2.0.0.
        prepareReleases(
            release(
                tag = "v1.2.0",
                pluginVersion = "1.2.0",
                composeVersion = "1.2.0",
                material3Version = "1.2.0",
                navigationVersion = "2.2.0-alpha01",
            ),
            release(
                tag = "v1.0.1",
                pluginVersion = "1.0.1",
                composeVersion = "1.0.1",
                material3Version = "1.0.1",
                navigationVersion = "2.1.0",
            ),
        )
        createVersionsMd(
            stablePlugin = "1.2.0",
            stableCompose = "1.2.0",
            stableNavigation = "2.0.0",
            latestPlugin = "1.2.0",
            latestCompose = "1.2.0",
            latestNavigation = "2.2.0-alpha01",
        )
        runChangelog("v1.2.0", "v1.0.1")

        // Expected: Navigation advances to 2.1.0 in Stable while Latest retains the prerelease.
        check(versionsFile.readText() == versionsMarkdown("1.2.0", "1.2.0", "2.1.0", "1.2.0", "1.2.0", "2.2.0-alpha01"))
    },
    test("test rerunning a release is idempotent") {
        // State: the hotfix release has not yet been generated.
        prepareReleases(
            release(
                tag = "v1.2.0",
                pluginVersion = "1.2.0",
                composeVersion = "1.2.0",
                material3Version = "1.2.0",
                navigationVersion = "2.2.0-alpha01",
            ),
            release(
                tag = "v1.0.1",
                pluginVersion = "1.0.1",
                composeVersion = "1.0.1",
                material3Version = "1.0.1",
                navigationVersion = "2.1.0",
            ),
        )
        createVersionsMd(
            stablePlugin = "1.2.0",
            stableCompose = "1.2.0",
            stableNavigation = "2.0.0",
            latestPlugin = "1.2.0",
            latestCompose = "1.2.0",
            latestNavigation = "2.2.0-alpha01",
        )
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
        prepareReleases(
            release(
                tag = "v1.2.0",
                pluginVersion = "1.2.0",
                composeVersion = "1.2.0",
                material3Version = "1.2.0",
                navigationVersion = "2.2.0-alpha01",
            ),
            release(
                tag = "v1.0.1",
                pluginVersion = "1.0.1",
                composeVersion = "1.0.1",
                material3Version = "1.0.1",
                navigationVersion = "2.1.0",
            ),
        )
        fixtureFolder.resolve("pull-requests/$coreRepo.json").delete()
        val output = runChangelog("v1.2.0", "v1.0.1", expectSuccess = false)

        // Expected: the run fails from its fixture and never requests or clones a remote resource.
        check("Request https://" !in output && "Cloning https://" !in output)
    },
    test("test missing library config fails without working-copy fallback") {
        // State: the current release has no Library.kt fixture, but still has its redirection fixture.
        prepareReleases(
            release(
                tag = "v1.1.0-alpha01",
                pluginVersion = "1.1.0-alpha01",
                composeVersion = "1.1.0-alpha01",
                material3Version = "1.1.0-alpha01",
                navigationVersion = "2.0.0",
            ),
            release(
                tag = "v1.2.0",
                pluginVersion = "1.2.0",
                composeVersion = "1.2.0",
                material3Version = "1.2.0",
                navigationVersion = "2.2.0-alpha01",
            ),
        )
        fixtureFolder.resolve("versions/v1.2.0/$libraryKtPath").delete()
        val output = runChangelog("v1.1.0-alpha01", "v1.2.0", expectSuccess = false)

        // Expected: the missing fixture fails without requesting a remote copy or using a local config fallback.
        check("Library.kt" in output && "Request https://" !in output)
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

data class ReleaseFixture(
    val tag: String,
    val pluginVersion: String,
    val publishingVersions: Map<String, String>,
    val redirectVersions: Map<String, String>,
    val excludedLibraries: Set<String>,
    val corePullRequest: Int? = null,
    val composePullRequest: Int? = null,
)

fun release(
    tag: String,
    pluginVersion: String,
    composeVersion: String,
    material3Version: String,
    navigationVersion: String,
    composeJetpackVersion: String = composeVersion,
    material3JetpackVersion: String = material3Version,
    navigationJetpackVersion: String = navigationVersion,
    excludedLibraries: Set<String> = setOf("COMPOSE_MATERIAL3"),
    corePullRequest: Int? = null,
    composePullRequest: Int? = null,
) = ReleaseFixture(
    tag = tag,
    pluginVersion = pluginVersion,
    publishingVersions = mapOf(
        "COMPOSE" to composeVersion,
        "COMPOSE_MATERIAL3" to material3Version,
        "NAVIGATION" to navigationVersion,
    ),
    redirectVersions = mapOf(
        "compose" to composeJetpackVersion,
        "compose.material3" to material3JetpackVersion,
        "navigation" to navigationJetpackVersion,
    ),
    excludedLibraries = excludedLibraries,
    corePullRequest = corePullRequest,
    composePullRequest = composePullRequest,
)

class TestFixture {
    val fixtureFolder: File = Files.createTempDirectory(scriptFile.parentFile.toPath(), "test-fixtures-").toFile()
    val changelogFile = fixtureFolder.resolve("CHANGELOG.md")
    val versionsFile = fixtureFolder.resolve("VERSIONS.md")
    val coreRepo = "JetBrains/compose-multiplatform-core"
    private val composeRepo = "JetBrains/compose-multiplatform"
    val libraryKtPath = ".teamcity/src/compose/Library.kt"

    fun prepareReleases(vararg releases: ReleaseFixture) {
        require(releases.size >= 2)

        val coreCommits = createRepository(coreRepo, releases.toList())
        val composeCommits = createRepository(composeRepo, releases.toList(), ::writeVersions)
        val corePullRequests = releases.mapNotNull { release ->
            release.corePullRequest?.let { release.tag to it }
        }.toMap()
        val composePullRequests = releases.mapNotNull { release ->
            release.composePullRequest?.let { release.tag to it }
        }.toMap()
        writePullRequests(coreRepo, coreCommits, corePullRequests)
        writePullRequests(composeRepo, composeCommits, composePullRequests)
        writeChangelogHistory(releases.first())
    }

    fun close() {
        fixtureFolder.deleteRecursively()
    }

    fun createVersionsMd(
        stablePlugin: String?,
        stableCompose: String?,
        stableNavigation: String?,
        latestPlugin: String?,
        latestCompose: String?,
        latestNavigation: String?,
    ) {
        versionsFile.writeText(versionsMarkdown(stablePlugin, stableCompose, stableNavigation, latestPlugin, latestCompose, latestNavigation))
    }

    fun versionsMarkdown(
        stablePlugin: String?,
        stableCompose: String?,
        stableNavigation: String?,
        latestPlugin: String?,
        latestCompose: String?,
        latestNavigation: String?,
    ) = versionSection("Stable", stablePlugin, stableCompose, stableNavigation) + "\n" +
            versionSection("Latest", latestPlugin, latestCompose, latestNavigation)

    private fun versionSection(heading: String, plugin: String?, compose: String?, navigation: String?) = buildString {
        appendLine("# $heading")
        appendLine()
        plugin?.let {
            appendLine("`org.jetbrains.compose` version `$it`")
            appendLine()
        }
        if (plugin == null) appendLine()
        appendLine("| Library group | Coordinates | Based on Jetpack |")
        appendLine("|---------------|-------------|------------------|")
        compose?.let {
            appendLine("| Runtime | `org.jetbrains.compose.runtime:runtime*:$it` | [Runtime $it](https://developer.android.com/jetpack/androidx/releases/compose-runtime#$it) |")
            appendLine("| UI | `org.jetbrains.compose.ui:ui*:$it` | [UI $it](https://developer.android.com/jetpack/androidx/releases/compose-ui#$it) |")
            appendLine("| Foundation | `org.jetbrains.compose.foundation:foundation*:$it` | [Foundation $it](https://developer.android.com/jetpack/androidx/releases/compose-foundation#$it) |")
            appendLine("| Material | `org.jetbrains.compose.material:material*:$it` | [Material $it](https://developer.android.com/jetpack/androidx/releases/compose-material#$it) |")
        }
        navigation?.let {
            appendLine("| Navigation | `org.jetbrains.androidx.navigation:navigation-*:$it` | [Navigation $it](https://developer.android.com/jetpack/androidx/releases/navigation#$it) |")
        }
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

    private fun runGit(folder: File, vararg arguments: String): String {
        val process = ProcessBuilder(listOf("git") + arguments)
            .directory(folder)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { "Git command failed: ${arguments.joinToString(" ")}\n$output" }
        return output.trim()
    }

    private fun createRepository(
        repo: String,
        releases: List<ReleaseFixture>,
        writeVersion: (ReleaseFixture) -> Unit = {},
    ): Map<String, String> {
        val folder = fixtureFolder.resolve("repositories/$repo").apply { mkdirs() }
        runGit(folder, "init")
        runGit(folder, "config", "user.name", "Changelog test")
        runGit(folder, "config", "user.email", "changelog-test@example.com")
        folder.resolve("history.txt").writeText("initial\n")
        val firstRelease = releases.first()
        writeVersion(firstRelease)
        runGit(folder, "add", ".")
        runGit(folder, "commit", "-m", "initial release")

        val commits = mutableMapOf<String, String>()
        fun commitRelease(release: ReleaseFixture): String {
            folder.resolve("history.txt").appendText("${release.tag}\n")
            writeVersion(release)
            runGit(folder, "add", ".")
            runGit(folder, "commit", "-m", "${release.tag} release")
            runGit(folder, "tag", release.tag)
            return runGit(folder, "rev-parse", "HEAD").also { commits[release.tag] = it }
        }
        runGit(folder, "tag", firstRelease.tag)
        commits[firstRelease.tag] = runGit(folder, "rev-parse", "HEAD")
        releases.drop(1).forEach { commitRelease(it) }
        return commits
    }

    private fun jsonString(value: String) = "\"" + value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n") + "\""

    private fun writePullRequests(repo: String, commits: Map<String, String>, pullRequests: Map<String, Int>) {
        val pulls = pullRequests.map { (tag, number) ->
            val commit = commits.getValue(tag)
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

    private fun writeVersions(release: ReleaseFixture) {
        val versionsFolder = fixtureFolder.resolve("versions/${release.tag}")
        versionsFolder.mkdirs()
        versionsFolder.resolve(libraryKtPath).apply {
            parentFile.mkdirs()
            val publishingVersions = release.publishingVersions.entries.joinToString("\n") { (library, version) ->
                "    Library.$library -> \"$version\""
            }
            val excludedLibraries = release.excludedLibraries.joinToString(", ") { "Library.$it" }
            writeText(
                """
                    val Library.publishingVersion: String
                        get() = when (this) {
                            $publishingVersions
                        }

                    val excludedLibraries = setOf($excludedLibraries)
                """.trimIndent()
            )
        }
        versionsFolder.resolve("redirectversions.toml").writeText(
            release.redirectVersions.entries.joinToString("\n") { (library, version) ->
                "\"androidx.$library\" = \"$version\""
            }
        )
    }

    private fun writeChangelogHistory(release: ReleaseFixture) {
        val composeVersion = release.publishingVersions.getValue("COMPOSE")
        val navigationVersion = release.publishingVersions.getValue("NAVIGATION")
        val composeJetpackVersion = release.redirectVersions.getValue("compose")
        val navigationJetpackVersion = release.redirectVersions.getValue("navigation")
        changelogFile.writeText(
            """
                # ${release.tag.removePrefix("v")} (October 2024)

                ## Components

                ### Gradle plugin

                `org.jetbrains.compose` version `${release.pluginVersion}`

                ### Libraries

                | Library group | Coordinates | Based on Jetpack |
                |---------------|-------------|------------------|
                | Runtime | `org.jetbrains.compose.runtime:runtime*:$composeVersion` | [Runtime $composeJetpackVersion](https://developer.android.com/jetpack/androidx/releases/compose-runtime#$composeJetpackVersion) |
                | Navigation | `org.jetbrains.androidx.navigation:navigation-*:$navigationVersion` | [Navigation $navigationJetpackVersion](https://developer.android.com/jetpack/androidx/releases/navigation#$navigationJetpackVersion) |

                ---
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