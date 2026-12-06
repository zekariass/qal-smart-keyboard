package com.qalsmartkeyboard.app.onboarding

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import com.qalsmartkeyboard.app.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

private fun languageNameRes(code: String): Int = when (code) {
    "am" -> R.string.lang_am
    "ti" -> R.string.lang_ti
    "om" -> R.string.lang_om
    "ar" -> R.string.lang_ar
    else -> R.string.lang_en
}

private fun launch(context: Context, intent: Intent) {
    // Settings screens and browsers can be missing on unusual devices; never crash the flow.
    try { context.startActivity(intent) } catch (_: Exception) { }
}

/**
 * First-run flow in the fixed Zekey dark style (images/setup-journey.png). The content scrolls on small
 * screens and with large text; the progress header and navigation actions stay visible at the edges.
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
    /** The optional sign-in step (A2.2); provided by the host, which owns the sign-in view model. */
    accountContent: @Composable () -> Unit = {},
) {
    val steps = OnboardingStep.entries
    val total = steps.size
    val position = state.step.ordinal + 1
    BackHandler(enabled = state.step != OnboardingStep.PRIVACY, onBack = onBack)

    Column(
        modifier.fillMaxSize()
            .background(OnboardingColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.onb_step_progress, position, total),
                color = OnboardingColors.Text,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            val skipDescription = stringResource(R.string.onb_skip_description)
            TextButton(onClick = onSkip, modifier = Modifier.semantics { contentDescription = skipDescription }) {
                Text(stringResource(R.string.onb_skip), color = OnboardingColors.Accent, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        }

        SegmentedProgress(position, total)

        // One scroll position per step: the next step starts at the top, not where the previous one was scrolled to.
        val stepScroll = key(state.step) { rememberScrollState() }
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(stepScroll)
                .padding(horizontal = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            AnimatedContent(
                targetState = state.step,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val enter = slideInHorizontally(animationSpec = tween(280)) { width -> if (forward) width / 3 else -width / 3 } + fadeIn(tween(220))
                    val exit = slideOutHorizontally(animationSpec = tween(240)) { width -> if (forward) -width / 3 else width / 3 } + fadeOut(tween(180))
                    enter togetherWith exit
                },
                label = "onboarding_step",
                modifier = Modifier.fillMaxWidth(),
            ) { step ->
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    when (step) {
                        OnboardingStep.PRIVACY -> PrivacyStep()
                        OnboardingStep.FEATURE_LANGUAGE -> FeatureLanguageStep()
                        OnboardingStep.FEATURE_PASSWORDS -> FeaturePasswordsStep()
                        OnboardingStep.FEATURE_CREATIVE -> FeatureCreativeStep()
                        OnboardingStep.FEATURE_TOOLS -> FeatureToolsStep()
                        OnboardingStep.ENABLE -> EnableStep(state.ime)
                        OnboardingStep.SELECT -> SelectStep(state.ime)
                        OnboardingStep.LANGUAGES -> LanguagesStep(state.draft, onEdit)
                        OnboardingStep.ACCOUNT -> AccountStep(accountContent)
                        OnboardingStep.TUTORIAL -> TutorialStep(state, onReturnToKeyboardSetup)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        HorizontalDivider(color = OnboardingColors.Border)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = if (state.step == OnboardingStep.PRIVACY) Arrangement.Center else Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val finalStep = state.step == OnboardingStep.TUTORIAL
            if (state.step != OnboardingStep.PRIVACY) {
                ZekeySecondaryButton(
                    stringResource(R.string.onb_back),
                    onBack,
                    modifier = Modifier.weight(1f),
                    leadingIcon = R.drawable.ic_settings_arrow_back,
                )
                ZekeyPrimaryButton(
                    stringResource(if (finalStep) R.string.onb_finish else R.string.onb_continue),
                    onNext,
                    modifier = Modifier.weight(1f),
                    enabled = state.canContinue,
                    trailingIcon = if (finalStep) R.drawable.ic_settings_check else R.drawable.ic_settings_arrow_forward,
                )
            } else {
                ZekeyPrimaryButton(
                    stringResource(R.string.onb_continue),
                    onNext,
                    modifier = Modifier.fillMaxWidth(0.68f),
                    enabled = state.canContinue,
                    trailingIcon = R.drawable.ic_settings_arrow_forward,
                )
            }
        }
    }
}

@Composable
private fun SegmentedProgress(position: Int, total: Int) {
    val description = stringResource(R.string.onb_progress_description, position, total)
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(total) { index ->
            val active = index < position
            val color by animateColorAsState(
                targetValue = if (active) OnboardingColors.Primary else OnboardingColors.Border,
                animationSpec = tween(260),
                label = "progress_segment",
            )
            Box(
                Modifier.weight(1f).height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(color),
            )
        }
    }
}

@Composable
private fun PrivacyStep() {
    val context = LocalContext.current
    val url = stringResource(R.string.privacy_notice_url)
    ZekeyScreenIntro(
        stringResource(R.string.onb_welcome_title),
        stringResource(R.string.onb_welcome_intro),
        artwork = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ZekeyLogo() }
        },
    )
    PrivacyCard()
    val linkDescription = stringResource(R.string.onb_privacy_link_description)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        TextButton(
            onClick = { launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(url))) },
            modifier = Modifier.semantics { contentDescription = linkDescription },
        ) {
            Icon(painterResource(R.drawable.ic_vault_open_in_new), contentDescription = null, tint = OnboardingColors.Accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                stringResource(R.string.onb_privacy_link),
                color = OnboardingColors.Accent,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.Underline,
            )
        }
    }
}

@Composable
private fun PrivacyCard() {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(OnboardingColors.Card)
            .border(1.dp, OnboardingColors.Border, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_settings_shield), contentDescription = null, tint = OnboardingColors.Accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.onb_privacy_title),
                color = OnboardingColors.Text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
        }
        PrivacyPoint(R.string.onb_privacy_offline)
        PrivacyPoint(R.string.onb_privacy_no_account)
        PrivacyPoint(R.string.onb_privacy_keystrokes)
    }
}

@Composable
private fun PrivacyPoint(text: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_settings_check), contentDescription = null, tint = OnboardingColors.Success, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(text), color = OnboardingColors.Text, style = MaterialTheme.typography.bodyMedium)
    }
}


@Composable
private fun FeatureLanguageStep() {
    FeatureStep(
        title = stringResource(R.string.onb_feature_language_title),
        body = stringResource(R.string.onb_feature_language_body),
        primaryIcon = R.drawable.ic_settings_translate,
        satelliteIcons = listOf(R.drawable.ic_settings_text_fields, R.drawable.ic_onb_globe_outline, R.drawable.ic_settings_language),
        points = listOf(
            R.drawable.ic_settings_text_fields to R.string.onb_feature_language_point_phonetic,
            R.drawable.ic_settings_translate to R.string.onb_feature_language_point_translate,
            R.drawable.ic_onb_globe_outline to R.string.onb_feature_language_point_switch,
        ),
    )
}

@Composable
private fun FeaturePasswordsStep() {
    FeatureStep(
        title = stringResource(R.string.onb_feature_passwords_title),
        body = stringResource(R.string.onb_feature_passwords_body),
        primaryIcon = R.drawable.ic_vault_lock,
        satelliteIcons = listOf(R.drawable.ic_vault_key, R.drawable.ic_settings_shield, R.drawable.ic_vault_eye_off),
        points = listOf(
            R.drawable.ic_vault_lock to R.string.onb_feature_passwords_point_manager,
            R.drawable.ic_settings_shield to R.string.onb_feature_passwords_point_private,
        ),
    )
}

@Composable
private fun FeatureCreativeStep() {
    FeatureStep(
        title = stringResource(R.string.onb_feature_creative_title),
        body = stringResource(R.string.onb_feature_creative_body),
        primaryIcon = R.drawable.ic_onb_draw,
        satelliteIcons = listOf(R.drawable.ic_onb_qr, R.drawable.ic_pw_sparkle, R.drawable.ic_send),
        points = listOf(
            R.drawable.ic_onb_draw to R.string.onb_feature_creative_point_draw,
            R.drawable.ic_onb_qr to R.string.onb_feature_creative_point_qr,
            R.drawable.ic_pw_sparkle to R.string.onb_feature_creative_point_art,
        ),
    )
}

@Composable
private fun FeatureToolsStep() {
    FeatureStep(
        title = stringResource(R.string.onb_feature_tools_title),
        body = stringResource(R.string.onb_feature_tools_body),
        primaryIcon = R.drawable.ic_onb_calculator,
        satelliteIcons = listOf(R.drawable.ic_onb_units, R.drawable.ic_settings_tune, R.drawable.ic_settings_book),
        points = listOf(
            R.drawable.ic_onb_calculator to R.string.onb_feature_tools_point_calculator,
            R.drawable.ic_onb_units to R.string.onb_feature_tools_point_units,
        ),
    )
}

/** One animated feature introduction: a pulsing centre glyph, orbiting tool icons and compact factual examples. */
@Composable
private fun FeatureStep(
    title: String,
    body: String,
    primaryIcon: Int,
    satelliteIcons: List<Int>,
    points: List<Pair<Int, Int>>,
) {
    ZekeyScreenIntro(
        title,
        body,
        artwork = { FeatureOrbit(primaryIcon, satelliteIcons) },
    )
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(OnboardingColors.Card)
            .border(1.dp, OnboardingColors.Border, RoundedCornerShape(18.dp))
            .padding(horizontal = 15.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        points.forEach { (icon, text) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(OnboardingColors.Primary.copy(alpha = 0.24f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(icon), contentDescription = null, tint = OnboardingColors.Accent, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(11.dp))
                Text(stringResource(text), color = OnboardingColors.Text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun FeatureOrbit(primaryIcon: Int, satelliteIcons: List<Int>) {
    val transition = rememberInfiniteTransition(label = "feature_orbit")
    val orbitPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(animation = tween(4300, easing = LinearEasing), repeatMode = RepeatMode.Restart),
        label = "orbit_phase",
    )
    val pulse by transition.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(animation = tween(1450), repeatMode = RepeatMode.Reverse),
        label = "centre_pulse",
    )
    Box(Modifier.fillMaxWidth().padding(vertical = 3.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(146.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(88.dp)
                    .graphicsLayer { scaleX = pulse; scaleY = pulse }
                    .clip(RoundedCornerShape(27.dp))
                    .background(onboardingButtonBrush())
                    .border(1.dp, OnboardingColors.Accent.copy(alpha = 0.55f), RoundedCornerShape(27.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(primaryIcon), contentDescription = null, tint = OnboardingColors.Text, modifier = Modifier.size(41.dp))
            }
            satelliteIcons.forEachIndexed { index, icon ->
                val angle = orbitPhase + index * (2f * PI / satelliteIcons.size).toFloat()
                val x = (cos(angle.toDouble()).toFloat() * 51f).dp
                val y = (sin(angle.toDouble()).toFloat() * 51f).dp
                Box(
                    Modifier.align(Alignment.Center)
                        .offset(x = x, y = y)
                        .size(35.dp)
                        .clip(CircleShape)
                        .background(OnboardingColors.Surface)
                        .border(1.dp, OnboardingColors.Accent.copy(alpha = 0.48f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(icon), contentDescription = null, tint = OnboardingColors.Accent, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun EnableStep(ime: ImeStatus) {
    val context = LocalContext.current
    ZekeyScreenIntro(
        stringResource(R.string.onb_enable_title),
        stringResource(R.string.onb_enable_body),
        artwork = { ZekeyHeroIcon(R.drawable.ic_onb_setup_outline) },
    )
    Spacer(Modifier.height(4.dp))
    ZekeyStatusCard(
        ime.enabled,
        stringResource(if (ime.enabled) R.string.onb_enable_status_on else R.string.onb_enable_status_off),
    )
    ZekeyPrimaryButton(
        stringResource(R.string.onb_enable_button),
        onClick = { launch(context, Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
        modifier = Modifier.fillMaxWidth(),
        leadingIcon = R.drawable.ic_vault_open_in_new,
    )
    ZekeyInfoNote(stringResource(R.string.onb_enable_warning))
}

@Composable
private fun SelectStep(ime: ImeStatus) {
    val context = LocalContext.current
    ZekeyScreenIntro(
        stringResource(R.string.onb_select_title),
        stringResource(R.string.onb_select_body),
        artwork = { ZekeyHeroIcon(R.drawable.ic_onb_keyboard_outline, badge = ime.selected) },
    )
    Spacer(Modifier.height(4.dp))
    ZekeyStatusCard(
        ime.selected,
        stringResource(if (ime.selected) R.string.onb_select_status_on else R.string.onb_select_status_off),
    )
    ZekeyPrimaryButton(
        stringResource(R.string.onb_select_button),
        onClick = {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        },
        modifier = Modifier.fillMaxWidth(),
        leadingIcon = R.drawable.ic_vault_open_in_new,
    )
}

private val LanguageRowSpacing = 16.dp

@Composable
private fun LanguagesStep(draft: LanguageDraft, onEdit: ((LanguageDraft) -> LanguageDraft) -> Unit) {
    ZekeyScreenIntro(
        stringResource(R.string.onb_lang_title),
        stringResource(R.string.onb_lang_body),
        artwork = { ZekeyHeroIcon(R.drawable.ic_onb_globe_outline) },
    )
    Spacer(Modifier.height(2.dp))

    val spacingPx = with(LocalDensity.current) { LanguageRowSpacing.toPx() }
    var rowHeightPx by remember { mutableStateOf(0) }
    val pitchPx = rowHeightPx + spacingPx
    var draggingCode by remember { mutableStateOf<String?>(null) }
    var dragStartIndex by remember { mutableStateOf(0) }
    var dragTargetIndex by remember { mutableStateOf(0) }
    var dragOffset by remember { mutableStateOf(0f) }
    var settling by remember { mutableStateOf(false) }
    var settleToken by remember { mutableStateOf(0) }
    var pendingMove by remember { mutableStateOf<Pair<String, Int>?>(null) }

    // Keep the underlying order stable while dragging, then commit the final position atomically.
    val pending = pendingMove
    LaunchedEffect(settleToken) {
        if (settleToken == 0) return@LaunchedEffect
        delay(180)
        pending?.let { (code, target) ->
            onEdit { d -> d.moveTo(code, target) }
        }
        draggingCode = null
        settling = false
        dragOffset = 0f
        pendingMove = null
    }

    fun shiftForIndex(index: Int): Float {
        if (draggingCode == null) return 0f
        val start = dragStartIndex
        val target = dragTargetIndex
        return when {
            target > start && index in (start + 1)..target -> -pitchPx
            target < start && index in target until start -> pitchPx
            else -> 0f
        }
    }

    fun startDrag(code: String, index: Int) {
        if (settling) return
        draggingCode = code
        dragStartIndex = index
        dragTargetIndex = index
        dragOffset = 0f
    }

    fun applyDrag(code: String, amount: Float) {
        if (draggingCode != code || settling || pitchPx <= 0f) return
        val maximumDown = (draft.order.lastIndex - dragStartIndex) * pitchPx
        val maximumUp = -dragStartIndex * pitchPx
        val resistance = pitchPx * 0.25f
        dragOffset = (dragOffset + amount).coerceIn(maximumUp - resistance, maximumDown + resistance)
        dragTargetIndex = (dragStartIndex + (dragOffset / pitchPx).roundToInt()).coerceIn(0, draft.order.lastIndex)
    }

    fun finishDrag(code: String) {
        if (draggingCode != code || settling) return
        val target = dragTargetIndex
        pendingMove = if (target != dragStartIndex) code to target else null
        dragOffset = (target - dragStartIndex) * pitchPx
        settling = true
        settleToken += 1
    }

    Column(verticalArrangement = Arrangement.spacedBy(LanguageRowSpacing)) {
        draft.order.forEachIndexed { index, code ->
            key(code) {
                LanguageRow(
                    code = code,
                    selected = code in draft.enabled,
                    selectionEnabled = !(code in draft.enabled && draft.enabled.size <= 1),
                    primary = code == draft.primary,
                    canMoveUp = index > 0,
                    canMoveDown = index < draft.order.lastIndex,
                    dragOffset = if (draggingCode == code) dragOffset else 0f,
                    targetShift = shiftForIndex(index),
                    dragActive = draggingCode != null,
                    dragging = draggingCode == code,
                    settling = settling,
                    onHeightChanged = { height -> rowHeightPx = maxOf(rowHeightPx, height) },
                    onToggle = { onEdit { d -> d.toggle(code) } },
                    onMove = { delta -> onEdit { d -> d.move(code, delta) } },
                    onDragStart = { startDrag(code, index) },
                    onDrag = { amount -> applyDrag(code, amount) },
                    onDragEnd = { finishDrag(code) },
                )
            }
        }
    }
}

@Composable
private fun LanguageRow(
    code: String,
    selected: Boolean,
    selectionEnabled: Boolean,
    primary: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    dragOffset: Float,
    targetShift: Float,
    dragActive: Boolean,
    dragging: Boolean,
    settling: Boolean,
    onHeightChanged: (Int) -> Unit,
    onToggle: () -> Unit,
    onMove: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val name = stringResource(languageNameRes(code))
    val upDescription = stringResource(R.string.onb_lang_up_description, name)
    val downDescription = stringResource(R.string.onb_lang_down_description, name)
    val shape = RoundedCornerShape(13.dp)
    val animatedShift by animateFloatAsState(
        targetValue = targetShift,
        animationSpec = if (dragActive) tween(durationMillis = 160) else snap(),
    )
    val visualDragOffset by animateFloatAsState(
        targetValue = if (dragging) dragOffset else 0f,
        animationSpec = when {
            dragging && settling -> tween(durationMillis = 160)
            else -> snap()
        },
    )

    Row(
        Modifier.fillMaxWidth()
            .zIndex(if (dragging) 1f else 0f)
            .onSizeChanged { onHeightChanged(it.height) }
            .heightIn(min = 57.dp)
            .graphicsLayer {
                translationY = visualDragOffset + animatedShift
                scaleX = if (dragging) 1.018f else 1f
                scaleY = if (dragging) 1.018f else 1f
            }
            .clip(shape)
            .background(OnboardingColors.Card)
            .border(1.dp, if (dragging) OnboardingColors.Accent else if (selected) OnboardingColors.Primary.copy(alpha = 0.55f) else OnboardingColors.Border, shape)
            .selectable(selected = selected, enabled = selectionEnabled, role = Role.Checkbox, onClick = onToggle)
            .semantics {
                val up = if (canMoveUp) CustomAccessibilityAction(upDescription) { onMove(-1); true } else null
                val down = if (canMoveDown) CustomAccessibilityAction(downDescription) { onMove(1); true } else null
                customActions = listOfNotNull(up, down)
            }
            .padding(start = 5.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Checkbox(
                checked = selected,
                onCheckedChange = null,
                enabled = selectionEnabled,
                colors = CheckboxDefaults.colors(
                    checkedColor = OnboardingColors.Primary,
                    uncheckedColor = OnboardingColors.Border,
                    disabledCheckedColor = OnboardingColors.Primary.copy(alpha = 0.55f),
                    disabledUncheckedColor = OnboardingColors.Border,
                    checkmarkColor = OnboardingColors.Text,
                ),
            )
        }
        Text(
            name,
            color = if (selectionEnabled) OnboardingColors.Text else OnboardingColors.TextMuted,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).padding(start = 5.dp),
        )
        if (primary) {
            Box(
                Modifier.clip(RoundedCornerShape(8.dp))
                    .background(OnboardingColors.Primary)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(stringResource(R.string.onb_lang_first_badge), color = OnboardingColors.Text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(7.dp))
        }
        ReorderHandle(
            name,
            onDragStart = onDragStart,
            onDrag = onDrag,
            onDragEnd = onDragEnd,
        )
    }
}

/** Drag reorder for touch users; TalkBack move-up/move-down actions live on the focusable row. */
@Composable
private fun ReorderHandle(
    languageName: String,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    val currentOnDragStart = rememberUpdatedState(onDragStart)
    val currentOnDrag = rememberUpdatedState(onDrag)
    val currentOnDragEnd = rememberUpdatedState(onDragEnd)
    Column(
        Modifier.size(48.dp)
            .clearAndSetSemantics { }
            // Consume plain taps in the handle so they do not fall through to the row checkbox.
            .pointerInput(languageName) {
                detectTapGestures(onTap = {})
            }
            .pointerInput(languageName) {
                detectVerticalDragGestures(
                    onDragStart = {
                        dragging = true
                        currentOnDragStart.value()
                    },
                    onDragEnd = {
                        dragging = false
                        currentOnDragEnd.value()
                    },
                    onDragCancel = {
                        dragging = false
                        currentOnDragEnd.value()
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDrag.value(dragAmount)
                    },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        repeat(3) { line ->
            Box(
                Modifier.width(18.dp).height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(if (dragging) OnboardingColors.Accent else OnboardingColors.TextMuted),
            )
            if (line < 2) Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun AccountStep(accountContent: @Composable () -> Unit) {
    ZekeyScreenIntro(
        stringResource(R.string.onb_account_title),
        stringResource(R.string.onb_account_body),
        artwork = { ZekeyHeroIcon(R.drawable.ic_onb_account_outline) },
    )
    Spacer(Modifier.height(2.dp))
    accountContent()
}

@Composable
private fun TutorialStep(state: OnboardingState, onReturnToKeyboardSetup: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    ZekeyScreenIntro(
        stringResource(R.string.onb_tutorial_title),
        stringResource(R.string.onb_tutorial_body),
        artwork = { ZekeyHeroIcon(R.drawable.ic_onb_keyboard_outline, badge = state.ime.enabled && state.ime.selected) },
    )
    val missing = when {
        !state.ime.enabled -> stringResource(R.string.onb_tutorial_missing_enabled)
        !state.ime.selected -> stringResource(R.string.onb_tutorial_missing_selected)
        else -> null
    }
    if (missing != null) {
        ZekeyStatusCard(false, missing)
        ZekeySecondaryButton(
            stringResource(R.string.onb_return_to_keyboard_setup),
            onReturnToKeyboardSetup,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = R.drawable.ic_settings_arrow_back,
        )
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text(stringResource(R.string.onb_tutorial_field_label)) },
        shape = RoundedCornerShape(14.dp),
        colors = onboardingTextFieldColors(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    )
    TipsCard()
}

@Composable
private fun TipsCard() {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(OnboardingColors.Card)
            .border(1.dp, OnboardingColors.Border, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_pw_sparkle), contentDescription = null, tint = OnboardingColors.Accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(9.dp))
            Text(
                stringResource(R.string.onb_tips_title),
                color = OnboardingColors.Text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
        }
        listOf(
            R.string.onb_tip_phonetic,
            R.string.onb_tip_fidel,
            R.string.onb_tip_globe_tap,
            R.string.onb_tip_abc,
            R.string.onb_tip_punctuation,
        ).forEach { tip ->
            Row(verticalAlignment = Alignment.Top) {
                Text("•", color = OnboardingColors.Accent, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(tip), color = OnboardingColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
