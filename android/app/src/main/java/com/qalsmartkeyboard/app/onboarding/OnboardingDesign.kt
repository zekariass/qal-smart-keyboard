package com.qalsmartkeyboard.app.onboarding

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.ime.R as ImeR

/** Fixed onboarding palette from images/setup-journey.png: a branded dark surface regardless of the keyboard theme. */
internal object OnboardingColors {
    val Background = Color(0xFF09080F)
    val Surface = Color(0xFF12101B)
    val Card = Color(0xFF191623)
    val Primary = Color(0xFF8B35F0)
    val PrimaryEnd = Color(0xFFB545F2)
    val Accent = Color(0xFFC77DFF)
    val Text = Color(0xFFFFFFFF)
    val TextMuted = Color(0xFFAAA5B8)
    val Border = Color(0xFF302A3C)
    val Disabled = Color(0xFF292433)
    val Success = Color(0xFF22C55E)
    val Error = Color(0xFFEF4444)
    val ErrorSurface = Color(0xFF351923)
    val SuccessSurface = Color(0xFF10251B)
}

internal fun onboardingButtonBrush(): Brush = Brush.horizontalGradient(listOf(OnboardingColors.Primary, OnboardingColors.PrimaryEnd))

/** The onboarding primary action: rounded, full-height, and filled with the purple brand gradient. */
@Composable
internal fun ZekeyPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: Int? = null,
    trailingIcon: Int? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = OnboardingColors.Text,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = OnboardingColors.TextMuted,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 52.dp).clip(shape)
            .then(if (enabled) Modifier.background(onboardingButtonBrush()) else Modifier.background(OnboardingColors.Disabled)),
    ) {
        leadingIcon?.let {
            Icon(painterResource(it), contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(9.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        trailingIcon?.let {
            Spacer(Modifier.width(8.dp))
            Icon(painterResource(it), contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

/** Secondary navigation action: dark pill with a quiet border, matching the reference's Back button. */
@Composable
internal fun ZekeySecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: Int? = null,
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, OnboardingColors.Border),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = OnboardingColors.Card,
            contentColor = OnboardingColors.Text,
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 52.dp),
    ) {
        leadingIcon?.let {
            Icon(painterResource(it), contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

/** Large centred step artwork; [badge] adds the small green completion dot used in the reference. */
@Composable
internal fun ZekeyHeroIcon(icon: Int, modifier: Modifier = Modifier, badge: Boolean = false) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val transition = rememberInfiniteTransition(label = "hero_pulse")
        val pulse by transition.animateFloat(
            initialValue = 0.98f,
            targetValue = 1.035f,
            animationSpec = infiniteRepeatable(animation = tween(1500), repeatMode = RepeatMode.Reverse),
            label = "hero_scale",
        )
        Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = OnboardingColors.Accent,
                modifier = Modifier.size(76.dp).graphicsLayer {
                    scaleX = pulse
                    scaleY = pulse
                    translationY = (1f - pulse) * 14f
                },
            )
            if (badge) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 8.dp)
                        .size(32.dp).clip(CircleShape).background(OnboardingColors.Success)
                        .border(3.dp, OnboardingColors.Background, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(ImeR.drawable.zk_ic_check), contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

/** The purple application mark drawn in Compose: keyboard glyph in a gradient tile with the Zekey wordmark. */
@Composable
internal fun ZekeyLogo(modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(22.dp))
            .size(86.dp)
            .background(Brush.verticalGradient(listOf(OnboardingColors.PrimaryEnd, OnboardingColors.Primary)))
            .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(22.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(R.drawable.ic_onb_keyboard_outline), contentDescription = null, tint = Color.White, modifier = Modifier.size(35.dp))
        Text("Zekey", color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun ZekeyScreenIntro(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit,
) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        artwork()
        Spacer(Modifier.height(16.dp))
        Text(
            title,
            color = OnboardingColors.Text,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(9.dp))
        Text(body, color = OnboardingColors.TextMuted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}

/** Green/red state card. The text carries the state for accessibility; the icon is decorative. */
@Composable
internal fun ZekeyStatusCard(ok: Boolean, text: String, modifier: Modifier = Modifier) {
    val color = if (ok) OnboardingColors.Success else OnboardingColors.Error
    Row(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (ok) OnboardingColors.SuccessSurface else OnboardingColors.ErrorSurface)
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (ok) ImeR.drawable.zk_ic_check else ImeR.drawable.zk_ic_x),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.width(11.dp))
        Text(text, color = if (ok) OnboardingColors.Text else Color(0xFFFFB4C0), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun ZekeyInfoNote(text: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(painterResource(ImeR.drawable.zk_ic_info), contentDescription = null, tint = OnboardingColors.TextMuted, modifier = Modifier.padding(top = 2.dp).size(17.dp))
        Spacer(Modifier.width(9.dp))
        Text(text, color = OnboardingColors.TextMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun onboardingTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = OnboardingColors.Text,
    unfocusedTextColor = OnboardingColors.Text,
    cursorColor = OnboardingColors.Accent,
    focusedContainerColor = OnboardingColors.Surface,
    unfocusedContainerColor = OnboardingColors.Surface,
    focusedBorderColor = OnboardingColors.Accent,
    unfocusedBorderColor = OnboardingColors.Border,
    focusedLabelColor = OnboardingColors.Accent,
    unfocusedLabelColor = OnboardingColors.TextMuted,
    focusedPlaceholderColor = OnboardingColors.TextMuted.copy(alpha = 0.72f),
    unfocusedPlaceholderColor = OnboardingColors.TextMuted.copy(alpha = 0.72f),
)
