package com.qalsmartkeyboard.app.passwordmanager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.GroupedCard
import com.qalsmartkeyboard.app.ui.components.ListRow
import com.qalsmartkeyboard.app.ui.components.ListRowTrailing
import com.qalsmartkeyboard.app.ui.components.SliderCard
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonSize
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import kotlin.math.roundToInt
import com.qalsmartkeyboard.ime.R as ImeR

/** What a character of a generated password is, for the colour coding: letters plain, digits blue, symbols violet. */
internal enum class PasswordCharKind { LETTER, DIGIT, SYMBOL }

internal object PasswordColouring {
    fun kindOf(c: Char): PasswordCharKind = when {
        c.isDigit() -> PasswordCharKind.DIGIT
        c.isLetter() -> PasswordCharKind.LETTER
        else -> PasswordCharKind.SYMBOL
    }

    /** [password] with every digit in [digit] and every symbol in [symbol]; the text itself is unchanged. */
    fun annotate(password: String, letter: Color, digit: Color, symbol: Color): AnnotatedString = buildAnnotatedString {
        for (c in password) {
            val colour = when (kindOf(c)) {
                PasswordCharKind.LETTER -> letter
                PasswordCharKind.DIGIT -> digit
                PasswordCharKind.SYMBOL -> symbol
            }
            withStyle(SpanStyle(color = colour)) { append(c) }
        }
    }
}

internal const val GENERATOR_MIN_LENGTH = 12
internal const val GENERATOR_MAX_LENGTH = 64

/**
 * The password generator (frame 33:698), shown over the add and edit form. The password is large and colour-coded so it can be
 * read aloud or typed on another device; its strength updates live; the length is a slider with the number shown. The
 * settings are handed back through [onOptions] to be remembered (nothing secret in them); the password itself leaves only
 * through [onUse] or the clipboard (marked sensitive).
 */
@Composable
internal fun PasswordGeneratorScreen(
    generate: (PasswordGenerator.Options) -> String,
    saved: PasswordGenerator.Options,
    onOptions: (PasswordGenerator.Options) -> Unit,
    onUse: (String) -> Unit,
    onClose: () -> Unit,
) {
    var length by remember { mutableFloatStateOf(saved.length.coerceIn(GENERATOR_MIN_LENGTH, GENERATOR_MAX_LENGTH).toFloat()) }
    var uppercase by remember { mutableStateOf(saved.uppercase) }
    var lowercase by remember { mutableStateOf(saved.lowercase) }
    var numbers by remember { mutableStateOf(saved.numbers) }
    var symbols by remember { mutableStateOf(saved.symbols) }
    var ambiguous by remember { mutableStateOf(saved.excludeAmbiguous) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableIntStateOf(0) }
    val copy = rememberVaultCopier()
    // Back closes the generator, not the form under it.
    BackHandler(onBack = onClose)

    fun options() = PasswordGenerator.Options(length.roundToInt(), uppercase, lowercase, numbers, symbols, ambiguous)
    val anyClassSelected = uppercase || lowercase || numbers || symbols
    // The settings are remembered (nothing secret in them); "Regenerate" draws again with the same settings.
    LaunchedEffect(length.roundToInt(), uppercase, lowercase, numbers, symbols, ambiguous, again) {
        if (anyClassSelected) onOptions(options())
        password = if (anyClassSelected) runCatching { generate(options()) }.getOrDefault("") else ""
    }
    val letterColour = VaultColors.TextPrimary
    val digitColour = LocalVaultPalette.current.digit
    val symbolColour = LocalVaultPalette.current.symbol
    val coloured = remember(password, letterColour, digitColour, symbolColour) {
        PasswordColouring.annotate(password, letterColour, digitColour, symbolColour)
    }

    Column(Modifier.fillMaxSize()) {
        VaultHeader(stringResource(R.string.pm_generator_title), onClose)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = VaultColors.Surface,
                border = BorderStroke(1.dp, VaultColors.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        coloured,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 24.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                    VaultStrengthMeter(password, showTitle = false)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ZekeyButton(
                            stringResource(R.string.pm_regenerate), onClick = { again++ }, modifier = Modifier.weight(1f),
                            variant = ZekeyButtonVariant.Secondary, size = ZekeyButtonSize.M,
                            leadingIcon = painterResource(ImeR.drawable.zk_ic_refresh),
                        )
                        ZekeyButton(
                            stringResource(R.string.pm_copy), onClick = { if (password.isNotEmpty()) copy("password", password, true) },
                            modifier = Modifier.weight(1f), variant = ZekeyButtonVariant.Tonal, size = ZekeyButtonSize.M,
                            leadingIcon = painterResource(ImeR.drawable.zk_ic_copy), enabled = password.isNotEmpty(),
                        )
                    }
                }
            }
            SliderCard(
                title = stringResource(R.string.pmu_length),
                valueLabel = length.roundToInt().toString(),
                value = length,
                onValueChange = { length = it.roundToInt().toFloat() },
                valueRange = GENERATOR_MIN_LENGTH.toFloat()..GENERATOR_MAX_LENGTH.toFloat(),
            )
            GroupedCard {
                ListRow(stringResource(R.string.pmu_gen_uppercase), trailing = ListRowTrailing.Toggle(uppercase) { uppercase = it }, showDivider = true)
                ListRow(stringResource(R.string.pmu_gen_lowercase), trailing = ListRowTrailing.Toggle(lowercase) { lowercase = it }, showDivider = true)
                ListRow(stringResource(R.string.pmu_gen_numbers), trailing = ListRowTrailing.Toggle(numbers) { numbers = it }, showDivider = true)
                ListRow(stringResource(R.string.pmu_gen_symbols), trailing = ListRowTrailing.Toggle(symbols) { symbols = it }, showDivider = true)
                ListRow(
                    stringResource(R.string.pmu_gen_lookalikes), subtitle = stringResource(R.string.pmu_gen_lookalikes_hint),
                    trailing = ListRowTrailing.Toggle(ambiguous) { ambiguous = it },
                )
            }
        }
        Surface(color = VaultColors.Surface, border = BorderStroke(1.dp, VaultColors.Border), modifier = Modifier.fillMaxWidth()) {
            VaultPrimaryButton(
                stringResource(R.string.pm_use_this_password),
                enabled = password.isNotEmpty(),
                modifier = Modifier.padding(16.dp),
                onClick = { onUse(password) },
            )
        }
    }
}
