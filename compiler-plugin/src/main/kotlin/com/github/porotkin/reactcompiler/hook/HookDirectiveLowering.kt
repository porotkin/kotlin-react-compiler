package com.github.porotkin.reactcompiler.hook

import com.github.porotkin.reactcompiler.ReactLowering
import com.github.porotkin.reactcompiler.ReactSymbols
import com.github.porotkin.reactcompiler.callsUnloweredHook
import com.github.porotkin.reactcompiler.irUseMemo
import com.github.porotkin.reactcompiler.isHookName
import com.github.porotkin.reactcompiler.isUseMemo
import com.github.porotkin.reactcompiler.lint.isHookComponent
import com.github.porotkin.reactcompiler.stamp
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.ir.IrStatement
import org.jetbrains.kotlin.ir.declarations.IrFile
import org.jetbrains.kotlin.ir.declarations.IrFunction
import org.jetbrains.kotlin.ir.declarations.IrSimpleFunction
import org.jetbrains.kotlin.ir.expressions.IrBlockBody
import org.jetbrains.kotlin.ir.visitors.transformChildrenVoid

/** Prepends `"use memo"` to top-level custom hooks so React Compiler compiles them in `annotation` mode. */
internal class HookDirectiveLowering(
    context: IrPluginContext,
    symbols: ReactSymbols,
) : ReactLowering(context, symbols) {
    override fun visitFunctionNew(declaration: IrFunction): IrStatement {
        declaration.transformChildrenVoid(this)
        val body = declaration.body as? IrBlockBody ?: return declaration
        if (declaration !is IrSimpleFunction) return declaration
        if (declaration.isHookComponent()) context.stamp(declaration, symbols)
        if (!declaration.isCustomHook(body)) return declaration
        if (body.statements.firstOrNull()?.isUseMemo(symbols) == true) return declaration
        body.statements.add(0, builder(declaration.symbol, declaration).irUseMemo(symbols))
        return declaration
    }

    /**
     * A top-level, non-inline, non-suspend `use*` function. One that calls a kotlin-react hook the hook lowerings left
     * as is, such as `useMemo(*deps)`, is excluded: React Compiler rejects a dependency list that is not an array literal.
     */
    private fun IrSimpleFunction.isCustomHook(body: IrBlockBody): Boolean =
        parent is IrFile &&
            !isInline &&
            !isSuspend &&
            name.isHookName() &&
            !body.callsUnloweredHook(symbols)
}
