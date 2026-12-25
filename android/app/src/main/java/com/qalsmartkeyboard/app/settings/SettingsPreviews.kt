package com.qalsmartkeyboard.app.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme
import com.qalsmartkeyboard.data.KeyboardSettings

// Previews of the main settings pages (ADR 0036): light, dark, and a small phone with large text.

private val sample = KeyboardSettings.DEFAULT.sanitized().let { s ->
    s.copy(languages = s.languages.map { if (it.languageCode == "om") it.copy(enabled = false) else it })
}

@Composable
private fun Themed(dark: Boolean, content: @Composable () -> Unit) = QalSmartKeyboardTheme(darkTheme = dark, dynamicColor = false, content = content)

@Preview(name = "Home, light", widthDp = 360, heightDp = 1100)
@Composable
private fun HomeLightPreview() = Themed(false) {
    SettingsHomePage(sample, SettingsHomeState(keyboardReady = false, accountSummary = "Sign in", appLanguageSummary = "System default", dictionaryWords = 128), SettingsHomeActions())
}

@Preview(name = "Home, dark", widthDp = 360, heightDp = 1100)
@Composable
private fun HomeDarkPreview() = Themed(true) {
    SettingsHomePage(sample, SettingsHomeState(accountSummary = "name@example.com · Premium", appLanguageSummary = "አማርኛ"), SettingsHomeActions())
}

@Preview(name = "Home, large text", widthDp = 360, heightDp = 1500, fontScale = 1.3f)
@Composable
private fun HomeLargeTextPreview() = Themed(false) {
    SettingsHomePage(sample, SettingsHomeState(accountSummary = "Guest", appLanguageSummary = "System default", fromKeyboard = true), SettingsHomeActions())
}

@Preview(name = "Languages & layouts", widthDp = 360, heightDp = 760)
@Composable
private fun LanguagesPreview() = Themed(false) {
    LanguagesPage(sample, onBack = {}, onOpenLanguage = {}, onMove = { _, _ -> }, onManage = {})
}

@Preview(name = "Languages & layouts, dark", widthDp = 360, heightDp = 760)
@Composable
private fun LanguagesDarkPreview() = Themed(true) {
    LanguagesPage(sample, onBack = {}, onOpenLanguage = {}, onMove = { _, _ -> }, onManage = {})
}

@Preview(name = "All languages, dark", widthDp = 360, heightDp = 640)
@Composable
private fun AllLanguagesPreview() = Themed(true) {
    AllLanguagesPage(sample, onBack = {}, onEnable = { _, _ -> })
}

@Preview(name = "Amharic", widthDp = 360, heightDp = 1500)
@Composable
private fun LanguagePreview() = Themed(false) {
    LanguageDetailPreview(sample)
}

@Preview(name = "Amharic, large text", widthDp = 360, heightDp = 1900, fontScale = 1.3f)
@Composable
private fun LanguageLargeTextPreview() = Themed(false) {
    LanguageDetailPreview(sample)
}

@Composable
private fun LanguageDetailPreview(settings: KeyboardSettings) = LanguagePage(
    settings = settings,
    language = settings.language("am")!!,
    onBack = {},
    onModeCard = {},
    onShowSuggestions = {},
    onNumerals = {},
    onLatinLayout = {},
    onRemove = {},
)

@Preview(name = "Typing & autocorrect", widthDp = 360, heightDp = 900)
@Composable
private fun TypingPreview() = Themed(false) {
    TypingPage(sample, onBack = {}, onUpdate = {}, onOpenDictionary = {})
}

@Preview(name = "Typing & autocorrect, dark", widthDp = 360, heightDp = 900)
@Composable
private fun TypingDarkPreview() = Themed(true) {
    TypingPage(sample, onBack = {}, onUpdate = {}, onOpenDictionary = {})
}

@Preview(name = "Keys & layout", widthDp = 360, heightDp = 760)
@Composable
private fun KeysLayoutPreview() = Themed(false) {
    KeysLayoutPage(sample, onBack = {}, onUpdate = {})
}

@Preview(name = "Keys & layout, dark, tall keys", widthDp = 360, heightDp = 760)
@Composable
private fun KeysLayoutDarkPreview() = Themed(true) {
    KeysLayoutPage(sample.copy(keyHeightPercent = 125), onBack = {}, onUpdate = {})
}

@Preview(name = "Keys & layout, large text", widthDp = 360, heightDp = 900, fontScale = 1.3f)
@Composable
private fun KeysLayoutLargeTextPreview() = Themed(false) {
    KeysLayoutPage(sample, onBack = {}, onUpdate = {})
}
