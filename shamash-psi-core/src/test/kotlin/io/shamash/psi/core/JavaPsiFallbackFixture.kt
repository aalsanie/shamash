/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core

import com.intellij.lang.java.JavaLanguage
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.ExtensionTestUtil
import org.jetbrains.uast.UastFacade
import org.jetbrains.uast.UastLanguagePlugin
import kotlin.test.assertNull

internal fun withJavaPsiFallback(action: () -> Unit) {
    val disposable = Disposer.newDisposable()
    try {
        val remaining = UastLanguagePlugin.EP.extensionList.filterNot { it.language == JavaLanguage.INSTANCE }
        ExtensionTestUtil.maskExtensions(UastLanguagePlugin.EP, remaining, disposable)
        UastFacade.clearCachedPlugin()
        assertNull(UastFacade.findPlugin(JavaLanguage.INSTANCE))
        action()
    } finally {
        Disposer.dispose(disposable)
        UastFacade.clearCachedPlugin()
    }
}
