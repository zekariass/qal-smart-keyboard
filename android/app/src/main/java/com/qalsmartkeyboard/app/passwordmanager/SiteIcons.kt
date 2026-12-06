package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/**
 * A site's icon in the picker, the list and the detail screen: the first letter of its name on a colour that is the same
 * every time for the same name. The vault never fetches an icon from the network (decision 14): a request per row would
 * tell the icon's host which sites the user keeps logins for.
 *
 * The letter repeats the name written beside the icon, so TalkBack gets nothing from this node unless a screen passes a
 * [description] (an icon that stands alone).
 */
@Composable
fun VaultLetterIcon(name: String, modifier: Modifier = Modifier, size: Dp = 44.dp, description: String? = null) {
    val colours = LetterIcons.coloursFor(name)
    Box(
        modifier.size(size).clip(RoundedCornerShape(12.dp)).background(colours.background)
            .clearAndSetSemantics { if (description != null) contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(LetterIcons.letterFor(name), fontWeight = FontWeight.Bold, color = colours.foreground, fontSize = 17.sp)
    }
}

/** What a letter icon is drawn from: pure functions, so the rules are testable without a screen. */
internal object LetterIcons {
    class Colours(val background: Color, val foreground: Color)

    private val letterColour = Color(0xFFFFFFFF)

    /** Every background keeps at least 4.5:1 contrast with the white letter (checked by a unit test). */
    val palette: List<Colours> = listOf(
        0xFF6D4AE0, 0xFF2A66D0, 0xFF0B7C8A, 0xFF1A7D44, 0xFFB3541E, 0xFFB02A62, 0xFF8A5A00, 0xFF7E3FB0,
    ).map { Colours(Color(it), letterColour) }

    /** The same name always gets the same colours: a stable hash of the lower-cased, trimmed name. */
    fun coloursFor(name: String): Colours {
        val key = name.trim().lowercase(Locale.ROOT)
        var hash = -0x7ee3623b // FNV-1a, 32 bit
        for (byte in key.toByteArray(Charsets.UTF_8)) hash = (hash xor (byte.toInt() and 0xFF)) * 16777619
        return palette[Integer.remainderUnsigned(hash, palette.size)]
    }

    /** The first letter or digit of the name, upper-cased; the first visible character when there is none; "?" if blank. */
    fun letterFor(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "?"
        val codePoint = trimmed.codePoints().filter { Character.isLetterOrDigit(it) }.findFirst()
            .orElse(trimmed.codePointAt(0))
        val upper = String(Character.toChars(codePoint)).uppercase(Locale.ROOT)
        return String(Character.toChars(upper.codePointAt(0)))
    }
}
