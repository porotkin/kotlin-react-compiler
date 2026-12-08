package com.github.porotkin.reactcompiler

/**
 * Marks a hook that returns the same value on every render, such as a setter read from context, so the linter does
 * not ask for it in the dependencies of effects, `useMemo` and `useCallback`, as it does not for a `useRef()` or a
 * `useState()` setter.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class StableResult
