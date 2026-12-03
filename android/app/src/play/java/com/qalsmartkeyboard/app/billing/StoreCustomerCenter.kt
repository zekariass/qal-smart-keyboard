package com.qalsmartkeyboard.app.billing

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.revenuecat.purchases.Purchases
import com.revenuecat.purchases.ui.revenuecatui.customercenter.CustomerCenter

/**
 * Play flavour: RevenueCat's Customer Center as a full-screen overlay (restore, manage, support). Shown only once the
 * SDK is configured - opening the paywall configures it - because the centre reads the customer it is keyed to.
 */
@Composable
fun StoreCustomerCenterOverlay(show: Boolean, onDismiss: () -> Unit) {
    if (show && Purchases.isConfigured) {
        CustomerCenter(modifier = Modifier.fillMaxSize(), onDismiss = onDismiss)
    }
}
