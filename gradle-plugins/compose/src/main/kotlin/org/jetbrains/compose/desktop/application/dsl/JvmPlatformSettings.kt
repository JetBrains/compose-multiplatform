/*
 * Copyright 2020-2026 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.dsl

/**
 * The settings of a JVM application that can be specified separately for each target operating system.
 */
interface JvmPlatformSettings {
    /**
     * Additional arguments to pass to the application's main function on this operating system.
     *
     * They are passed after the ones specified in [JvmApplication.args], and before the ones specified in
     * [JvmApplicationBuildType.args].
     */
    val args: MutableList<String>
    fun args(vararg args: String)

    /**
     * Additional arguments to pass to the JVM when running the application on this operating system.
     *
     * They are passed after the ones specified in [JvmApplication.jvmArgs], and before the ones specified in
     * [JvmApplicationBuildType.jvmArgs].
     */
    val jvmArgs: MutableList<String>
    fun jvmArgs(vararg jvmArgs: String)

    /**
     * Additional JDK modules to include in the application's runtime image on this operating system.
     *
     * They are added to the ones specified in [JvmApplicationDistributions.modules].
     */
    val modules: MutableList<String>
    fun modules(vararg modules: String)

    /**
     * The application's description on this operating system.
     *
     * If `null`, [AbstractDistributions.description] is used.
     */
    var description: String?
}

internal class JvmPlatformSettingsImpl : JvmPlatformSettings {
    override val args: MutableList<String> = mutableListOf()
    override fun args(vararg args: String) {
        this.args.addAll(args)
    }

    override val jvmArgs: MutableList<String> = mutableListOf()
    override fun jvmArgs(vararg jvmArgs: String) {
        this.jvmArgs.addAll(jvmArgs)
    }

    override val modules: MutableList<String> = mutableListOf()
    override fun modules(vararg modules: String) {
        this.modules.addAll(modules)
    }

    override var description: String? = null
}
