package com.github.porotkin.reactcompiler

import com.github.porotkin.reactcompiler.component.ComponentLowering
import com.github.porotkin.reactcompiler.hook.DelegateLowering
import com.github.porotkin.reactcompiler.hook.EffectHookLowering
import com.github.porotkin.reactcompiler.hook.HookCallLowering
import com.github.porotkin.reactcompiler.hook.HookDirectiveLowering
import com.github.porotkin.reactcompiler.hook.MutableWriteLowering
import com.github.porotkin.reactcompiler.hook.TupleProjectionLowering
import com.github.porotkin.reactcompiler.lint.LintConfig
import com.github.porotkin.reactcompiler.lint.LintReporter
import com.github.porotkin.reactcompiler.lint.ReactLint
import com.github.porotkin.reactcompiler.lint.propagateStableResults
import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.platform.isJs

/**
 * Checks Kotlin/JS modules that use kotlin-react against the Rules of React ([ReactLint]), then runs the plugin's
 * [ReactLowering]s on them.
 *
 * The linter runs first, on the code as it was written. Hook passes run before [ComponentLowering] so a component
 * body is analyzed with its hook calls already in their final form, the same order a single post-order traversal
 * gives.
 * [MutableWriteLowering] runs last: it rewrites only functions that start with `"use memo"`, which the passes before it add.
 */
class ReactCompilerIrGenerationExtension internal constructor(
    private val lint: LintConfig,
) : IrGenerationExtension {
    /** Every lint rule at its default level. */
    constructor() : this(LintConfig(emptyMap()))

    override fun generate(
        moduleFragment: IrModuleFragment,
        pluginContext: IrPluginContext,
    ) {
        if (!pluginContext.platform.isJs()) return
        val file = moduleFragment.files.firstOrNull() ?: return
        val finder = pluginContext.finderForSource(file)
        val symbols = ReactSymbols.resolve(finder, pluginContext) ?: return
        propagateStableResults(moduleFragment, pluginContext, symbols)
        val reporter = LintReporter(pluginContext, lint)
        ReactLint(symbols, reporter, pluginContext.irBuiltIns).check(moduleFragment)
        listOf(
            TupleProjectionLowering(pluginContext, symbols),
            DelegateLowering(pluginContext, symbols),
            HookCallLowering(pluginContext, symbols),
            EffectHookLowering(pluginContext, symbols),
            HookDirectiveLowering(pluginContext, symbols),
            ComponentLowering(pluginContext, symbols, reporter),
            MutableWriteLowering(pluginContext, symbols),
        ).forEach { it.lower(moduleFragment) }
    }
}
