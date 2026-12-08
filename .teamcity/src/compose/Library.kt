package compose

// TODO https://youtrack.jetbrains.com/issue/CMP-5669/Separate-publishing-of-sublibraries-Lifecycle-navigation
// TODO decouple publishingLibraries from Compose.
//  If we still keep library selection in code, not as checkboxes on CI,
//  we can write a conditional code. For example, we can conditionally disable pipeline dependencies.

// TODO remove GRAPHICS_SHAPES from Library class before creating release/1.10 branch.
//  It remained there for compatibility with CI in release/1.9
/**
 * Libraries to build and publish to Maven and other places.
 *
 * The current limitation is that it always should contain COMPOSE
 * (throws an exception if not).
 *
 * Usually changed only in a release branch, and a main branch contains all the libraries.
 */
private val excludedLibraries: Set<Library> = setOf(
    Library.COMPOSE_MATERIAL3_ADAPTIVE,
    Library.NAVIGATION
)

val publishingLibraries = Library.entries - excludedLibraries

/**
 * Material 3 version that used in `compose.material3` alias inside Gradle plugin.
 * `null` means that version from [Library.COMPOSE_MATERIAL3] will be used.
 *
 * This separation is required to publish Compose (with Gradle plugin) with a more stable version than Material 3.
 * Please note that this version is used only for publishing; the tests still use the latest version.
 */
@Suppress("RedundantNullableReturnType")
val pinnedMaterial3Version: String? = "1.9.0"

val testMaterial3Version: String?
    get() = if (Library.COMPOSE_MATERIAL3 !in publishingLibraries) {
        pinnedMaterial3Version
    } else {
        null
    }

// TODO make disabling libraries not via publishingLibraries, but via this:
//  Library.COMPOSE_MATERIAL3_ADAPTIVE -> null
//  or
//  Library.COMPOSE -> PublishingVersion("1.8.10-alpha01")
//  Library.COMPOSE_MATERIAL3_ADAPTIVE -> PublishingVersion.NotPublished
//  Otherwise versions for disabled libraries can confuse
/**
 * Still not released versions that needed to be released next.
 *
 * After releasing stable from release/:
 * 1.0.0 -> 1.0.1
 *
 * After making release/ branch, it should be incremented in the main branch:
 * 1.0.0-beta03 -> 1.0.10-alpha01
 *
 * After merging Jetpack Compose in main:
 * 1.0.10-alpha01 -> 1.1.0-alpha01
 *
 * After releasing alpha/beta/rc:
 * 1.0.0-beta03 -> 1.1.0-beta04
 *
 * Changing stability level:
 * 1.0.0-alpha05 -> 1.0.0-beta01
 * 1.0.0-beta03 -> 1.0.0-rc01
 */
val Library.publishingVersion get() = when (this) {
    Library.COMPOSE -> "1.14.0-alpha01"
    // Keep the major, minor, and tens (for, example 1.5.10) the same as in the COMPOSE version until
    // https://youtrack.jetbrains.com/issue/CMP-10450/Decouple-material3-major.minor-versioning-from-Compose-entirely is fixed
    // Don't downgrade it in case it is excluded from a release branch
    Library.COMPOSE_MATERIAL3 -> "1.14.0-alpha01"
    Library.COMPOSE_MATERIAL3_ADAPTIVE -> "1.4.0-alpha02"
    Library.NAVIGATION -> "2.10.10-alpha01"
    Library.NAVIGATION_3 -> "1.3.0-alpha01"
}

enum class Library(
    val mavenCoordinates: String, // mavenGroup:mavenArtifact (non intersecting with other libs)
    val visualFormat: String, // How to show the library in the release notes
) {
    COMPOSE(
        // intersects with the other org.jetbrains.compose.* libraries, but it helps that this version is bigger
        mavenCoordinates = "org.jetbrains.compose*:*",
        visualFormat = "org.jetbrains.compose.*:*:@version",
    ),
    COMPOSE_MATERIAL3(
        mavenCoordinates = "org.jetbrains.compose.material3:material3*",
        visualFormat = "org.jetbrains.compose.material3:material3*:@version",
    ),
    COMPOSE_MATERIAL3_ADAPTIVE(
        mavenCoordinates = "org.jetbrains.compose.material3.adaptive:*",
        visualFormat = "org.jetbrains.compose.material3.adaptive:adaptive-*:@version",
    ),
    NAVIGATION(
        mavenCoordinates = "org.jetbrains.androidx.navigation:*",
        visualFormat = "org.jetbrains.androidx.navigation:navigation-*:@version",
    ),
    NAVIGATION_3(
        mavenCoordinates = "org.jetbrains.androidx.navigation3:*",
        visualFormat = "org.jetbrains.androidx.navigation3:navigation3-*:@version",
    ),
}

/**
 * A CMP related list from https://central.sonatype.com/publishing/namespaces.
 *
 * The purpose is to split downloading by these namespaces into different bundles, as the portal doesn't
 * support uploading multiple namespaces in one bundle.
 *
 * Skiko is excluded, as it isn't maintained in this TeamCity config
 */
val registeredMavenCentralNamespaces = listOf(
    "org.jetbrains.compose",
    "org.jetbrains.androidx",
)
