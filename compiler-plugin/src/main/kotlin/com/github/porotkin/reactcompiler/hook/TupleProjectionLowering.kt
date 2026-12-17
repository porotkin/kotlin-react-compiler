package com.github.porotkin.reactcompiler.hook

import com.github.porotkin.reactcompiler.ReactLowering
import com.github.porotkin.reactcompiler.ReactSymbols
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.ir.IrStatement
import org.jetbrains.kotlin.ir.builders.irCall
import org.jetbrains.kotlin.ir.builders.irGet
import org.jetbrains.kotlin.ir.declarations.IrAnonymousInitializer
import org.jetbrains.kotlin.ir.declarations.IrDeclarationOrigin
import org.jetbrains.kotlin.ir.declarations.IrSimpleFunction
import org.jetbrains.kotlin.ir.declarations.IrVariable
import org.jetbrains.kotlin.ir.expressions.IrBlockBody
import org.jetbrains.kotlin.ir.expressions.IrBody
import org.jetbrains.kotlin.ir.expressions.IrCall
import org.jetbrains.kotlin.ir.expressions.IrConstructorCall
import org.jetbrains.kotlin.ir.expressions.IrContainerExpression
import org.jetbrains.kotlin.ir.expressions.IrExpression
import org.jetbrains.kotlin.ir.expressions.IrGetValue
import org.jetbrains.kotlin.ir.expressions.IrReturn
import org.jetbrains.kotlin.ir.expressions.IrStatementOrigin
import org.jetbrains.kotlin.ir.symbols.IrSimpleFunctionSymbol
import org.jetbrains.kotlin.ir.types.IrSimpleType
import org.jetbrains.kotlin.ir.types.classFqName
import org.jetbrains.kotlin.ir.types.classOrNull
import org.jetbrains.kotlin.ir.types.defaultType
import org.jetbrains.kotlin.ir.types.typeOrNull
import org.jetbrains.kotlin.ir.util.primaryConstructor
import org.jetbrains.kotlin.ir.util.substitute

internal class TupleProjectionLowering(
    context: IrPluginContext,
    symbols: ReactSymbols,
) : ReactLowering(context, symbols) {
    override fun visitBlockBody(body: IrBlockBody): IrBody {
        lowerTuples(body.statements)
        return super.visitBlockBody(body)
    }

    override fun visitContainerExpression(expression: IrContainerExpression): IrExpression {
        lowerTuples(expression.statements)
        return super.visitContainerExpression(expression)
    }

    private fun IrSimpleFunction.returned() =
        ((body as? IrBlockBody)?.statements?.singleOrNull() as? IrReturn)?.value

    private fun IrSimpleFunction.forwardsTo(component: IrSimpleFunctionSymbol): Boolean {
        val projection = returned() as? IrCall ?: return false
        if (projection.symbol != component) return false
        val getter = projection.arguments.singleOrNull() as? IrCall ?: return false
        val property = getter.symbol.owner.correspondingPropertySymbol?.owner ?: return false
        return property.parent == parent && property.backingField != null &&
            (getter.arguments.singleOrNull() as? IrGetValue)?.symbol == dispatchReceiverParameter?.symbol
    }

    private fun IrSimpleFunction.rawFactory(): IrSimpleFunctionSymbol? {
        val result = returnType as? IrSimpleType ?: return null
        val wrapper = result.classOrNull?.owner?.takeIf { it.isValue } ?: return null
        val constructor = wrapper.primaryConstructor ?: return null
        val field = constructor.parameters.singleOrNull()?.type ?: return null
        val args = result.arguments.map { it.typeOrNull ?: return null }
        val tuple = field.substitute(wrapper.typeParameters, args)
        val tupleType = tuple as? IrSimpleType ?: return null
        if (tuple.classFqName?.asString() != "js.array.Tuple${tupleType.arguments.size}") return null
        val types = typeParameters.map { it.defaultType }
        fun matches(target: IrSimpleFunction): Boolean =
            target.typeParameters.size == types.size &&
                target.returnType.substitute(target.typeParameters, types) == tuple &&
                target.parameters.size == parameters.size &&
                parameters.indices.all { i ->
                    target.parameters[i].type.substitute(target.typeParameters, types) == parameters[i].type
                }

        if (body == null) {
            return symbols.rawTupleHooks(this, wrapper).singleOrNull { it.owner.isExternal && matches(it.owner) }
        }
        val construct = returned() as? IrConstructorCall ?: return null
        if (construct.symbol != constructor.symbol || wrapper.declarations.any { it is IrAnonymousInitializer }) return null
        val call = construct.arguments.singleOrNull() as? IrCall ?: return null
        if (!call.symbol.owner.isExternal || !matches(call.symbol.owner) || call.typeArguments != types) return null
        if (parameters.indices.any { (call.arguments[it] as? IrGetValue)?.symbol != parameters[it].symbol }) return null
        return call.symbol
    }

    private fun lowerTuples(statements: List<IrStatement>) {
        candidate@ for ((index, statement) in statements.withIndex()) {
            val tuple = statement as? IrVariable ?: continue
            if (tuple.origin != IrDeclarationOrigin.IR_TEMPORARY_VARIABLE) continue
            val hook = tuple.initializer as? IrCall ?: continue
            val factory = hook.symbol.owner
            if (!factory.isInline || hook.arguments.any { it == null }) continue
            val wrapper = hook.type.classOrNull?.owner ?: continue
            if (!wrapper.isValue) continue
            val projections = mutableMapOf<IrVariable, IrSimpleFunctionSymbol>()
            for (i in index + 1 until statements.size) {
                val local = statements[i] as? IrVariable ?: break
                val call = local.initializer as? IrCall ?: break
                if (call.origin !is IrStatementOrigin.COMPONENT_N) break
                if ((call.arguments.firstOrNull() as? IrGetValue)?.symbol != tuple.symbol) break
                val operator = call.symbol.owner
                if (!operator.isInline || operator.parent != wrapper) continue@candidate
                val component = symbols.tupleComponent(operator.name) ?: continue@candidate
                if (factory.body != null && !operator.forwardsTo(component)) continue@candidate
                projections[local] = component
            }
            if (projections.isEmpty()) continue
            val raw = factory.rawFactory() ?: continue
            val types = hook.typeArguments.filterNotNull()
            if (types.size != hook.typeArguments.size) continue
            tuple.type = raw.owner.returnType.substitute(raw.owner.typeParameters, types)
            tuple.initializer = builder(hook).irCall(raw, tuple.type).apply {
                types.forEachIndexed { i, type -> typeArguments[i] = type }
                hook.arguments.forEachIndexed { i, arg -> arguments[i] = arg }
            }
            for ((local, component) in projections) {
                val call = local.initializer as IrCall
                val b = builder(call)
                local.initializer = b.irCall(component, call.type).apply {
                    typeArguments[0] = call.type
                    arguments[0] = b.irGet(tuple)
                }
            }
        }
    }
}
