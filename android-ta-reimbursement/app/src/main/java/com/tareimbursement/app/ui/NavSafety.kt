package com.tareimbursement.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder

/*
 * Safe screen changes (v2.2). Fixes found while testing every workflow:
 *  - a double tap on a card or button opened the same screen twice;
 *  - tapping Back twice quickly (or Back during the cross-fade) popped two screens, and on the
 *    screen just above Home it could pop Home itself and leave a blank page;
 *  - a screen that was already leaving (still fading out) could react to a data change and pop
 *    or redirect the screen that had just replaced it (e.g. after merging two bills).
 * Rule: only the screen on top, and settled (RESUMED), may navigate in response to a tap.
 * Automatic redirects only act while their own screen is the one on top.
 */

private fun NavHostController.topIsSettled(): Boolean =
    currentBackStackEntry?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true

/** The current screen's route with its arguments filled in, e.g. "expense/12". */
fun NavBackStackEntry.resolvedRoute(): String {
    var r = destination.route ?: return ""
    arguments?.let { args -> args.keySet().forEach { k -> r = r.replace("{$k}", args.get(k)?.toString().orEmpty()) } }
    return r
}

/** Navigate in response to a tap: ignored while a screen change is still under way, or if already there. */
fun NavHostController.go(route: String, builder: NavOptionsBuilder.() -> Unit = {}) {
    if (!topIsSettled()) return
    if (currentBackStackEntry?.resolvedRoute() == route) return
    navigate(route, builder)
}

/** Back in response to a tap: one screen at a time, and never past the first screen (no blank page). */
fun NavHostController.back(): Boolean {
    if (!topIsSettled() || previousBackStackEntry == null) return false
    return popBackStack()
}

/** This composable's own back-stack entry (the destination it is drawn for). */
@Composable
fun currentEntry(): NavBackStackEntry? = LocalLifecycleOwner.current as? NavBackStackEntry

/** Automatic close (e.g. the bill was deleted): only if [me] is still the screen on top. */
fun NavHostController.popIfTop(me: NavBackStackEntry?): Boolean {
    if (me == null || currentBackStackEntry?.id != me.id || previousBackStackEntry == null) return false
    return popBackStack()
}

/** Automatic redirect (e.g. a claim was archived): only if [me] is still the screen on top; [me] is replaced. */
fun NavHostController.replaceIfTop(me: NavBackStackEntry?, route: String) {
    if (me == null || currentBackStackEntry?.id != me.id) return
    navigate(route) { popUpTo(me.destination.id) { inclusive = true } }
}

/** Navigate in response to a tap, replacing the current screen (next bill, merged bill, new claim). */
fun NavHostController.goReplacing(route: String) {
    val me = currentBackStackEntry ?: return
    go(route) { popUpTo(me.destination.id) { inclusive = true } }
}
