package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Runs [hide] when the screen stops being visible (ON_STOP: the person left the app, or switched to another one): a stored
 * secret shown on screen never outlasts leaving the app, however long the vault's auto-lock waits (U5.2). Coming back shows
 * it hidden, so showing it again goes through the reveal gate (at once within its window, else a fresh prompt). Nothing
 * hides on a timer while the person is looking at it.
 */
@Composable
internal fun HideSecretsOnLeave(hide: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val currentHide by rememberUpdatedState(hide)
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) currentHide() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}
