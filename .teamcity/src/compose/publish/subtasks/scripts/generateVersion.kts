/**
 *  RELEASE: 1.4.0-alpha1, 1.5.0
 *
 *  DEV: 1.4.0-alpha01+dev476
 *
 *  SNAPSHOT: 1.4.0-alpha01+snapshot.branch-my-feature
 */

// See also the tests for this code in scripts/generateVersionTest.main.kts
// When the behavior is changed, don't forget to change the tests in the scripts/generateVersionTest.main.kts

fun main(args: Array<String>) {
    val newVersionParam = args.getOrNull(0) ?: error("Argument 0 should be param to which set the new version. Example version.COMPOSE")
    val newType = args.getOrNull(1)?.let(VersionType::valueOf) ?: error("Argument 1 should be type of the new version. Example RELEASE or DEV or DEVTEST")
    val defaultVersion = args.getOrNull(2) ?: error("Argument 2 should be default version to release. Example 1.4.0-alpha1")
    val buildCounter = args.getOrNull(3) ?: error("Argument 3 should be the current build counter. Example 476")
    val branch = args.getOrNull(4) ?: error("Argument 4 should be the current branch. user.name/my-feature")

    /**
     * Escape metadata according https://semver.org/#spec-item-10
     */
    fun String.escapeMetadata(): String = map {
        if (it.isLetterOrDigit() || it == '-') it else '-'
    }.joinToString("")

    /**
     * Add a branch to version metadata if it is not the main or a release/some branch
     */
    fun String.formatBranch(): String =
        replace("refs/heads/", "").replace("<default>", "default").escapeMetadata()

    val newVersion = when (newType) {
        VersionType.RELEASE -> defaultVersion
        VersionType.DEV -> "$defaultVersion+dev$buildCounter"
        VersionType.SNAPSHOT -> "$defaultVersion+snapshot.${branch.formatBranch()}"
    }

    println("##teamcity[setParameter name='$newVersionParam' value='$newVersion']")
}

// it is empty in case of running the test
if (args.isNotEmpty()) {
    main(args)
}

enum class VersionType { RELEASE, DEV, SNAPSHOT }
