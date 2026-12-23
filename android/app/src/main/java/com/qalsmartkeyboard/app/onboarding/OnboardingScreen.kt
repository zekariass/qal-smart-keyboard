package com.qalsmartkeyboard.app.onboarding

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.home.HomeFixes
import com.qalsmartkeyboard.app.home.HomeIssue
import com.qalsmartkeyboard.app.home.runSystemFix
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonSize
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.components.ZekeyIcons
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

const val ONB_PRIMARY_TAG = "onb_primary"
const val ONB_SKIP_TAG = "onb_skip"
const val ONB_BACK_TAG = "onb_back"
const val ONB_PRIVACY_TAG = "onb_privacy_link"

/** Opens Android's keyboard settings or its keyboard picker: the same fixes as Home's status card. */
@Composable
internal fun rememberTurnOnLauncher(): (TurnOnAction) -> Unit {
    val context = LocalContext.current
    return { action ->
        when (action) {
            TurnOnAction.ENABLE -> runSystemFix(context, HomeFixes.of(HomeIssue.NOT_ENABLED, context.packageName))
            TurnOnAction.SWITCH -> runSystemFix(context, HomeFixes.of(HomeIssue.NOT_SELECTED, context.packageName))
            TurnOnAction.CONTINUE -> Unit
        }
    }
}

/** Opens the privacy notice in the browser (a missing browser never crashes the flow). */
internal fun openPrivacyNotice(context: Context) {
    val url = context.getString(R.string.privacy_notice_url)
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) { }
}

/**
 * First-run setup (U3.2, Figma page 07): a welcome, then three steps: turn Zekey on, pick the languages, try it. The
 * screen only draws [state] and reports what the person did; the keyboard facts and the saved choices live in
 * [OnboardingModel]. Skip is on every counted step and ends setup the way it always did (it never marks Zekey as on).
 * Setup follows the app's light or dark theme.
 */
@Composable
fun OnboardingScreen(
    state: OnboardingState,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onEdit: ((LanguageDraft) -> LanguageDraft) -> Unit,
    onReturnToKeyboardSetup: () -> Unit,
    modifier: Modifier = Modifier,
    /** The single button of the keyboard step: open Android's keyboard list or its picker. */
    onTurnOn: (TurnOnAction) -> Unit = rememberTurnOnLauncher(),
    onOpenPrivacy: () -> Unit = LocalContext.current.let { context -> { openPrivacyNotice(context) } },
) {
    val colors = ZekeyTheme.colors
    BackHandler(enabled = state.step != OnboardingStep.WELCOME, onBack = onBack)

    Column(
        modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        if (state.step != OnboardingStep.WELCOME) {
            StepHeader(state.step, onBack = onBack, onSkip = onSkip)
        }

        // One scroll position per step: the next step starts at the top, not where the previous one was scrolled to.
        val stepScroll = key(state.step) { rememberScrollState() }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(stepScroll).padding(horizontal = ZekeySpacing.s20),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16),
        ) {
            AnimatedContent(
                targetState = state.step,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val enter = slideInHorizontally(tween(280)) { width -> if (forward) width / 3 else -width / 3 } + fadeIn(tween(220))
                    val exit = slideOutHorizontally(tween(240)) { width -> if (forward) -width / 3 else width / 3 } + fadeOut(tween(180))
                    enter togetherWith exit
                },
                label = "onboarding_step",
                modifier = Modifier.fillMaxWidth(),
            ) { step ->
                Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16), modifier = Modifier.fillMaxWidth()) {
                    when (step) {
                        OnboardingStep.WELCOME -> WelcomeStep()
                        OnboardingStep.TURN_ON -> TurnOnStep(state.ime)
                        OnboardingStep.LANGUAGES -> LanguagesStep(state.draft, onEdit)
                        OnboardingStep.TRY_IT -> TryItStep(state, onReturnToKeyboardSetup)
                    }
                }
            }
            Box(Modifier.height(ZekeySpacing.s4))
        }

        HorizontalDivider(color = colors.borderSubtle)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = ZekeySpacing.s20, vertical = ZekeySpacing.s12),
            verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s4),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val turnOn = OnboardingFlow.turnOnAction(state.ime)
            val label = when (state.step) {
                OnboardingStep.WELCOME -> stringResource(R.string.onb_get_started)
                OnboardingStep.TURN_ON -> stringResource(
                    when (turnOn) {
                        TurnOnAction.ENABLE -> R.string.onb_enable_button
                        TurnOnAction.SWITCH -> R.string.onb_select_button
                        TurnOnAction.CONTINUE -> R.string.onb_continue
                    },
                )
                OnboardingStep.LANGUAGES -> stringResource(R.string.onb_continue)
                OnboardingStep.TRY_IT -> stringResource(R.string.onb_finish)
            }
            ZekeyButton(
                text = label,
                onClick = {
                    // The keyboard step's one button does the next thing: a system screen until both switches are on, then it continues.
                    if (state.step == OnboardingStep.TURN_ON && turnOn != TurnOnAction.CONTINUE) onTurnOn(turnOn) else onNext()
                },
                enabled = state.step != OnboardingStep.TRY_IT || state.canContinue,
                modifier = Modifier.fillMaxWidth().testTag(ONB_PRIMARY_TAG),
            )
            if (state.step == OnboardingStep.WELCOME) {
                val linkDescription = stringResource(R.string.onb_privacy_link_description)
                ZekeyButton(
                    text = stringResource(R.string.onb_privacy_link),
                    onClick = onOpenPrivacy,
                    variant = ZekeyButtonVariant.Ghost,
                    size = ZekeyButtonSize.S,
                    modifier = Modifier.testTag(ONB_PRIVACY_TAG).semantics { contentDescription = linkDescription },
                )
            }
        }
    }
}

/** Back, "Step N of 3" with its progress, and Skip. */
@Composable
private fun StepHeader(step: OnboardingStep, onBack: () -> Unit, onSkip: () -> Unit) {
    val colors = ZekeyTheme.colors
    val number = step.number
    Column(Modifier.fillMaxWidth().padding(horizontal = ZekeySpacing.s4)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag(ONB_BACK_TAG)) {
                Icon(ZekeyIcons.Back.painter(), contentDescription = stringResource(R.string.onb_back), tint = colors.iconDefault)
            }
            Text(
                stringResource(R.string.onb_step_progress, number, OnboardingStep.COUNTED),
                color = colors.textSecondary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            val skipDescription = stringResource(R.string.onb_skip_description)
            ZekeyButton(
                text = stringResource(R.string.onb_skip_short),
                onClick = onSkip,
                variant = ZekeyButtonVariant.Ghost,
                size = ZekeyButtonSize.S,
                modifier = Modifier.testTag(ONB_SKIP_TAG).semantics { contentDescription = skipDescription },
            )
        }
        val progress = stringResource(R.string.onb_progress_description, number, OnboardingStep.COUNTED)
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = ZekeySpacing.s16)
                .clearAndSetSemantics { contentDescription = progress },
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s6),
        ) {
            repeat(OnboardingStep.COUNTED) { index ->
                Box(
                    Modifier.weight(1f).height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (index < number) colors.accent else colors.borderSubtle),
                )
            }
        }
        Box(Modifier.height(ZekeySpacing.s8))
    }
}
