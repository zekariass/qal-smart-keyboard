package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

/** Secrets typed in clear (recovery key, notes, secure notes; no visual masking): keyboards treat a password field as private
 *  (no suggestions, autocorrect, personalised learning or cloud sync of typed words). */
internal val SecretKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
internal val NoLearningKeyboardOptions = KeyboardOptions(autoCorrectEnabled = false)
internal val EmailKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false)
/** A website address typed by hand: the address keyboard, no autocorrect. */
internal val UrlKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)
