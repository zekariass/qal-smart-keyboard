package com.qalsmartkeyboard.app.auth

import androidx.compose.foundation.BorderStroke
import com.qalsmartkeyboard.app.ui.components.linesFor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.api.SignedOutReason
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.home.HomePlan
import com.qalsmartkeyboard.app.monetization.RewardedCreditsState
import com.qalsmartkeyboard.app.monetization.rewardStateTextRes
import com.qalsmartkeyboard.app.settings.SettingsKeys
import com.qalsmartkeyboard.app.settings.settingsRow
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ListRow
import com.qalsmartkeyboard.app.ui.components.ListRowTrailing
import com.qalsmartkeyboard.app.ui.components.Meter
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonSize
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.R as ImeR
import java.text.NumberFormat

const val ACCOUNT_PROFILE_TAG = "account_profile"
const val ACCOUNT_PLAN_TAG = "account_plan"
const val ACCOUNT_EARN_TAG = "account_earn_credits"

/** Where the account page's rows lead; a null destination leaves its row out. */
class AccountLinks(
    val onGetPremium: (() -> Unit)? = null,
    val onPlans: (() -> Unit)? = null,
    val onCreditHistory: (() -> Unit)? = null,
    val onPasswordBackup: (() -> Unit)? = null,
    val onPrivacy: (() -> Unit)? = null,
)

/**
 * The account page's content (Figma 32:642): a profile card, for an account or guest the plan card (plan name, daily AI
 * meter, credits and, only while the rewarded placement is on, "Earn free credits"), the links list and "Sign out".
 * [label] is who is signed in ([AuthRepository.accountLabel]: a masked phone number or e-mail). The plan figures come from
 * [availability], the cached `/me/entitlements` state; [rewarded] is the rewarded placement's config (null: not known or
 * not asked, the button stays hidden). Sign out keeps its confirmation dialog.
 */
@Composable
fun AccountSection(
    status: AccountStatus,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    availability: AiAvailability? = null,
    rewarded: RewardedCreditsState? = null,
    onEarnCredits: () -> Unit = {},
    links: AccountLinks = AccountLinks(),
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16)) {
        ProfileCard(status, label, onSignIn)
        if (status !is AccountStatus.SignedOut) {
            PlanCard(
                state = AccountPlan.of(availability, signedIn = true),
                rewarded = rewarded,
                onEarnCredits = onEarnCredits,
                onGetPremium = links.onGetPremium,
            )
        }
        LinksCard(links, registered = status == AccountStatus.Registered)
        if (status == AccountStatus.Registered) {
            TextButton(
                onClick = { confirming = true },
                modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).settingsRow(SettingsKeys.ACCOUNT_SIGN_OUT),
            ) {
                Text(stringResource(R.string.acct_sign_out), color = ZekeyTheme.colors.accent, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.acct_sign_out_title)) },
            text = { Text(stringResource(R.string.acct_sign_out_message)) },
            confirmButton = {
                TextButton(onClick = { confirming = false; onSignOut() }) { Text(stringResource(R.string.acct_sign_out)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.pd_cancel)) } },
        )
    }
}

@Composable
private fun ProfileCard(status: AccountStatus, label: String?, onSignIn: () -> Unit) {
    val colors = ZekeyTheme.colors
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth().testTag(ACCOUNT_PROFILE_TAG),
    ) {
        Column(Modifier.padding(ZekeySpacing.s16), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s16)) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(colors.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    val initial = label?.trim()?.firstOrNull()?.takeIf { it.isLetterOrDigit() }?.uppercaseChar()
                    if (status == AccountStatus.Registered && initial != null) {
                        Text(initial.toString(), style = MaterialTheme.typography.titleLarge, color = colors.accentOnSoft)
                    } else {
                        Icon(painterResource(ImeR.drawable.zk_ic_user), contentDescription = null, tint = colors.accentOnSoft, modifier = Modifier.size(26.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                    when (status) {
                        is AccountStatus.SignedOut -> {
                            val ended = status.reason != null && status.reason != SignedOutReason.SIGNED_OUT
                            Text(
                                stringResource(if (ended) R.string.acct_session_ended else R.string.acct_signed_out),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textPrimary,
                            )
                        }
                        AccountStatus.Guest -> Text(
                            stringResource(R.string.acct_guest),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                        )
                        AccountStatus.Registered -> if (label != null) {
                            Text(
                                label,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                                maxLines = linesFor(2),
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(stringResource(R.string.acct_profile_signed_in), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                        } else {
                            Text(stringResource(R.string.acct_signed_in), style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        }
                    }
                }
            }
            if (status !is AccountStatus.Registered) {
                ZekeyButton(
                    text = stringResource(R.string.acct_sign_in),
                    onClick = onSignIn,
                    modifier = Modifier.fillMaxWidth().settingsRow(SettingsKeys.ACCOUNT_SIGN_IN),
                )
            }
        }
    }
}

@Composable
private fun PlanCard(
    state: AccountPlanState,
    rewarded: RewardedCreditsState?,
    onEarnCredits: () -> Unit,
    onGetPremium: (() -> Unit)?,
) {
    val colors = ZekeyTheme.colors
    val planName = state.planName ?: when (state.plan) {
        HomePlan.FREE -> stringResource(R.string.home_plan_free)
        HomePlan.PREMIUM -> stringResource(R.string.home_plan_premium)
        HomePlan.UNKNOWN -> null
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth().testTag(ACCOUNT_PLAN_TAG),
    ) {
        Column(Modifier.padding(ZekeySpacing.s16), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.acct_plan_label), style = MaterialTheme.typography.labelSmall, color = colors.textTertiary)
                    if (planName != null) {
                        Text(planName, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (state.showGetPremium && onGetPremium != null) {
                    ZekeyButton(
                        text = stringResource(R.string.acct_get_premium),
                        onClick = onGetPremium,
                        variant = ZekeyButtonVariant.Tonal,
                        size = ZekeyButtonSize.S,
                        leadingIcon = painterResource(ImeR.drawable.zk_ic_crown),
                    )
                }
            }
            val allowance = state.allowance
            if (allowance != null || state.credits != null) HorizontalDivider(color = colors.borderSubtle)
            if (allowance != null) {
                // The AI gradient: this meter measures AI use (U-R2).
                Meter(value = allowance.remaining, max = allowance.limit, ai = true, label = stringResource(R.string.acct_ai_today))
            }
            if (state.credits != null) {
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12)) {
                    Text(stringResource(R.string.acct_ai_credits), style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    Text(
                        NumberFormat.getIntegerInstance().format(state.credits),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                }
            }
            if (AccountPlan.rewardedVisible(rewarded) && rewarded != null) {
                ZekeyButton(
                    text = stringResource(R.string.rewarded_credits_title),
                    onClick = onEarnCredits,
                    variant = ZekeyButtonVariant.Secondary,
                    leadingIcon = painterResource(ImeR.drawable.zk_ic_gift),
                    loading = rewarded.busy,
                    modifier = Modifier.fillMaxWidth().testTag(ACCOUNT_EARN_TAG),
                )
                val note = rewarded.error ?: rewarded.message
                if (note != null) {
                    Text(
                        stringResource(rewardStateTextRes(note)),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (rewarded.error != null) colors.danger else colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun LinksCard(links: AccountLinks, registered: Boolean) {
    data class Item(val title: String, val summary: String, val icon: Int, val key: String?, val onClick: () -> Unit)
    val items = buildList {
        links.onPlans?.let { add(Item(stringResource(R.string.acct_menu_plans), stringResource(R.string.plans_account_summary), ImeR.drawable.zk_ic_crown, SettingsKeys.ACCOUNT_PLANS, it)) }
        if (registered) links.onCreditHistory?.let {
            add(Item(stringResource(R.string.acct_menu_history), stringResource(R.string.acct_menu_history_summary), ImeR.drawable.zk_ic_clock, null, it))
        }
        links.onPasswordBackup?.let { add(Item(stringResource(R.string.acct_menu_backup), stringResource(R.string.acct_menu_backup_summary), ImeR.drawable.zk_ic_lock, null, it)) }
        links.onPrivacy?.let {
            add(Item(stringResource(R.string.settings_privacy_data_title), stringResource(R.string.settings_privacy_data_summary), ImeR.drawable.zk_ic_shield, null, it))
        }
    }
    if (items.isEmpty()) return
    GroupedCard {
        items.forEachIndexed { index, item ->
            ListRow(
                title = item.title,
                subtitle = item.summary,
                leadingIcon = painterResource(item.icon),
                trailing = ListRowTrailing.Chevron,
                onClick = item.onClick,
                showDivider = index < items.lastIndex,
                modifier = if (item.key != null) Modifier.settingsRow(item.key) else Modifier,
            )
        }
    }
}
