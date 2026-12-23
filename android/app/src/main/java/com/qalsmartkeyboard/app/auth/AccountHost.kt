package com.qalsmartkeyboard.app.auth

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.qalsmartkeyboard.app.ai.AiGraph
import com.qalsmartkeyboard.app.home.rememberAiAvailability
import com.qalsmartkeyboard.app.home.rememberResumeCount
import com.qalsmartkeyboard.app.monetization.MonetizationApi
import com.qalsmartkeyboard.app.monetization.RewardedAdController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The account page's content wired to the app: the plan figures come from the cached `/me/entitlements` state the keyboard
 * keeps ([rememberAiAvailability], refreshed on each resume), and "Earn free credits" is driven by the rewarded
 * placement's config (it stays hidden until the config says the placement is on, and for a signed-out person it is not
 * even asked for). A rewarded grant refreshes the plan hints at once so the credit balance moves.
 */
@Composable
fun AccountContent(
    status: AccountStatus,
    label: String?,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    links: AccountLinks,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val resumes = rememberResumeCount()
    val availability by rememberAiAvailability(resumes)
    val signedIn = status !is AccountStatus.SignedOut

    var controller by remember { mutableStateOf<RewardedAdController?>(null) }
    val appContext = context.applicationContext
    LaunchedEffect(signedIn) {
        controller = if (!signedIn) null else runCatching {
            RewardedAdController(appContext, scope, MonetizationApi(appContext)) { scope.refreshPlanHints(appContext) }
                .also { it.refresh() }
        }.getOrNull()
    }
    val current = rememberUpdatedState(controller)

    AccountSection(
        status = status,
        label = label,
        onSignIn = onSignIn,
        onSignOut = onSignOut,
        availability = availability,
        rewarded = controller?.state,
        onEarnCredits = { activity?.let { a -> current.value?.show(a) } },
        links = links,
        modifier = modifier,
    )
}

/** The plan changed on the server (a reward was granted): fetch the plan hints and balance now, past the throttles. */
private fun CoroutineScope.refreshPlanHints(context: android.content.Context) {
    launch {
        withContext(Dispatchers.IO) { runCatching { AiGraph.get(context).entitlements.planChanged() } }
    }
}
