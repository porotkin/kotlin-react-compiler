package com.github.porotkin.reactcompiler

/**
 * Promises the same result identity across renders of a mounted caller, even when arguments change.
 * The linter trusts this promise for effects, `useMemo` and `useCallback` and propagates it to forwarding hooks.
 * Do not annotate a hook that selects between different stable objects, or an effect event.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class StableResult
