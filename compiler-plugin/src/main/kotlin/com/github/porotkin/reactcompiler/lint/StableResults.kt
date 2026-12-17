package com.github.porotkin.reactcompiler.lint

import com.github.porotkin.reactcompiler.ReactSymbols
import com.github.porotkin.reactcompiler.isHookName
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.backend.common.lower.DeclarationIrBuilder
import org.jetbrains.kotlin.ir.IrElement
import org.jetbrains.kotlin.ir.backend.js.utils.getJsModule
import org.jetbrains.kotlin.ir.backend.js.utils.getJsName
import org.jetbrains.kotlin.ir.builders.irAnnotation
import org.jetbrains.kotlin.ir.declarations.IrFile
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.declarations.IrSimpleFunction
import org.jetbrains.kotlin.ir.expressions.IrCall
import org.jetbrains.kotlin.ir.expressions.IrReturn
import org.jetbrains.kotlin.ir.util.hasAnnotation
import org.jetbrains.kotlin.ir.util.isNullable
import org.jetbrains.kotlin.ir.visitors.IrVisitorVoid
import org.jetbrains.kotlin.ir.visitors.acceptChildrenVoid
import org.jetbrains.kotlin.ir.visitors.acceptVoid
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

/**
 * A single direct return preserves identity. Choosing between stable calls or converting a result need not.
 * Write the inferred marker to klib metadata so callers in other modules see it too.
 */
internal fun propagateStableResults(
    module: IrModuleFragment,
    context: IrPluginContext,
    symbols: ReactSymbols,
) {
    val stableResult = symbols.stableResult ?: return
    val visited = mutableSetOf<IrSimpleFunction>()

    fun visit(hook: IrSimpleFunction) {
        if (!hook.name.isHookName() || hook.parent !is IrFile || !visited.add(hook)) return
        if (hook.returnType.isNullable() || hook.hasAnnotation(STABLE_RESULT)) return
        val body = hook.body ?: return
        val call = body.ownReturns(hook).singleOrNull()?.value as? IrCall ?: return
        val source = call.symbol.owner
        if (!source.name.isHookName()) return
        visit(source)
        if (!source.hasStableResult(symbols)) return
        val annotation = DeclarationIrBuilder(context, hook.symbol).irAnnotation(stableResult)
        context.metadataDeclarationRegistrar.addMetadataVisibleAnnotationsToElement(hook, listOf(annotation))
    }

    for (file in module.files) {
        file.declarations.filterIsInstance<IrSimpleFunction>().forEach(::visit)
    }
}

/** The `return`s that leave [hook] itself, not the lambdas inside it. */
private fun IrElement.ownReturns(hook: IrSimpleFunction): List<IrReturn> {
    val returns = mutableListOf<IrReturn>()
    acceptVoid(
        object : IrVisitorVoid() {
            override fun visitElement(element: IrElement) {
                if (element is IrReturn && element.returnTargetSymbol == hook.symbol) returns += element
                element.acceptChildrenVoid(this)
            }
        },
    )
    return returns
}
