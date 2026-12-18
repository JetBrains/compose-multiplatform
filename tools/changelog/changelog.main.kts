/**
 * Script for creating a changelog. Call:
 * ```
 * kotlin changelog.main.kts v1.7.0+dev555
 * ```
 * or:
 * ```
 * kotlin changelog.main.kts v1.7.0..v1.7.1+dev555
 * ```
 * where:
 * v1.7.0+dev555 - the tag/branch of the version. The previous version will be read from CHANGELOG.md
 * v1.7.0..v1.7.1+dev555 - the range of tag/branches for the changelog
 *
 * It modifies CHANGELOG.md and adds new changes between the last version in CHANGELOG.md and the specified version.
 * It also updates the Stable and Latest sections in VERSIONS.md.
 * Pass --testFolder=folder to read fixtures from and write generated files to that folder.
 *
 * Changelog entries are generated from reading Release Notes in GitHub PR's.
 *
 * ## Checking PR description in a file
 * Not supposed to be called manually, used by GitHub workflow:
 * https://github.com/JetBrains/compose-multiplatform/blob/master/tools/changelog/check-release-notes-github-action/action.yml)
 * ```
 * kotlin changelog.main.kts action=checkPr prDescription.txt
 * ```
 * Run the offline changelog tests with `kotlin changelog.test.main.kts`.
 *
 * compose-multiplatform - name of the GitHub repo
 * 5202 - PR number
 *
 * ## How to run Kotlin scripts
 * Option 1 - via Command line
 * 1. Download https://github.com/JetBrains/kotlin/releases/tag/v1.9.22 and add `bin` to PATH
 *
 * Option 2 - via IntelliJ:
 * 1. Right click on the script
 * 2. More Run/Debug
 * 3. Modify Run Configuration...
 * 4. Add Program arguments
 * 5. Clear all "Before launch" tasks (you can edit the system-wide template as well)
 * 6. OK
 */

@file:Repository("https://cache-redirector.jetbrains.com/maven-central")
@file:DependsOn("com.google.code.gson:gson:2.10.1")

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.File
import java.io.IOException
import java.lang.ProcessBuilder.Redirect
import java.lang.System.err
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.*
import kotlin.system.exitProcess

val scriptDir = getScriptPathFromArgs().parentFile

val projectDir = scriptDir.parentFile.parentFile
val testFolder = args.firstOrNull { it.startsWith("--testFolder=") }
    ?.substringAfter("=")
    ?.let(::File)
val changelogFile = testFolder?.resolve("CHANGELOG.md") ?: projectDir.resolve("CHANGELOG.md")
val versionsFile = testFolder?.resolve("VERSIONS.md") ?: projectDir.resolve("VERSIONS.md")
val prFormatFile = scriptDir.resolve("PR_FORMAT.md")
val prFormatLink = "https://github.com/JetBrains/compose-multiplatform/blob/master/tools/changelog/PR_FORMAT.md"
val youTrackLinkRegex = Regex("""\byoutrack\.jetbrains\.com(?![a-z0-9.-])""", RegexOption.IGNORE_CASE)
private val semanticVersionRegex = Regex("^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?$")

val argsKeyless = args
    .filter { !it.contains("=") }

val argsKeyToValue = args
    .filter { it.contains("=") }
    .associate { it.substringBefore("=") to it.substringAfter("=") }

val token = argsKeyToValue["token"]

val libraryKtPath = ".teamcity/src/compose/Library.kt"

// Parse sections from [PR_FORMAT.md]
fun parseSections(title: String) = prFormatFile
    .readText()
    .substringAfter(title)
    .substringAfter("```")
    .substringBefore("```")
    .split("\n")
    .map { it.trim().removePrefix("-").substringBefore("#").substringBefore("\n").trim() }
    .filter { it.isNotEmpty() }

val standardSections = parseSections("### Sections")
val standardSubsections = parseSections("### Subsections")

/**
 * A row of the `### Libraries` table in CHANGELOG.md
 */
data class LibraryRow(
    /** The first column, for example `Runtime` */
    val title: String,
    /** Maven coordinates without a version, for example `org.jetbrains.compose.runtime:runtime*` */
    val coordinates: String,
    /**
     * The name in the `Library` enum of [libraryKtPath]
     */
    val libraryKey: String?,
    /** The key in redirectversions.toml, without the `androidx.` prefix */
    val redirectKey: String,
    /** The page in https://developer.android.com/jetpack/androidx/releases/ */
    val jetpackPage: String,
    /** The link text before the Jetpack version */
    val jetpackTitle: String = title,
)

/**
 * The content of the `### Libraries` table, in the order the rows are shown
 */
val libraryRows = listOf(
    LibraryRow("Runtime", "org.jetbrains.compose.runtime:runtime*", "COMPOSE", "compose", "compose-runtime"),
    LibraryRow("UI", "org.jetbrains.compose.ui:ui*", "COMPOSE", "compose", "compose-ui"),
    LibraryRow("Foundation", "org.jetbrains.compose.foundation:foundation*", "COMPOSE", "compose", "compose-foundation"),
    LibraryRow("Material", "org.jetbrains.compose.material:material*", "COMPOSE", "compose", "compose-material"),
    LibraryRow("Material3", "org.jetbrains.compose.material3:material3*", "COMPOSE_MATERIAL3", "compose.material3", "compose-material3"),
    LibraryRow("Material3 Adaptive", "org.jetbrains.compose.material3.adaptive:adaptive*", "COMPOSE_MATERIAL3_ADAPTIVE", "compose.material3.adaptive", "compose-material3-adaptive"),
    LibraryRow("Lifecycle", "org.jetbrains.androidx.lifecycle:lifecycle-*", "LIFECYCLE", "lifecycle", "lifecycle"),
    LibraryRow("Navigation", "org.jetbrains.androidx.navigation:navigation-*", "NAVIGATION", "navigation", "navigation"),
    LibraryRow("Navigation3", "org.jetbrains.androidx.navigation3:navigation3-*", "NAVIGATION_3", "navigation3", "navigation3"),
    LibraryRow("Navigation Event", "org.jetbrains.androidx.navigationevent:navigationevent-compose", "NAVIGATION_EVENT", "navigationevent", "navigationevent"),
    LibraryRow("Savedstate", "org.jetbrains.androidx.savedstate:savedstate*", "SAVEDSTATE", "savedstate", "savedstate"),
    LibraryRow("WindowManager Core", "org.jetbrains.androidx.window:window-core", null, "window", "window", jetpackTitle = "WindowManager"),
)

println()

when (argsKeyToValue["action"]) {
    "checkPr" -> checkPr()
    else -> generateChangelog()
}

fun generateChangelog() {
    if (token == null) {
        println("To increase the rate limit, specify token (https://github.com/settings/tokens), adding token=yourtoken in the end\n")
    }

    val commitsArg = argsKeyless.getOrNull(0) ?: "HEAD"

    var previousVersionCommitArg: String?
    var versionCommitArg: String
    if (commitsArg.contains("..")) {
        previousVersionCommitArg = commitsArg.substringBefore("..")
        versionCommitArg = commitsArg.substringAfter("..")
    } else {
        previousVersionCommitArg = null
        versionCommitArg = commitsArg
    }

    val versionCommit = versionCommitArg

    val androidxLibToPreviousVersion = previousVersionCommitArg?.let(::androidxLibToVersion)
    val androidxLibToVersion = androidxLibToVersion(versionCommit)
    val androidxLibToRedirectionVersion = androidxLibToRedirectionVersion(versionCommit)

    fun formatAndroidxLibPreviousVersion(libName: String) =
        androidxLibToPreviousVersion?.get(libName) ?: "PLACEHOLDER".also {
            println("Can't find $libName previous version. Using PLACEHOLDER")
        }

    val versionCompose = androidxLibToVersion["COMPOSE"]
        ?: error("Can't find the COMPOSE version in $libraryKtPath for $versionCommit")

    val versionName = versionCompose

    val currentChangelog = changelogFile.readText()
    val previousChangelog =
        if (currentChangelog.startsWith("# $versionName ")) {
            val nextChangelogIndex = currentChangelog.indexOf("\n# ")
            currentChangelog.substring(nextChangelogIndex).removePrefix("\n")
        } else {
            currentChangelog
        }

    var previousVersionCommit: String
    var previousVersion: String
    if (previousVersionCommitArg != null) {
        previousVersionCommit = previousVersionCommitArg!!
        previousVersion = formatAndroidxLibPreviousVersion("COMPOSE")
    } else {
        val previousVersionInChangelog = previousChangelog.substringAfter("# ").substringBefore(" (")
        previousVersionCommit = "v$previousVersionInChangelog"
        previousVersion = previousVersionInChangelog
    }

    /**
     * Format a row of the `### Released libraries` table from the current release's publishing versions.
     */
    fun formatLibraryRow(row: LibraryRow): String? {
        val libraryKey = row.libraryKey ?: return null
        val version = androidxLibToVersion[libraryKey] ?: return null
        val redirectVersion = androidxLibToRedirectionVersion[row.redirectKey]
            ?: error("Can't find redirection version for '${row.title}' in $versionCommit")

        val jetpackLink = "https://developer.android.com/jetpack/androidx/releases/${row.jetpackPage}#$redirectVersion"
        return formatLibraryTableRow(row, version, redirectVersion, jetpackLink)
    }

    fun getChangelog(firstCommit: String, lastCommit: String, firstVersion: String, lastVersion: String): String {
        val isPrerelease = lastVersion.contains("-")

        val entries = entriesForRepo("JetBrains/compose-multiplatform-core", firstCommit, lastCommit) +
                entriesForRepo("JetBrains/compose-multiplatform", firstCommit, lastCommit)

        return buildString {
            appendLine("# $lastVersion (${currentChangelogDate()})")

            appendLine()
            appendLine("_Changes since ${firstVersion}_")
            appendLine()

            entries
                .filter { isPrerelease || !it.isPrerelease }
                .sortedBy { it.sectionOrder() }
                .groupBy { it.sectionName() }
                .forEach { (section, sectionEntries) ->
                    appendLine("## $section")
                    appendLine()

                    sectionEntries
                        .sortedBy { it.subsectionOrder() }
                        .groupBy { it.subsectionName() }
                        .forEach { (subsection, subsectionEntries) ->
                            appendLine("### $subsection")
                            appendLine()
                            subsectionEntries.forEach {
                                appendLine(it.run { "- $title [#$prNumber]($link)" })
                                if (it.details != null) {
                                    if (!it.details.startsWith("-")) {
                                        appendLine()
                                    }
                                    appendLine(it.details.prependIndent("  "))
                                }
                            }
                            appendLine()
                        }
                }

            appendLine("## Components")
            appendLine()
            appendLine("### Gradle plugin")
            appendLine()
            appendLine("`org.jetbrains.compose` version `$versionCompose`")
            appendLine()
            appendLine("### Released libraries")
            appendLine()
            appendLine("> [!NOTE]")
            appendLine("> See all libraries in [VERSIONS.md](https://github.com/JetBrains/compose-multiplatform/blob/master/VERSIONS.md)")
            appendLine()
            appendLine("| Library group | Coordinates | Based on Jetpack |")
            appendLine("|---------------|-------------|------------------|")
            libraryRows.forEach { row -> formatLibraryRow(row)?.let { appendLine(it) } }
            appendLine()
            appendLine("---")
            appendLine()

            val nonstandardSectionEntries = entries
                .filter {
                    it.section != null && it.subsection != null
                            && it.section !in standardSections && it.subsection !in standardSubsections
                }

            if (nonstandardSectionEntries.isNotEmpty()) {
                println()
                println("WARNING! Changelog contains nonstandard sections. Please change them to the standard ones, or enhance the list in the PR template.")

                for (entry in nonstandardSectionEntries) {
                    println("${entry.section} - ${entry.subsection} in ${entry.link}")
                }
            }
        }
    }

    println()
    println("Generating changelog between $previousVersion and $versionName")

    val newChangelog = getChangelog(previousVersionCommit, versionCommit, previousVersion, versionName)

    changelogFile.writeText(
        newChangelog + previousChangelog
    )
    versionsFile.writeText(
        generateVersionsMarkdown(
            newChangelog,
            versionsFile.takeIf { it.exists() }?.readText().orEmpty(),
            previousChangelog
        )
    )

    println()
    println("CHANGELOG.md and VERSIONS.md changed")
}

fun checkPr() {
    val filePath = argsKeyless.getOrNull(0) ?: error("Please specify a file that contains PR description as the first argument")

    val body = File(filePath).readText()
    val releaseNotes = extractReleaseNotes(body, 0, "https://github.com/JetBrains/compose-multiplatform/pull/0")

    val nonstandardSections = releaseNotes?.entries
        .orEmpty()
        .filter { it.section !in standardSections || it.subsection !in standardSubsections }
        .map { "${it.section} - ${it.subsection}" }
        .toSet()

    println()

    when {
        releaseNotes is ReleaseNotes.Specified && releaseNotes.hasYouTrackLinks -> {
            err.println("""
                "## Release Notes" must not contain links to youtrack.jetbrains.com
                Move the link to the PR description outside "## Release Notes"

                See the format in $prFormatLink
            """.trimIndent())
            exitProcess(1)
        }
        releaseNotes is ReleaseNotes.Specified && releaseNotes.entries.isEmpty() -> {
            err.println("""
                "## Release Notes" doesn't contain any items, or "### Section - Subsection" isn't specified

                See the format in $prFormatLink
            """.trimIndent())
            exitProcess(1)
        }
        releaseNotes is ReleaseNotes.Specified && nonstandardSections.isNotEmpty() -> {
            err.println("""
                "## Release Notes" contains nonstandard "Section - Subsection" pairs:
                ${nonstandardSections.joinToString(", ")}

                Allowed sections: ${standardSections.joinToString(", ")}
                Allowed subsections: ${standardSubsections.joinToString(", ")}

                See the full format in $prFormatLink
            """.trimIndent())
            exitProcess(1)
        }
        releaseNotes == null -> {
            err.println("""
                "## Release Notes" section is missing in the PR description

                See the format in $prFormatLink
            """.trimIndent())
            exitProcess(1)
        }
        else -> {
            println("\"## Release Notes\" are correct")
        }
    }
}

/**
 * September 2024
 */
fun currentChangelogDate() = LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))

fun GitHubPullEntry.extractReleaseNotes() = extractReleaseNotes(body, number, htmlUrl)

fun GitHubPullEntry.unknownChangelogEntries() =
    listOf(ChangelogEntry("- $title", null, null, null, number, htmlUrl, false))

/**
 * Extract by format [PR_FORMAT.md]
 */
fun extractReleaseNotes(body: String?, prNumber: Int, prLink: String): ReleaseNotes? {
    fun String?.substringBetween(begin: String, end: String): String? {
        val after = this?.substringAfter(begin, "")?.ifBlank { null }
        return after?.substringBefore(end, "")?.ifBlank { null } ?: after
    }

    // extract body inside "# Release Notes"
    val relNoteBody = body
            ?.replace("# Release notes", "# Release Notes", ignoreCase = true)
            ?.replace("#Release notes", "# Release Notes", ignoreCase = true)
            ?.replace("# RelNote", "# Release Notes", ignoreCase = true)
            ?.run {
                substringBetween("# Release Notes", "\n# ")
                    ?: substringBetween("## Release Notes", "\n## ")
                    ?: substringBetween("### Release Notes", "\n### ")
                    ?: substringBetween("## Release Notes", "\n# ")
                    ?: substringBetween("### Release Notes", "\n## ")
                    ?: substringBetween("### Release Notes", "\n# ")
            }
            ?.trim()

    if (relNoteBody == null) return null
    if (relNoteBody.trim().lowercase() == "n/a") return ReleaseNotes.NA

    // Check if the release notes contain only GitHub PR links
    val pullRequests = relNoteBody
        .split("\n")
        .map { it.trim() }
        .mapNotNull(PullRequestLink::parseOrNull)

    if (pullRequests.isNotEmpty()) return ReleaseNotes.CherryPicks(pullRequests)

    /**
     * Parses bodies like:
     * ```
     * ### Highlights - iOS
     * - Describe change 1
     * details (multiline)
     *
     * - Describe change 2
     *   details (multiline)
     * ```
     */
    fun parseChangelogEntries(sectionBody: StringList): List<ChangelogEntry> {
        val s = sectionBody.first().trimStart { it == '#' || it.isWhitespace() }
        val section = s.substringBefore("-", "").trim()
            .normalizeSectionName().ifEmpty { return emptyList() }
        val subsection = s.substringAfter("-", "").trim()
            .normalizeSubsectionName().ifEmpty { return emptyList() }

        return sectionBody
            .drop(1)
            .split { it.startsWith("-") }
            .mapNotNull { entryBody ->
                val title = entryBody.first().trim().removePrefix("-").removeSuffix(".").trim()
                if (title.isEmpty()) return@mapNotNull null
                val details = entryBody.drop(1)
                    .dropWhile { it.isBlank() }
                    .dropLastWhile { it.isBlank() }
                    .joinToString("\n")
                    .trimIndent()
                    .ifBlank { null }
                val isPrerelease = title.contains("(prerelease fix)")
                ChangelogEntry(title, details, section, subsection, prNumber, prLink, isPrerelease)
            }
    }

    return ReleaseNotes.Specified(
        entries = relNoteBody
            .split("\n")
            .split { it.trim().startsWith("#") }
            .flatMap(::parseChangelogEntries),
        hasYouTrackLinks = youTrackLinkRegex.containsMatchIn(relNoteBody)
    )
}

/**
 * @param repo Example:
 *        JetBrains/compose-multiplatform-core
 */
fun entriesForRepo(repo: String, firstCommit: String, lastCommit: String): List<ChangelogEntry> {
    val pulls = if (testFolder != null) {
        Gson().fromJson(testFolder.resolve("pull-requests/$repo.json").readText(), Array<GitHubPullEntry>::class.java).toList()
    } else {
        (1..10).flatMap {
            requestJson<Array<GitHubPullEntry>>("https://api.github.com/repos/$repo/pulls?state=closed&per_page=100&page=$it").toList()
        }
    }

    val shaToPull = pulls.associateBy { it.mergeCommitSha }
    val numberToPull = pulls.associateBy { it.number }
    val pullToReleaseNotes = Cache(GitHubPullEntry::extractReleaseNotes)

    // if GitHubPullEntry is a cherry-picks PR (contains a list of links to other PRs), replace it by the original PRs
    fun List<GitHubPullEntry>.replaceCherryPicks(): List<GitHubPullEntry> = flatMap { pullRequest ->
        val releaseNotes = pullToReleaseNotes[pullRequest]
        if (releaseNotes is ReleaseNotes.CherryPicks) {
            releaseNotes.pullRequests
                .filter { it.repo.equals(repo, ignoreCase = true) }
                .mapNotNull { numberToPull[it.number] }
        } else {
            listOf(pullRequest)
        }
    }

    val repoFolder = githubClone(repo)

    // Commits that exist in [firstCommit] and not identified as cherry-picks by `git log`
    // We'll try to exclude them via manual links to cherry-picks
    val cherryPickedPrsInFirstCommit = gitLogShas(repoFolder, firstCommit, lastCommit, "--cherry-pick --left-only")
        .mapNotNull(shaToPull::get)
        .replaceCherryPicks()

    // Exclude the same entries for partial cherry-picked PRs (example https://github.com/JetBrains/compose-multiplatform-core/pull/2096)
    val cherryPickedIdsInFirstCommit = cherryPickedPrsInFirstCommit
        .flatMap {
            pullToReleaseNotes[it]?.entries.orEmpty()
        }
        .mapTo(mutableSetOf()) {
            it.id
        }

    return gitLogShas(repoFolder, firstCommit, lastCommit, "--cherry-pick --right-only")
        .reversed() // older changes are at the bottom
        .mapNotNull(shaToPull::get)
        .replaceCherryPicks()
        .minus(cherryPickedPrsInFirstCommit)
        .distinctBy { it.number }
        .flatMap {
            pullToReleaseNotes[it]?.entries ?: it.unknownChangelogEntries()
        }
        .filterNot { it.id in cherryPickedIdsInFirstCommit }
}

/**
 * Extract redirection versions from core repo, file redirectversions.toml
 *
 * Example
 * https://raw.githubusercontent.com/JetBrains/compose-multiplatform-core/refs/heads/jb-main/redirectversions.toml
 * "androidx.graphics" = "1.0.1"
 */
fun androidxLibToRedirectionVersion(commit: String): Map<String, String> {
    val redirectVersions = if (testFolder != null) {
        testFolder.resolve("versions/$commit/redirectversions.toml").readText()
    } else {
        githubContentOf("JetBrains/compose-multiplatform-core", "redirectversions.toml", commit)
    }
    val regex = Regex("\"androidx\\.(.+?)\"\\s*=\\s*\"(.+?)\"")
    return regex.findAll(redirectVersions).associate { result ->
        result.groupValues[1].trim() to result.groupValues[2].trim()
    }
}

/**
 * Extract versions of the libraries that are published in [commit] from CI config, file [libraryKtPath]
 * Libraries from `excludedLibraries` are absent in the result
 *
 * Example
 * https://github.com/JetBrains/compose-multiplatform/blob/master/.teamcity/src/compose/Library.kt
 * Library.CORE_BUNDLE -> "1.1.0-alpha01"
 */
fun androidxLibToVersion(commit: String): Map<String, String> {
    val libraryKt = readLibraryKt(commit)
    check(libraryKt.isNotBlank()) {
        "$libraryKtPath in compose-multiplatform for $commit is empty"
    }

    val publishingVersions = libraryKt
        .substringAfter("val Library.publishingVersion", "")
        .substringAfter("{", "")
        .substringBefore("\n}")
    check(publishingVersions.isNotBlank()) {
        "Can't find `Library.publishingVersion` in $libraryKtPath for $commit. Probably the format is changed"
    }

    val excluded = excludedLibraries(libraryKt, commit)
    return Regex("Library\\.(\\w+)\\s*->\\s*\"(.+?)\"")
        .findAll(publishingVersions)
        .associate { it.groupValues[1] to it.groupValues[2].trim() }
        .filterKeys { it !in excluded }
}

/**
 * Names of the libraries that aren't published in [commit] - `excludedLibraries` in [libraryKtPath]
 */
fun excludedLibraries(libraryKt: String, commit: String): Set<String> {
    check(libraryKt.contains("excludedLibraries")) {
        "Can't find `excludedLibraries` in $libraryKtPath for $commit. Probably the format is changed"
    }
    val excluded = libraryKt.substringAfter("excludedLibraries").substringAfter("setOf(").substringBefore(")")
    return Regex("Library\\.(\\w+)").findAll(excluded).mapTo(mutableSetOf()) { it.groupValues[1] }
}

/**
 * A published library version and its corresponding Jetpack version in the version index.
 */
data class PublishedLibrary(
    val version: String,
    val redirectVersion: String,
)

/**
 * Read library rows from the changelog or version index when updating `VERSIONS.md`, retaining
 * the highest eligible version per library. The release notes are generated from publishing versions.
 *
 * A parsed line looks like:
 * ```
 * | Runtime | `org.jetbrains.compose.runtime:runtime*:1.12.0-beta03` | [Runtime 1.12.0-beta02](https://developer.android.com/jetpack/androidx/releases/compose-runtime#1.12.0-beta02) |
 * ```
 */
fun parsePublishedLibraries(changelog: String, stableOnly: Boolean = false): Map<String, PublishedLibrary> {
    val versionRegex = Regex("`[^`]*:([^:`]+)`")
    val redirectVersionRegex = Regex("#([^)#]+)\\)")
    val result = mutableMapOf<String, PublishedLibrary>()

    for (line in changelog.lineSequence()) {
        if (!line.startsWith("| ")) continue
        val title = line.removePrefix("|").substringBefore("|").trim()
        val version = versionRegex.find(line)?.groupValues?.get(1) ?: continue
        if (stableOnly && version.contains("-")) continue
        val redirectVersion = redirectVersionRegex.find(line)?.groupValues?.get(1) ?: continue
        val previous = result[title]
        if (previous == null || compareVersions(version, previous.version) > 0) {
            result[title] = PublishedLibrary(version, redirectVersion)
        }
    }

    return result
}

fun formatLibraryTableRow(row: LibraryRow, version: String, redirectVersion: String, jetpackLink: String): String =
    "| ${row.title} | `${row.coordinates}:$version` | [${row.jetpackTitle} $redirectVersion]($jetpackLink) |"

data class VersionIndex(
    val pluginVersion: String? = null,
    val libraries: Map<String, PublishedLibrary> = emptyMap(),
)

fun versionsSection(markdown: String, heading: String): String? {
    val sectionStart = markdown.indexOf("# $heading\n")
    if (sectionStart < 0) return null
    val contentStart = sectionStart + "# $heading\n".length
    val nextSectionStart = Regex("(?m)^# ").find(markdown, contentStart)?.range?.first ?: markdown.length
    return markdown.substring(contentStart, nextSectionStart)
}

fun parseVersionIndex(markdown: String, stableOnly: Boolean = false): VersionIndex {
    val pluginVersion = Regex("`org\\.jetbrains\\.compose` version `([^`]+)`")
        .findAll(markdown)
        .map { it.groupValues[1] }
        .filter { !stableOnly || !it.contains("-") }
        .maxWithOrNull { first, second -> compareVersions(first, second) }
    return VersionIndex(pluginVersion, parsePublishedLibraries(markdown, stableOnly))
}

fun newerVersionIndex(base: VersionIndex, update: VersionIndex): VersionIndex {
    val pluginVersion = when {
        base.pluginVersion == null -> update.pluginVersion
        update.pluginVersion == null || compareVersions(update.pluginVersion, base.pluginVersion) <= 0 -> base.pluginVersion
        else -> update.pluginVersion
    }
    val libraries = base.libraries.toMutableMap()
    for ((title, published) in update.libraries) {
        val previous = libraries[title]
        if (previous == null || compareVersions(published.version, previous.version) > 0) {
            libraries[title] = published
        }
    }
    return VersionIndex(pluginVersion, libraries)
}

fun generateVersionsMarkdown(release: String, existingVersions: String, historicalChangelog: String): String {
    val historicalLatest = parseVersionIndex(historicalChangelog)
    val historicalStable = parseVersionIndex(historicalChangelog, stableOnly = true)
    val existingStable = versionsSection(existingVersions, "Stable")?.let(::parseVersionIndex)
    val existingLatest = versionsSection(existingVersions, "Latest")?.let(::parseVersionIndex)

    var stable = existingStable ?: historicalStable
    var latest = existingLatest ?: historicalLatest
    val current = parseVersionIndex(release)
    latest = newerVersionIndex(latest, current)
    val currentStable = current.copy(
        pluginVersion = current.pluginVersion?.takeUnless { it.contains("-") },
        libraries = current.libraries.filterValues { !it.version.contains("-") }
    )
    stable = newerVersionIndex(stable, currentStable)

    return buildString {
        fun appendIndex(heading: String, index: VersionIndex) {
            if (isNotEmpty()) appendLine()
            appendLine("# $heading")
            appendLine()
            index.pluginVersion?.let { appendLine("`org.jetbrains.compose` version `$it`") }
            appendLine()
            appendLine("| Library group | Coordinates | Based on Jetpack |")
            appendLine("|---------------|-------------|------------------|")
            libraryRows.forEach { row ->
                val published = index.libraries[row.title] ?: return@forEach
                val jetpackLink = "https://developer.android.com/jetpack/androidx/releases/${row.jetpackPage}#${published.redirectVersion}"
                appendLine(formatLibraryTableRow(row, published.version, published.redirectVersion, jetpackLink))
            }
        }

        appendIndex("Stable", stable)
        appendIndex("Latest", latest)
    }
}

fun compareVersions(first: String, second: String): Int {
    fun parse(version: String): MatchResult = semanticVersionRegex.matchEntire(version)
        ?: error("Invalid semantic version: $version")

    val firstParts = parse(first)
    val secondParts = parse(second)
    for (index in 1..3) {
        val firstPart = firstParts.groups[index]?.value?.toBigIntegerOrNull() ?: java.math.BigInteger.ZERO
        val secondPart = secondParts.groups[index]?.value?.toBigIntegerOrNull() ?: java.math.BigInteger.ZERO
        val coreResult = firstPart.compareTo(secondPart)
        if (coreResult != 0) return coreResult
    }

    val firstPreRelease = firstParts.groups[4]?.value?.split('.')
    val secondPreRelease = secondParts.groups[4]?.value?.split('.')
    if (firstPreRelease == null) return if (secondPreRelease == null) 0 else 1
    if (secondPreRelease == null) return -1

    for (index in 0 until minOf(firstPreRelease.size, secondPreRelease.size)) {
        val firstIdentifier = firstPreRelease[index]
        val secondIdentifier = secondPreRelease[index]
        val firstNumeric = firstIdentifier.toBigIntegerOrNull()
        val secondNumeric = secondIdentifier.toBigIntegerOrNull()
        val result = when {
            firstNumeric != null && secondNumeric != null -> firstNumeric.compareTo(secondNumeric)
            firstNumeric != null -> -1
            secondNumeric != null -> 1
            else -> firstIdentifier.compareTo(secondIdentifier)
        }
        if (result != 0) return result
    }
    return firstPreRelease.size.compareTo(secondPreRelease.size)
}

fun githubContentOf(repo: String, path: String, commit: String): String {
    val commitEncoded = URLEncoder.encode(commit, UTF_8)
    return requestPlain("https://raw.githubusercontent.com/$repo/$commitEncoded/$path")
}

fun readLibraryKt(commit: String): String {
    val repository = if (testFolder != null) {
        testFolder.resolve("repositories/JetBrains/compose-multiplatform").toURI().toString()
    } else {
        "https://github.com/JetBrains/compose-multiplatform.git"
    }
    val checkout = Files.createTempDirectory(scriptDir.toPath(), "compose-teamcity-").toFile()
    try {
        runGit(checkout, "init")
        runGit(checkout, "remote", "add", "origin", repository)
        runGit(checkout, "config", "remote.origin.promisor", "true")
        runGit(checkout, "config", "remote.origin.partialclonefilter", "blob:none")
        runGit(checkout, "fetch", "--depth=1", "--filter=blob:none", "--no-tags", "origin", commit)
        runGit(checkout, "sparse-checkout", "init", "--cone")
        runGit(checkout, "sparse-checkout", "set", ".teamcity")
        runGit(checkout, "checkout", "--detach", "FETCH_HEAD")
        return checkout.resolve(libraryKtPath).readText()
    } catch (e: Exception) {
        throw IllegalStateException("Can't read $libraryKtPath from $repository for $commit", e)
    } finally {
        checkout.deleteRecursively()
    }
}

fun runGit(directory: File, vararg arguments: String): String {
    val process = ProcessBuilder(listOf("git") + arguments)
        .directory(directory)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    check(process.waitFor() == 0) { "Git command failed: ${arguments.joinToString(" ")}\n$output" }
    return output.trim()
}

/**
 * Return a list of shas between [firstCommit] and [lastCommit] in [folder]
 */
fun gitLogShas(folder: File, firstCommit: String, lastCommit: String, additionalArgs: String): List<String> {
    val absolutePath = folder.absolutePath
    val commits = pipeProcess("git -C $absolutePath log --oneline --format=%H $additionalArgs $firstCommit...$lastCommit").
            readText()
    return commits.split("\n")
}

/**
 * Clone or fetch GitHub repo into [result] folder
 */
fun githubClone(repo: String): File {
    if (testFolder != null) {
        return testFolder.resolve("repositories/$repo").also {
            check(it.exists()) { "Can't find test repository for $repo in $testFolder" }
        }
    }

    val url = "https://github.com/$repo"
    val folder = scriptDir.resolve("build/github/$repo")
    val absolutePath = folder.absolutePath
    if (!folder.exists() || folder.listFiles()?.isEmpty() == true) {
        folder.mkdirs()
        println("Cloning $url into ${folder.absolutePath}")
        pipeProcess("git clone --bare $url $absolutePath").waitAndCheck()
    } else {
        println("Fetching $url into ${folder.absolutePath}")
        pipeProcess("git -C $absolutePath fetch --force --tags").waitAndCheck()
    }
    check(folder.listFiles()?.isNotEmpty() == true) {
        "Cloning $url failed"
    }
    return folder
}

data class PullRequestLink(val repo: String, val number: Int) {
    companion object {
        fun parseOrNull(link: String): PullRequestLink? {
            val (repo, number) = Regex("https://github\\.com/(.+)/pull/(\\d+)/?")
                .matchEntire(link)
                ?.destructured
                ?: return null
            return PullRequestLink(repo, number.toInt())
        }
    }
}

sealed interface ReleaseNotes {
    val entries: List<ChangelogEntry>

    object NA: ReleaseNotes {
        override val entries: List<ChangelogEntry> get() = emptyList()
    }

    class CherryPicks(val pullRequests: List<PullRequestLink>): ReleaseNotes {
        override val entries: List<ChangelogEntry> get() = emptyList()
    }

    class Specified(
        override val entries: List<ChangelogEntry>,
        val hasYouTrackLinks: Boolean
    ): ReleaseNotes
}

/**
 * Describes a single entry in a format:
 *
 * ### section - subsection
 * ...
 * - title (single line)
 * details (line 1)
 * details (line 2)
 * ...
 */
data class ChangelogEntry(
    val title: String, /**  */
    val details: String?,
    val section: String?,
    val subsection: String?,
    val prNumber: Int,
    val link: String,
    val isPrerelease: Boolean,
) {
    /**
     * Unique entry id used for excluding cherry-picked entries
     */
    val id: UUID = UUID.nameUUIDFromBytes((section + subsection + title + details).toByteArray(Charsets.UTF_8))
}

fun ChangelogEntry.sectionOrder(): Int = section?.let(standardSections::indexOf) ?: standardSections.size
fun ChangelogEntry.subsectionOrder(): Int = subsection?.let(standardSubsections::indexOf) ?: standardSubsections.size
fun ChangelogEntry.sectionName(): String = section ?: "Unknown"
fun ChangelogEntry.subsectionName(): String = subsection ?: "Unknown"
fun String.normalizeSectionName() = standardSections.find { it.lowercase() == this.lowercase() } ?: this
fun String.normalizeSubsectionName() = standardSubsections.find { it.lowercase() == this.lowercase() } ?: this

// example https://api.github.com/repos/JetBrains/compose-multiplatform-core/pulls?state=closed
data class GitHubPullEntry(
    @SerializedName("html_url") val htmlUrl: String,
    val number: Int,
    val title: String,
    val body: String?,
    @SerializedName("merge_commit_sha") val mergeCommitSha: String?,
)

//region ========================================== UTILS =========================================
fun pipeProcess(command: String) = ProcessBuilder(command.split(" "))
    .redirectOutput(Redirect.PIPE)
    .redirectError(Redirect.PIPE)
    .start()!!

fun Process.waitAndCheck() {
    val exitCode = waitFor()
    if (exitCode != 0) {
        val message = errorStream.bufferedReader().use { it.readText() }
        error("Command failed with exit code $exitCode:\n$message")
    }
}

fun Process.readText(): String = inputStream.bufferedReader().use {
    it.readText().also {
        waitAndCheck()
    }
}

inline fun <reified T> requestJson(url: String): T =
    Gson().fromJson(requestPlain(url), T::class.java)

fun requestPlain(url: String): String = exponentialRetry {
    println("Request $url")
    val connection = URL(url).openConnection()
    connection.setRequestProperty("User-Agent", "Compose-Multiplatform-Script")
    if (token != null) {
        connection.setRequestProperty("Authorization", "Bearer $token")
    }
    connection.getInputStream().use {
        it.bufferedReader().readText()
    }
}

fun <T> exponentialRetry(block: () -> T): T {
    val exception = IOException()
    val retriesMinutes = listOf(1, 5, 15, 30, 60)
    for (retriesMinute in retriesMinutes) {
        try {
            return block()
        } catch (e: IOException) {
            e.printStackTrace()
            exception.addSuppressed(e)
            println("Retry in $retriesMinute minutes")
            Thread.sleep(retriesMinute.toLong() * 60 * 1000)
        }
    }
    throw exception
}


typealias StringList = List<String>

fun StringList.split(shouldSplit: (line: String) -> Boolean): List<StringList> =
    fold(initial = mutableListOf<MutableList<String>>()) { acc, it ->
        if (acc.isEmpty() || shouldSplit(it)) {
            acc.add(mutableListOf())
        }
        acc.last().add(it)
        acc
    }

class Cache<K, V>(private val create: (K) -> V) {
    private val map = mutableMapOf<K,V>()
    operator fun get(key: K): V = map.getOrPut(key) { create(key) }
}

// Avoid using __FILE__ here since it has a caching bug
// https://youtrack.jetbrains.com/issue/KT-77524/
fun getScriptPathFromArgs(): File =
    System.getProperty("sun.java.command")
        ?.split(" ")
        ?.find { it.endsWith(".kts") }
        ?.let { File(it).canonicalFile }
        ?: error("Can't find script path from args: ${System.getProperty("sun.java.command")}")

//endregion
