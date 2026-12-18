/*
 * Copyright 2020-2022 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.dsl

import org.gradle.api.Action
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.Property
import org.jetbrains.compose.internal.utils.property
import javax.inject.Inject

private const val DEFAULT_PROGUARD_VERSION = "7.8.0"

abstract class ProguardSettings @Inject constructor(
    objects: ObjectFactory,
) {
    val version: Property<String> = objects.property<String>().value(DEFAULT_PROGUARD_VERSION)
    val maxHeapSize: Property<String> = objects.property()
    val configurationFiles: ConfigurableFileCollection = objects.fileCollection()
    val isEnabled: Property<Boolean> = objects.property<Boolean>().value(false)
    val obfuscate: Property<Boolean> = objects.property<Boolean>().value(false)
    val optimize: Property<Boolean> = objects.property<Boolean>().value(true)
    val joinOutputJars: Property<Boolean> = objects.property<Boolean>().value(false)
    val applyLibraryRules: Property<Boolean> = objects.property<Boolean>().value(false)

    /**
     * Configures which of the ProGuard rules bundled in libraries are applied, when [applyLibraryRules] is enabled.
     */
    val keepRules: ProguardKeepRules = objects.newInstance(ProguardKeepRules::class.java)
    fun keepRules(fn: Action<ProguardKeepRules>) {
        fn.execute(keepRules)
    }
}
