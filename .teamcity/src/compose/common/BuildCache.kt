package compose.common

import compose.Library
import compose.publishingVersion
import jetbrains.buildServer.configs.kotlin.BuildFeatures
import jetbrains.buildServer.configs.kotlin.Parametrized
import jetbrains.buildServer.configs.kotlin.buildFeatures.buildCache

private const val checkoutGradleUserHome = "out/gradle-home"
private const val checkoutMavenRepository = "out/m2-repository"

/**
 * Caches downloaded dependencies between builds to reduce requests to remote repositories.
 * The cache name includes the Compose version, so the cache is reset on every version bump.
 */
fun BuildFeatures.dependenciesCache(
    name: String,
    rules: String = "%env.HOME%/.gradle/caches/modules-2",
) {
    buildCache {
        this.name = "$name-${Library.COMPOSE.publishingVersion}"
        use = true
        publish = true
        publishOnlyChanged = true
        this.rules = rules
    }
}

/**
 * Moves the Gradle user home and the Maven local repository into the checkout directory,
 * which is also mounted into Docker containers, so [checkoutDependenciesCache] covers Docker steps too.
 */
fun Parametrized.checkoutDependencyDirs() {
    param("env.GRADLE_USER_HOME", "%teamcity.build.checkoutDir%/$checkoutGradleUserHome")
    param("env.MAVEN_OPTS", "-Dmaven.repo.local=%teamcity.build.checkoutDir%/$checkoutMavenRepository")
}

/**
 * [dependenciesCache] for builds that use [checkoutDependencyDirs].
 * Pass [cacheMavenRepository] = true for builds that run Maven steps, to also cache the Maven local repository.
 */
fun BuildFeatures.checkoutDependenciesCache(
    name: String,
    cacheMavenRepository: Boolean = false,
) = dependenciesCache(
    name,
    "$checkoutGradleUserHome/caches/modules-2" +
            if (cacheMavenRepository) "\n$checkoutMavenRepository" else "",
)
