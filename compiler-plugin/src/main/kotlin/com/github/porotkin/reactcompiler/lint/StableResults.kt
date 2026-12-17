package com.github.porotkin.reactcompiler.lint

import com.github.porotkin.reactcompiler.ReactSymbols
import org.jetbrains.kotlin.ir.backend.js.utils.getJsModule
import org.jetbrains.kotlin.ir.backend.js.utils.getJsName
import org.jetbrains.kotlin.ir.declarations.IrFile
import org.jetbrains.kotlin.ir.declarations.IrSimpleFunction
import org.jetbrains.kotlin.ir.util.hasAnnotation
import org.jetbrains.kotlin.name.FqName

private val STABLE_RESULT = FqName("com.github.porotkin.reactcompiler.StableResult")

/** Bindings can expose React's useEffectEvent under another Kotlin name. */
internal fun IrSimpleFunction.isEffectEvent(): Boolean {
    if (!isExternal || (getJsName() ?: name.asString()) != "useEffectEvent") return false
    // Compiled bindings may no longer expose the file-level @JsModule.
    val module = getJsModule() ?: (parent as? IrFile)?.getJsModule()
    return module == null || module == "react"
}

internal fun IrSimpleFunction.hasStableResult(symbols: ReactSymbols): Boolean =
    symbol in symbols.stableHooks || (hasAnnotation(STABLE_RESULT) && !isEffectEvent())
