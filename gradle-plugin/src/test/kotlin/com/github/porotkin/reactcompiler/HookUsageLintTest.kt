package com.github.porotkin.reactcompiler

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HookUsageLintTest : LintTest() {
    @Test
    fun `forwarded stable hook results stay stable within and across modules`() {
        val project = TestProject(dir)
        project.module(
            "library",
            """
            package library

            import react.StateSetter

            private val setter = StateSetter<Int>()

            @com.github.porotkin.reactcompiler.StableResult
            fun useSetter(key: String): StateSetter<Int> = setter

            fun useForwarded(): StateSetter<Int> = useSetter("count")
            fun useChanging(): StateSetter<Int> = StateSetter()
            fun useOptional(): StateSetter<Int>? = useSetter("optional")
            fun useMixed(enabled: Boolean): StateSetter<Int> {
                val stable = useSetter("on")
                if (enabled) return stable
                return StateSetter()
            }
            @Suppress("REACT_RULES_OF_HOOKS")
            fun useChoice(enabled: Boolean): StateSetter<Int> {
                if (enabled) return useSetter("a")
                return useSetter("b")
            }
            fun useCast(): Any = useSetter("cast") as Any
            fun useConstant(): Any = Any()
            fun useRef(): Any = Any()
            fun useFake(): Any = useConstant()
            fun useService(): List<Int> = react.use.useConstant { listOf(1) }
            fun useWrapped(): () -> StateSetter<Int> {
                val stable = useSetter("wrapped")
                return { stable }
            }
            """,
        )
        project.module(
            "app",
            """
            package app

            import library.*
            import library.useConstant as useFakeConstant
            import library.useRef as useFakeRef
            import react.*

            fun useConsumer(enabled: Boolean) {
                val direct = useSetter("direct")
                val local = useLocal()
                val imported = useForwarded()
                val outer = useOuter()
                val changing = useChanging()
                val optional = useOptional()
                val mixed = useMixed(enabled)
                val wrapped = useWrapped()
                val choice = useChoice(enabled)
                val cast = useCast()
                val fake = useFake()
                val fakeConstant = useFakeConstant()
                val fakeRef = useFakeRef()
                val service = useService()
                val constant = react.use.useConstant { 2 }
                useEffectOnce {
                    println(direct)
                    println(local)
                    println(imported)
                    println(outer)
                    println(changing)
                    println(optional)
                    println(mixed)
                    println(wrapped)
                    println(choice)
                    println(cast)
                    println(fake)
                    println(fakeConstant)
                    println(fakeRef)
                    println(service)
                    println(constant)
                }
            }

            fun useLocal(): StateSetter<Int> = useForwarded()

            fun useOuter(): StateSetter<Int> = useInner()

            fun useInner(): StateSetter<Int> = useLocal()
            """,
            "library",
        )

        val output = project.run(":app:compileKotlinJs").output
        val changing = "`changing`, `optional`, `mixed`, `wrapped`, `choice`, `cast`, `fake`, `fakeConstant`, `fakeRef`"
        assertTrue("Hook `useEffectOnce` has missing dependencies: $changing." in output, output)

        // Changing only the body must invalidate the inferred marker for downstream callers.
        val library = dir.resolve("library/src/jsMain/kotlin/Library.kt")
        library.writeText(library.readText().replace("useSetter(\"count\")", "StateSetter()"))
        val rebuilt = project.run(":app:compileKotlinJs").output
        assertTrue("Hook `useEffectOnce` has missing dependencies: `local`, `imported`, `outer`, $changing." in rebuilt, rebuilt)
    }

    @Test
    fun `a renamed effect event must be omitted but does not confer stable identity`() {
        val project = TestProject(dir)
        project.module(
            "bindings",
            """
            @file:JsModule("react")
            package bindings

            @com.github.porotkin.reactcompiler.StableResult
            @JsName("useEffectEvent")
            external fun <T : Function<*>> useEventWithResult(handler: T): T
            """,
        )
        project.module(
            "app",
            """
            package app

            import react.*

            import bindings.useEventWithResult

            fun useForwardedEvent(): () -> Int = useEventWithResult { 1 }

            fun useConsumer() {
                val event = useEventWithResult { 2 }
                val alias = event
                val forwarded = useForwardedEvent()
                useEffectOnce { println(event()); println(alias()); println(forwarded()) }
                useEffect(alias) { println(alias()) }
            }
            """,
            "bindings",
        )

        val output = project.run(":app:compileKotlinJs").output
        assertTrue("Hook `useEffectOnce` has a missing dependency: `forwarded`." in output, output)
        assertTrue("Hook `useEffect` has an effect event in its dependencies: `alias`." in output, output)
    }

    @Test
    fun `stable identity does not protect changing properties or setters from unrelated hooks`() {
        val result = assertLint(
            """
            class Store(var count: Int)
            fun useState() = 0 to Any()

            fun useConsumer() {
                val store = react.use.useConstant { Store(0) }
                val (_, other) = useState()
                useEffectOnce { println(store.count); println(other) } // ? REACT_EXHAUSTIVE_DEPS
            }
            """,
        )
        assertTrue("missing dependencies: `store.count`, `other`." in result.output, result.output)
    }

    @Test
    fun `warns about missing and unnecessary dependencies, unless suppressed`() {
        val result = assertLint(
            """
            val div: ElementType<FragmentProps> = "div".unsafeCast<ElementType<FragmentProps>>()

            value class Priority(val value: Int) {
                val group: Int get() = value shr 8
            }

            interface ItemProps : Props {
                var title: String
                var items: List<String>
                var filter: (String) -> Boolean
                var priority: Priority
            }

            fun useStore(): List<String> = emptyList()

            @com.github.porotkin.reactcompiler.StableResult
            fun useNotify(): (String) -> Unit = { println(it) }

            val Complete: FC<ItemProps> = FC { props ->
                val ref = useRef<String>()
                val (count, setCount) = useState(0)
                val limit = 10
                val store = useStore()
                val title = props.title

                // Every value read is a dependency, as itself or through what it is read from.
                val filtered = useMemo(props.items, props.filter) { props.items.filter(props.filter) }
                val byProps = useMemo(props) { props.items.size }
                val label = useMemo(title, count) { "${'$'}title ${'$'}count" }
                // A ref, a state setter and a constant never change.
                val onClick = useCallback(count) {
                    ref.current = "clicked"
                    setCount(count + limit)
                }
                // Also when the state is destructured from a local that holds it.
                val total = useState(0)
                val (_, setTotal) = total
                val onReset = useCallback { setTotal(0) }
                // Nor does the result of a hook marked @StableResult.
                val notify = useNotify()
                val onNotify = useCallback(title) { notify(title) }
                // Neither does a local delegated to a ref.
                val onFilter by react.use.useLatest(props.filter)
                val isShown = useCallback { item: String -> onFilter(item) }
                // A value class and its underlying property (as Seskar unwraps it in dependencies) are the same value.
                val priority = props.priority
                val group = useMemo(priority.value) { priority.group }
                useEffect(priority.value) { println(priority) }
                // A dependency that is an expression covers the values it mentions.
                val size = useMemo(store.size > 0) { store.size }
                // Without dependencies an effect runs after every render.
                useEffect { println(title) }
                useEffect(title, store) { println("${'$'}title ${'$'}store") }
                val onTick = useEffectEvent { println(count) }
                useEffect(title) { println(title); onTick() }
                div { +"${'$'}filtered ${'$'}byProps ${'$'}label ${'$'}onClick ${'$'}onReset ${'$'}onNotify ${'$'}isShown ${'$'}group ${'$'}size" }
            }

            val Incomplete: FC<ItemProps> = FC { props ->
                val (count, setCount) = useState(0)
                val store = useStore()
                var name by useState("")

                val filtered = useMemo(props.items) { props.items.filter(props.filter) } // ? REACT_EXHAUSTIVE_DEPS
                val label = useMemo { "${'$'}{props.title} ${'$'}count" } // ? REACT_EXHAUSTIVE_DEPS
                val onClick = useCallback(store) { setCount(count + 1) } // ? REACT_EXHAUSTIVE_DEPS
                val wrongField = useMemo(props.priority.group) { props.priority.value } // ? REACT_EXHAUSTIVE_DEPS
                val onRename = useCallback { name = "renamed" }
                useEffect(count) { // ? REACT_EXHAUSTIVE_DEPS
                    println("${'$'}name ${'$'}store")
                    println("${'$'}name again")
                }
                useEffectOnce { println(count) } // ? REACT_EXHAUSTIVE_DEPS
                val onTick = useEffectEvent { println(count) }
                useEffect(onTick) { onTick() } // ? REACT_EXHAUSTIVE_DEPS
                div { +"${'$'}filtered ${'$'}label ${'$'}onClick ${'$'}wrongField ${'$'}onRename" }
            }

            fun useSize(vararg items: String): Int =
                useMemo(*items) { items.size } // ? REACT_EXHAUSTIVE_DEPS

            // A hook that passes its own dependencies on is checked where it is called.
            fun useLogged(vararg dependencies: Any?, log: () -> Unit) {
                useEffect(dependencies = dependencies) { log() }
            }

            fun useAnchor(anchor: RefObject<String>, title: String) {
                useLogged(title) { println(anchor.current) } // ? REACT_EXHAUSTIVE_DEPS
            }

            val Suppressed: FC<ItemProps> = FC { props ->
                val (count) = useState(0)
                val once = useMemo @Suppress("REACT_EXHAUSTIVE_DEPS") { props.title }

                @Suppress("REACT_EXHAUSTIVE_DEPS")
                val label = useMemo { "${'$'}count" }
                useEffect(count) @Suppress("REACT_EXHAUSTIVE_DEPS") { println(props.title) }
                div { +"${'$'}once ${'$'}label" }
            }
            """,
            fileAnnotations = """@file:Suppress("REACT_ONLY_EXPORT_COMPONENTS")""",
        )

        assertTrue("Hook `useMemo` has a missing dependency: `props.filter`." in result.output, result.output)
        assertTrue("Hook `useMemo` has missing dependencies: `props.title`, `count`." in result.output, result.output)
        assertTrue("Hook `useCallback` has a missing dependency: `count`." in result.output, result.output)
        assertTrue("It also has an unnecessary dependency: `store`. Its callback does not read it" in result.output, result.output)
        assertTrue("Hook `useEffect` has missing dependencies: `name`, `store`. Its callback reads them, so the hook must run again when they change" in result.output, result.output)
        assertTrue("Hook `useEffect` has an effect event in its dependencies: `onTick`." in result.output, result.output)
        assertTrue("Hook `useMemo` spreads an array into its dependencies" in result.output, result.output)
        assertTrue("Hook `useLogged` has a missing dependency: `anchor`." in result.output, result.output)
    }

    @Test
    fun `reports effects that set state at once, useMemo without a value, and elements in try`() {
        assertLint(
            """
            val div: ElementType<FragmentProps> = "div".unsafeCast<ElementType<FragmentProps>>()

            interface TitleProps : Props {
                var title: String
            }

            val Title: FC<TitleProps> = FC { props ->
                div { +props.title }
            }

            suspend fun load(): String = "loaded"

            val Effects: FC<TitleProps> = FC { props ->
                val ref = useRef<String>()
                val (title, setTitle) = useState("")
                var loading by useState(false)

                useEffect(props.title) {
                    setTitle(props.title) // ! REACT_SET_STATE_IN_EFFECT
                }
                useLayoutEffect(props.title) {
                    loading = true // ! REACT_SET_STATE_IN_EFFECT
                    val loaded = load()
                    setTitle(loaded)
                    loading = false
                }
                // The value of a ref is what an effect is there to read.
                useEffect(props.title) {
                    val measured = ref.current
                    setTitle(measured ?: "")
                }
                // A callback the effect registers runs later.
                useEffect(props.title) {
                    val onChange = { value: String -> setTitle(value) }
                    onChange(props.title)
                }
                div { +"${'$'}title ${'$'}loading" }
            }

            val Memoizes: FC<TitleProps> = FC { props ->
                val nothing = useMemo(props.title) { println(props.title) } // ! REACT_USE_MEMO
                useMemo(props.title) { props.title.length } // ! REACT_USE_MEMO
                div { +"${'$'}nothing" }
            }

            interface BoxProps : PropsWithChildren {
                var label: String
            }

            object Box {
                val type: ElementType<BoxProps> = "div".unsafeCast<ElementType<BoxProps>>()

                @com.github.porotkin.reactcompiler.ElementWrapper
                operator fun ChildrenBuilder.invoke(
                    label: String,
                    block: ChildrenBuilder.() -> Unit,
                ) {
                    type {
                        this.label = label
                        block()
                    }
                }
            }

            operator fun FragmentProps.invoke(step: Int): Int = step

            val Guarded: FC<TitleProps> = FC { props ->
                try {
                    Title { title = props.title } // ! REACT_ERROR_BOUNDARIES
                    with(Box) { invoke(props.title) {} } // ! REACT_ERROR_BOUNDARIES
                } catch (e: Throwable) {
                    div {
                        try {
                            this(1)
                        } catch (_: Throwable) {}
                        +"failed"
                    }
                }
            }
            """,
        )
    }
}
