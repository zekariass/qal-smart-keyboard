package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import java.util.UUID
import com.qalsmartkeyboard.ime.R as ImeR

// -----------------------------------------------------------------------------------------------
// Add / edit credential
// -----------------------------------------------------------------------------------------------

internal fun categoryLabel(category: VaultEntryPayload.Category): Int = when (category) {
    VaultEntryPayload.Category.SOCIAL_MEDIA -> R.string.pm_category_social
    VaultEntryPayload.Category.EMAIL_AND_ACCOUNTS -> R.string.pm_category_email_accounts
    VaultEntryPayload.Category.SHOPPING -> R.string.pm_category_shopping
    VaultEntryPayload.Category.ENTERTAINMENT -> R.string.pm_category_entertainment
    VaultEntryPayload.Category.WORK_AND_DEVELOPMENT -> R.string.pm_category_work_dev
    VaultEntryPayload.Category.OTHER -> R.string.pm_category_other
}

/**
 * The add/edit form. Its fields live in [state] (a draft outside composition, R3-04), so a rotation keeps them and the
 * host seals them with the vault key against a lock. Step 1 is the website picker (new logins only); Back from step 2
 * returns to it, and Back or Cancel with unsaved changes asks first (the host does both).
 */
@Composable
internal fun AddCredentialScreen(
    state: EditorDraftState,
    websites: List<CachedWebsite>,
    websitesLoading: Boolean,
    websitesFailed: Boolean,
    existing: List<PasswordVaultRepository.EntryView>,
    busy: Boolean,
    onGenerate: (PasswordGenerator.Options) -> String,
    generatorOptions: PasswordGenerator.Options,
    onGeneratorOptions: (PasswordGenerator.Options) -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onSave: (VaultEntryPayload, UUID) -> Unit,
    saveBlockedReason: String? = null,
) {
    var websiteQuery by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var generatorOpen by remember { mutableStateOf(false) }
    var categoryPickerOpen by remember { mutableStateOf(false) }
    var nameTouched by remember { mutableStateOf(false) }
    var pendingConfirm by remember { mutableStateOf<SaveConfirmation?>(null) }
    val initial = state.initial
    val isEditing = state.isEditing
    val draft = state.draft()
    val problems = EntryPayloadBuilder.problems(draft)
    val addressWithoutAutofill = !EntryPayloadBuilder.hasAutofillAddress(draft)

    // Step 1: website picker (only for brand-new logins that have no site, custom entry or note yet). One list holds all of
    // it, so a short landscape screen or a large font scrolls instead of squeezing the sites to nothing (R3-15).
    if (state.atPicker) {
        val filtered = websites.filter { websiteQuery.isBlank() || it.name.contains(websiteQuery, true) || it.domains.any { d -> d.contains(websiteQuery, true) } }
        Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
            VaultHeader(stringResource(R.string.pm_add_password), onBack)
            LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // What is being saved: a login (pick a site next) or a secure note (straight to its form).
                item {
                    VaultSegmentedControl(
                        listOf(stringResource(R.string.pm_login_credential), stringResource(R.string.pm_secure_note)), 0,
                    ) { if (it == 1) state.isNote = true }
                }
                item {
                    Text(stringResource(R.string.pm_choose_website), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary, modifier = Modifier.semantics { heading() })
                }
                item { VaultSearchInput(websiteQuery, { websiteQuery = it }, stringResource(R.string.pm_search_websites)) }
                if (filtered.isEmpty() && websiteQuery.isNotBlank()) {
                    // Nothing matches: offering what was typed as a custom site comes first, not last (R3-11).
                    item { VaultSecondaryButton(stringResource(R.string.pm_add_typed_as_custom, websiteQuery.trim())) { state.startCustom(websiteQuery) } }
                    item { Text(stringResource(R.string.pm_no_websites_found), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
                }
                // Right below the search, not after a long list: a site that is not listed is one tap away. It has a key and
                // what loads goes below it: when the list arrived in the middle of a tap, the button moved and lost the tap.
                item(key = "custom-website") { VaultSecondaryButton(stringResource(R.string.pm_add_custom_website)) { state.startCustom(websiteQuery) } }
                if (filtered.isEmpty() && websiteQuery.isBlank()) {
                    // No list and no saved copy of it: a custom website still works.
                    val status = if (websitesLoading) R.string.pm_websites_loading else if (websitesFailed) R.string.pm_websites_failed else null
                    if (status != null) item { Text(stringResource(status), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodyMedium) }
                }
                items(filtered, key = { it.id }) { site ->
                    WebsiteListItem(site) { state.pick(site) }
                }
                item {
                    Text(
                        stringResource(R.string.pm_choose_type_later),
                        style = MaterialTheme.typography.bodySmall,
                        color = VaultColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        return
    }

    // Step 2: the credential form. Notes need a title; logins need a name and a password. The address is optional.
    val canSave = problems.isEmpty() && !busy && saveBlockedReason == null
    fun save() {
        if (!canSave) return
        onSave(EntryPayloadBuilder.build(draft, initial?.payload, state.selectedSite, System.currentTimeMillis()), initial?.id ?: state.newEntryId)
    }

    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(if (isEditing) R.string.pm_edit_credential else R.string.pm_add_password), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VaultSegmentedControl(
                listOf(stringResource(R.string.pm_login_credential), stringResource(R.string.pm_secure_note)),
                if (state.isNote) 1 else 0,
            ) { state.isNote = it == 1 }

            if (!state.isNote) {
                if (state.custom || isEditing) {
                    VaultInput(state.name, { state.name = it; nameTouched = true }, stringResource(R.string.pm_website_name), isError = nameTouched && state.name.isBlank())
                    if (nameTouched && state.name.isBlank()) {
                        Text(stringResource(R.string.pm_name_required), color = VaultColors.Error, style = MaterialTheme.typography.bodySmall)
                    }
                    VaultInput(state.url, { state.url = it }, stringResource(R.string.pm_website_url_optional), keyboardOptions = UrlKeyboardOptions)
                    // An address autofill cannot use is kept as text; say so instead of refusing it (R3-11).
                    Text(
                        stringResource(if (addressWithoutAutofill) R.string.pm_url_no_autofill else R.string.pm_url_optional_hint),
                        color = if (addressWithoutAutofill) VaultColors.Amber else VaultColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else state.selectedSite?.let { site ->
                    VaultSectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            VaultLetterIcon(site.name)
                            Column {
                                Text(site.name, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
                                Text(site.canonicalUrl, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary)
                            }
                        }
                        // A1-19: the admin-managed catalogue decides where autofill offers this login; show it before saving.
                        Text(
                            stringResource(R.string.pm_catalogue_offered_on_sites, CatalogueAssociation.domains(site).joinToString(", ")),
                            style = MaterialTheme.typography.bodySmall,
                            color = VaultColors.TextSecondary,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        CatalogueAssociation.apps(site).takeIf { it.isNotEmpty() }?.let { apps ->
                            Text(
                                stringResource(R.string.pm_catalogue_offered_in_apps, apps.joinToString(", ")),
                                style = MaterialTheme.typography.bodySmall,
                                color = VaultColors.TextSecondary,
                            )
                        }
                    }
                }
                VaultInput(state.username, { state.username = it }, stringResource(R.string.pm_username), keyboardOptions = NoLearningKeyboardOptions)
                VaultInput(state.email, { state.email = it }, stringResource(R.string.pm_email), keyboardOptions = EmailKeyboardOptions)
                VaultPasswordInput(stringResource(R.string.pm_password), state.password, { state.password = it }, passwordVisible) { passwordVisible = !passwordVisible }
                if (state.password.isNotEmpty()) VaultStrengthMeter(state.password)
                VaultSecondaryButton(stringResource(R.string.pm_generate_password)) { generatorOpen = true }
                CategoryRow(state.category) { categoryPickerOpen = true }
                LimitedNoteInput(state.notes, { state.notes = it }, stringResource(R.string.pm_notes), MAX_NOTES_CHARS, minLines = 2)
            } else {
                VaultInput(state.name, { state.name = it; nameTouched = true }, stringResource(R.string.pm_note_title), isError = nameTouched && state.name.isBlank())
                if (nameTouched && state.name.isBlank()) {
                    Text(stringResource(R.string.pm_name_required), color = VaultColors.Error, style = MaterialTheme.typography.bodySmall)
                }
                LimitedNoteInput(state.secureNote, { state.secureNote = it }, stringResource(R.string.pm_secure_note), MAX_SECURE_NOTE_CHARS, minLines = 4)
            }

            VaultSwitchRow(stringResource(R.string.pm_add_to_favourites), state.favourite, { state.favourite = it })
            Spacer(Modifier.height(2.dp))
            // A vault the server does not hold is read-only: say why Save is off before the user types anything (R1-03).
            saveBlockedReason?.let { Text(it, color = VaultColors.Error, style = MaterialTheme.typography.bodySmall) }
            VaultPrimaryButton(stringResource(if (busy) R.string.pm_saving else R.string.pm_save), enabled = canSave) {
                pendingConfirm = when {
                    EntryPayloadBuilder.discardsLoginFields(draft, initial?.payload) -> SaveConfirmation.KIND_CHANGE
                    EntryPayloadBuilder.duplicateOf(draft, initial?.payload, state.selectedSite, existing, initial?.id) != null -> SaveConfirmation.DUPLICATE
                    else -> null
                }
                if (pendingConfirm == null) save()
            }
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary)
            }
        }
    }

    pendingConfirm?.let { confirmation ->
        VaultConfirmDialog(
            title = stringResource(if (confirmation == SaveConfirmation.KIND_CHANGE) R.string.pm_kind_change_title else R.string.pm_duplicate_login_title),
            body = stringResource(if (confirmation == SaveConfirmation.KIND_CHANGE) R.string.pm_kind_change_body else R.string.pm_duplicate_login_body),
            confirmLabel = stringResource(if (confirmation == SaveConfirmation.KIND_CHANGE) R.string.pm_kind_change_confirm else R.string.pm_duplicate_login_confirm),
            destructive = confirmation == SaveConfirmation.KIND_CHANGE,
            onConfirm = { pendingConfirm = null; save() },
            onDismiss = { pendingConfirm = null },
        )
    }
    if (generatorOpen) {
        PasswordGeneratorDialog(onGenerate, generatorOptions, onGeneratorOptions, onUse = { state.password = it; generatorOpen = false }, onClose = { generatorOpen = false })
    }
    if (categoryPickerOpen) {
        CategoryPickerDialog(state.category, onSelect = { state.category = it; categoryPickerOpen = false }, onClose = { categoryPickerOpen = false })
    }
}

/**
 * A multi-line secret text field with a length cap (R3-08): an entry the server would refuse for size is stopped while
 * typing, with a counter once the cap is close. Text already stored above the cap can still be shortened.
 */
@Composable
private fun LimitedNoteInput(value: String, onValue: (String) -> Unit, label: String, max: Int, minLines: Int) {
    Column {
        VaultInput(value, { if (it.length <= max || it.length < value.length) onValue(it) }, label, singleLine = false, minLines = minLines, keyboardOptions = SecretKeyboardOptions)
        if (value.length >= max * 4 / 5) {
            Text(
                pluralStringResource(R.plurals.pm_chars_left, (max - value.length).coerceAtLeast(0), (max - value.length).coerceAtLeast(0)),
                color = if (value.length >= max) VaultColors.Amber else VaultColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** A question the editor asks before it saves. */
private enum class SaveConfirmation { KIND_CHANGE, DUPLICATE }

@Composable
private fun CategoryRow(category: VaultEntryPayload.Category, onClick: () -> Unit) {
    Column {
        Text(stringResource(R.string.pm_category), style = MaterialTheme.typography.labelLarge, color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            color = VaultColors.SurfaceMuted,
            border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(categoryLabel(category)), color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
                Icon(painterResource(ImeR.drawable.zk_ic_arrow_right), null, tint = VaultColors.TextSecondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
internal fun CategoryPickerDialog(current: VaultEntryPayload.Category, onSelect: (VaultEntryPayload.Category) -> Unit, onClose: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(20.dp),
        containerColor = VaultColors.Surface,
        title = { Text(stringResource(R.string.pm_category), fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary) },
        text = {
            Column {
                VaultEntryPayload.Category.entries.forEach { cat ->
                    // One focus stop per row: the row is the radio button, its button only draws the state (R3-14).
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = cat == current, role = Role.RadioButton) { onSelect(cat) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        androidx.compose.material3.RadioButton(
                            selected = cat == current,
                            onClick = null,
                            colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = VaultColors.Primary, unselectedColor = VaultColors.TextSecondary),
                        )
                        Text(stringResource(categoryLabel(cat)), color = VaultColors.TextPrimary)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary) } },
    )
}

@Composable
internal fun WebsiteListItem(site: CachedWebsite, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = VaultColors.Surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            VaultLetterIcon(site.name)
            Column(Modifier.weight(1f)) {
                Text(site.name, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary, style = MaterialTheme.typography.titleSmall)
                Text(site.canonicalUrl, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary, maxLines = 1)
            }
            Icon(painterResource(ImeR.drawable.zk_ic_arrow_right), null, tint = VaultColors.TextSecondary.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
        }
    }
}

// -----------------------------------------------------------------------------------------------
// Password generator dialog
// -----------------------------------------------------------------------------------------------

@Composable
internal fun PasswordGeneratorDialog(
    generate: (PasswordGenerator.Options) -> String,
    saved: PasswordGenerator.Options,
    onOptions: (PasswordGenerator.Options) -> Unit,
    onUse: (String) -> Unit,
    onClose: () -> Unit,
) {
    var length by remember { mutableFloatStateOf(saved.length.toFloat()) }
    var uppercase by remember { mutableStateOf(saved.uppercase) }
    var lowercase by remember { mutableStateOf(saved.lowercase) }
    var numbers by remember { mutableStateOf(saved.numbers) }
    var symbols by remember { mutableStateOf(saved.symbols) }
    var ambiguous by remember { mutableStateOf(saved.excludeAmbiguous) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableIntStateOf(0) }
    val copy = rememberVaultCopier()

    fun options() = PasswordGenerator.Options(length.toInt(), uppercase, lowercase, numbers, symbols, ambiguous)
    val anyClassSelected = uppercase || lowercase || numbers || symbols
    // The settings are remembered (nothing secret in them); "New password" draws again with the same settings.
    LaunchedEffect(length, uppercase, lowercase, numbers, symbols, ambiguous, again) {
        if (anyClassSelected) onOptions(options())
        password = if (anyClassSelected) runCatching { generate(options()) }.getOrDefault("") else ""
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(20.dp),
        containerColor = VaultColors.Surface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.pm_generator_title), fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) {
                    Icon(painterResource(ImeR.drawable.zk_ic_x), stringResource(R.string.pm_close), tint = VaultColors.TextSecondary)
                }
            }
        },
        text = {
            // Long translations and large fonts must not push the options off a short screen.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = RoundedCornerShape(12.dp), color = VaultColors.PrimarySoft, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            password,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 15.sp,
                            color = VaultColors.TextPrimary,
                            maxLines = 2,
                            modifier = Modifier.weight(1f).padding(start = 14.dp, top = 14.dp, bottom = 14.dp),
                        )
                        IconButton(onClick = { again++ }) {
                            Icon(painterResource(R.drawable.ic_vault_refresh), stringResource(R.string.pm_regenerate), tint = VaultColors.Primary)
                        }
                        IconButton(onClick = { copy("password", password, true) }) {
                            Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy), tint = VaultColors.Primary)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pm_length, length.toInt()), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
                    StepperButton("-", stringResource(R.string.pm_length_shorter)) { length = (length - 1).coerceAtLeast(12f) }
                    Spacer(Modifier.width(8.dp))
                    StepperButton("+", stringResource(R.string.pm_length_longer)) { length = (length + 1).coerceAtMost(64f) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("12", fontSize = 11.sp, color = VaultColors.TextSecondary)
                    val lengthLabel = stringResource(R.string.pm_length, length.toInt())
                    Slider(
                        length, { length = it },
                        valueRange = 12f..64f,
                        colors = SliderDefaults.colors(thumbColor = VaultColors.Primary, activeTrackColor = VaultColors.Primary, inactiveTrackColor = VaultColors.PrimarySoft),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = lengthLabel },
                    )
                    Text("64", fontSize = 11.sp, color = VaultColors.TextSecondary)
                }
                GeneratorToggle(stringResource(R.string.pm_include_uppercase), uppercase) { uppercase = it }
                GeneratorToggle(stringResource(R.string.pm_include_lowercase), lowercase) { lowercase = it }
                GeneratorToggle(stringResource(R.string.pm_include_numbers), numbers) { numbers = it }
                GeneratorToggle(stringResource(R.string.pm_include_symbols), symbols) { symbols = it }
                GeneratorToggle(stringResource(R.string.pm_avoid_ambiguous), ambiguous) { ambiguous = it }
            }
        },
        confirmButton = {
            VaultPrimaryButton(
                stringResource(R.string.pm_use_this_password),
                enabled = password.isNotEmpty(),
                onClick = { onUse(password) },
            )
        },
    )
}

@Composable
private fun StepperButton(label: String, description: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = VaultColors.SurfaceMuted,
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
        // "-" and "+" are read as "minus" and "plus" without a name; the box is a full touch target (R3-14).
        modifier = Modifier.size(48.dp).semantics { contentDescription = description },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = VaultColors.PrimaryText)
        }
    }
}

@Composable
private fun GeneratorToggle(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    VaultSwitchRow(label, checked, onChecked)
}
