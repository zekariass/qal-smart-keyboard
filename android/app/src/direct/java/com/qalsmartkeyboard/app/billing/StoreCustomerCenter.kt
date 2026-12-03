package com.qalsmartkeyboard.app.billing

import androidx.compose.runtime.Composable

/** Direct flavour: no store SDK in this APK, so there is no store customer centre to show. */
@Composable
fun StoreCustomerCenterOverlay(show: Boolean, onDismiss: () -> Unit) {
}
