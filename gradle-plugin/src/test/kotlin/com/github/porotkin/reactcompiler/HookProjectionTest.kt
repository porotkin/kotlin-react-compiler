package com.github.porotkin.reactcompiler

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HookProjectionTest : PluginTest() {
    @Test
    fun `custom projections keep the whole wrapper`() {
        TestProject(dir, realReact = true).apply {
            module(
                "app",
                """
                package app
                import react.*

                operator fun StateInstance<Int>.component3(): Int = component1() + 1
                fun useExtended(): Int {
                    val [n, _, next] = useState(0)
                    return n + next
                }
                """,
            )
        }.run(":app:compileDevelopmentExecutableKotlinJs")
        val js = dir.walkTopDown().first { it.name.endsWith("-app.mjs") }.readText()
        assertTrue("StateInstance\$__init__" in js, js)
    }

    @Test
    fun `transparent value classes project arbitrary tuple positions without changing custom operators`() {
        TestProject(dir, realReact = true).apply {
            module(
                "app",
                """
                package app
                import js.array.*

                value class Channels(val data: Tuple3<Int, Int, Int>) {
                    inline operator fun component1(): Int = data.component1() + 1
                    inline operator fun component2(): Int = data.component2()
                    inline operator fun component3(): Int = data.component3()
                }

                external fun readChannels(): Tuple3<Int, Int, Int>
                inline fun useChannels(): Channels = Channels(readChannels())

                fun useFirst(): Int {
                    val [first] = useChannels()
                    return first
                }

                fun useThird(): Int {
                    val [_, _, third] = useChannels()
                    return third
                }
                """,
            )
        }.run(":app:compileDevelopmentExecutableKotlinJs")
        val js = dir.walkTopDown().first { it.name.endsWith("-app.mjs") }.readText()
        val third = js.substringAfter("function useThird()").substringBefore("}")
        assertTrue("readChannels(" in third && ".at(2)" in third, js)
        assertFalse("Channels\$__init__" in third, js)
        assertTrue("Channels\$__init__" in js.substringAfter("function useFirst()").substringBefore("}"), js)
    }

    @Test
    fun `a local hook cannot bypass a dependency's custom projections or its own default arguments`() {
        TestProject(dir, realReact = true).apply {
            module(
                "lib",
                """
                package lib
                import js.array.*

                value class Adjusted(val pair: Tuple2<Int, Int>) {
                    inline operator fun component1(): Int = pair.component1() + 1
                }
                """,
            )
            module(
                "app",
                """
                package app
                import js.array.*
                import lib.Adjusted

                value class Direct(val pair: Tuple2<Int, Int>) {
                    inline operator fun component1(): Int = pair.component1()
                }

                external fun readPair(value: Int): Tuple2<Int, Int>
                inline fun useAdjusted(): Adjusted = Adjusted(readFixedPair())
                external fun readFixedPair(): Tuple2<Int, Int>
                inline fun useDefault(value: Int = 42): Direct = Direct(readPair(value))

                fun useBoth(): Int {
                    val [adjusted] = useAdjusted()
                    val [direct] = useDefault()
                    return adjusted + direct
                }
                """,
                "lib",
            )
        }.run(":app:compileDevelopmentExecutableKotlinJs")
        val js = dir.walkTopDown().first { it.name.endsWith("-app.mjs") }.readText()
        val both = js.substringAfter("function useBoth()").substringBefore("}")
        assertTrue("Adjusted\$__init__" in both && "42" in both, js)
    }

    private val wrapper = """
        package lib

        import react.*

        class Channels(val data: Context<Int>, val writer: Context<StateSetter<Int>?>)

        value class Selection(val channels: Channels) {
            inline operator fun component1(): Int = use(channels.data)

            inline operator fun component2(): StateSetter<Int> = useRequired(channels.writer)
        }

        inline fun useSelection(channels: Channels): Selection = Selection(channels)
    """

    @Test
    fun `only requested hook components are inlined across modules`() {
        TestProject(dir, realReact = true).apply {
            module("lib", wrapper)
            module(
                "app",
                """
                package app
                import lib.*

                fun useWriter(channels: Channels): (Int) -> Unit {
                    val [_, write] = useSelection(channels)
                    return { write(it) }
                }
                """,
                "lib",
            )
        }.run(":app:compileDevelopmentExecutableKotlinJs")
        val js = dir.walkTopDown().first { it.name.endsWith("-app.mjs") }.readText()
        assertTrue("useRequired(" in js, js)
        assertFalse("use(" in js, js)
    }

    @Test
    fun `hook components cannot be destructured conditionally or passed as functions`() {
        val result = TestProject(dir, realReact = true).apply {
            module("lib", wrapper)
            module(
                "app",
                """
                package app
                import lib.*

                fun useInvalid(selection: Selection, flag: Boolean) {
                    if (flag) {
                        val [_, write] = selection
                    }
                    val read = selection::component1
                }
                """,
                "lib",
            )
        }.runAndFail(":app:compileKotlinJs")
        assertTrue("Hook `component2` is called conditionally" in result.output, result.output)
        assertTrue("Hook `component1` is referenced as a value" in result.output, result.output)
    }

    @Test
    fun `state projections expose the raw React tuple`() {
        TestProject(dir, realReact = true).apply {
            module(
                "app",
                """
                package app

                import react.*

                fun useCounter(): Int {
                    val [count, setCount] = useState(0)
                    val [other, _] = useState { 1 }
                    val [optional, _] = useState<Int>()
                    val [optimistic, _] = useOptimistic(count)
                    val [reduced, _] = useOptimistic(count) { n, action: Int -> n + action }
                    useCallback(count) { setCount(count) }
                    return optimistic + reduced + other + (optional ?: 0)
                }
                """,
            )
        }.run(":app:compileDevelopmentExecutableKotlinJs")

        val js = dir.walkTopDown().first { it.name.endsWith("-app.mjs") }.readText()
        assertTrue("useState(" in js && "useOptimistic(" in js, js)
        assertFalse("StateInstance" in js || "OptimisticInstance" in js, js)
    }
}
