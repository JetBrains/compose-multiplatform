/*
 * Copyright 2020-2026 JetBrains s.r.o. and respective authors and developers.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the LICENSE.txt file.
 */

package org.jetbrains.compose.desktop.application.dsl

/**
 * Marks the scopes of the `compose.desktop` DSL.
 *
 * This prevents build scripts from accidentally using a member of an outer scope inside a nested one. For example, in
 * ```
 * nativeDistributions {
 *     windows {
 *         packageName = "MyApp"
 *     }
 * }
 * ```
 * `packageName` is a property of `nativeDistributions`, so it would've applied to all operating systems.
 *
 * A member of an outer scope can still be used explicitly, e.g. `this@nativeDistributions.packageName`.
 */
@DslMarker
@Target(AnnotationTarget.CLASS)
annotation class ComposeDesktopDsl
