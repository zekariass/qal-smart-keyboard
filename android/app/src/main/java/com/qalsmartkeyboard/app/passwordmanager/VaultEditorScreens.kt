package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import java.net.URL
import java.util.UUID

// -----------------------------------------------------------------------------------------------
// Add / edit credential
// -----------------------------------------------------------------------------------------------

/** Canonicalises a user-entered URL; adds https:// when the scheme is missing, then applies the HTTPS-only rules. */
private fun normalizeUserUrl(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
    return CredentialMatcher.normalizeHttpsUrl(withScheme)
}

internal fun categoryLabel(category: VaultEntryPayload.Category): Int = when (category) {
    VaultEntryPayload.Category.SOCIAL_MEDIA -> R.string.pm_category_social
    VaultEntryPayload.Category.EMAIL_AND_ACCOUNTS -> R.string.pm_category_email_accounts
    VaultEntryPayload.Category.SHOPPING -> R.string.pm_category_shopping
    VaultEntryPayload.Category.ENTERTAINMENT -> R.string.pm_category_entertainment
    VaultEntryPayload.Category.WORK_AND_DEVELOPMENT -> R.string.pm_category_work_dev
    VaultEntryPayload.Category.OTHER -> R.string.pm_category_other
}

@Composable
internal fun AddCredentialScreen(
    websites: List<CachedWebsite>,
    initial: PasswordVaultRepository.EntryView?,
    onGenerate: (PasswordGenerator.Options) -> String,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onSave: (VaultEntryPayload, UUID?) -> Unit,
) {
    var websiteQuery by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<CachedWebsite?>(null) }
    var custom by remember { mutableStateOf(initial?.payload?.customWebsite ?: false) }
    var name by remember { mutableStateOf(initial?.payload?.websiteName ?: "") }
    var url by remember { mutableStateOf(initial?.payload?.websiteUrl ?: "") }
    var username by remember { mutableStateOf(initial?.payload?.username ?: "") }
    var email by remember { mutableStateOf(initial?.payload?.email ?: "") }
    var password by remember { mutableStateOf(initial?.payload?.password ?: "") }
    var passwordVisible by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf(initial?.payload?.notes ?: "") }
    var secureNote by remember { mutableStateOf(initial?.payload?.secureNote ?: "") }
    var isNote by remember { mutableStateOf(initial?.payload?.kind == VaultEntryPayload.Kind.SECURE_NOTE) }
    var favourite by remember { mutableStateOf(initial?.payload?.favourite ?: false) }
    var category by remember { mutableStateOf(initial?.payload?.category ?: VaultEntryPayload.Category.OTHER) }
    var generatorOpen by remember { mutableStateOf(false) }
    var categoryPickerOpen by remember { mutableStateOf(false) }
    val validCustom = !custom || (name.isNotBlank() && normalizeUserUrl(url) != null)
    val urlInvalid = url.isNotBlank() && normalizeUserUrl(url) == null
    val isEditing = initial != null

    // Step 1: website picker (only for brand-new catalogue-backed logins).
    if (selected == null && !custom && !isEditing && !isNote) {
        Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
            VaultHeader(stringResource(R.string.pm_add_password), onBack)
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.pm_choose_website), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary)
                VaultSearchInput(websiteQuery, { websiteQuery = it }, stringResource(R.string.pm_search_websites))
                val filtered = websites.filter { websiteQuery.isBlank() || it.name.contains(websiteQuery, true) || it.domains.any { d -> d.contains(websiteQuery, true) } }
                if (filtered.isEmpty() && websiteQuery.isNotBlank()) {
                    Text(stringResource(R.string.pm_no_websites_found), color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filtered, key = { it.id }) { site ->
                        WebsiteListItem(site) { selected = site; name = site.name; url = site.canonicalUrl }
                    }
                }
                VaultSecondaryButton("+  " + stringResource(R.string.pm_add_custom_website)) { custom = true }
                Text(
                    stringResource(R.string.pm_choose_type_later),
                    style = MaterialTheme.typography.bodySmall,
                    color = VaultColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        return
    }

    // Step 2: the credential form. Notes need a title; logins need a password and a valid website.
    val canSave = if (isNote) {
        name.isNotBlank()
    } else {
        password.isNotEmpty() && (selected != null || validCustom || isEditing)
    }

    Column(Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        VaultHeader(stringResource(if (isEditing) R.string.pm_edit_credential else R.string.pm_add_password), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            VaultSegmentedControl(
                listOf(stringResource(R.string.pm_login_credential), stringResource(R.string.pm_secure_note)),
                if (isNote) 1 else 0,
            ) { isNote = it == 1 }

            if (!isNote) {
                if (custom || isEditing) {
                    VaultInput(name, { name = it }, stringResource(R.string.pm_website_name))
                    VaultInput(url, { url = it }, stringResource(R.string.pm_website_url), isError = urlInvalid)
                    if (urlInvalid) {
                        Text(stringResource(R.string.pm_url_https_required), color = VaultColors.Error, style = MaterialTheme.typography.bodySmall)
                    }
                } else selected?.let { site ->
                    VaultSectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            WebsiteIcon(site)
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
                VaultInput(username, { username = it }, stringResource(R.string.pm_username), keyboardOptions = NoLearningKeyboardOptions)
                VaultInput(email, { email = it }, stringResource(R.string.pm_email), keyboardOptions = EmailKeyboardOptions)
                VaultPasswordInput(stringResource(R.string.pm_password), password, { password = it }, passwordVisible) { passwordVisible = !passwordVisible }
                if (password.isNotEmpty()) VaultStrengthMeter(password)
                VaultSecondaryButton(stringResource(R.string.pm_generate_password)) { generatorOpen = true }
                CategoryRow(category) { categoryPickerOpen = true }
                VaultInput(note, { note = it }, stringResource(R.string.pm_notes), singleLine = false, minLines = 2, keyboardOptions = SecretKeyboardOptions)
            } else {
                VaultInput(name, { name = it }, stringResource(R.string.pm_note_title))
                VaultInput(secureNote, { secureNote = it }, stringResource(R.string.pm_secure_note), singleLine = false, minLines = 4, keyboardOptions = SecretKeyboardOptions)
            }

            VaultSwitchRow(stringResource(R.string.pm_add_to_favourites), favourite, { favourite = it })
            Spacer(Modifier.height(2.dp))
            VaultPrimaryButton(stringResource(R.string.pm_save), enabled = canSave) {
                val normalized = if (custom || isEditing) normalizeUserUrl(url).orEmpty() else url
                val now = System.currentTimeMillis()
                onSave(VaultEntryPayload(
                    kind = if (isNote) VaultEntryPayload.Kind.SECURE_NOTE else VaultEntryPayload.Kind.LOGIN,
                    websiteCatalogId = if (isNote) null else selected?.id ?: initial?.payload?.websiteCatalogId,
                    websiteName = name,
                    websiteUrl = if (isNote) "" else normalized,
                    domains = if (isNote) emptyList() else selected?.let(CatalogueAssociation::domains) ?: listOfNotNull(CredentialMatcher.normalizeHost(normalized)),
                    androidPackageNames = if (isNote) emptyList() else selected?.let(CatalogueAssociation::apps) ?: initial?.payload?.androidPackageNames ?: emptyList(),
                    signingCertificates = if (isNote) emptyList() else selected?.signingCertificates ?: initial?.payload?.signingCertificates ?: emptyList(),
                    username = if (isNote) "" else username,
                    email = if (isNote) "" else email,
                    password = if (isNote) "" else password,
                    notes = note,
                    secureNote = secureNote,
                    category = category,
                    favourite = favourite,
                    customWebsite = custom || initial?.payload?.customWebsite == true,
                    createdAt = initial?.payload?.createdAt ?: now,
                    updatedAt = now,
                ), initial?.id)
            }
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary)
            }
        }
    }

    if (generatorOpen) {
        PasswordGeneratorDialog(onGenerate, onUse = { password = it; generatorOpen = false }, onClose = { generatorOpen = false })
    }
    if (categoryPickerOpen) {
        CategoryPickerDialog(category, onSelect = { category = it; categoryPickerOpen = false }, onClose = { categoryPickerOpen = false })
    }
}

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
                Icon(painterResource(R.drawable.ic_settings_arrow_forward), null, tint = VaultColors.TextSecondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun CategoryPickerDialog(current: VaultEntryPayload.Category, onSelect: (VaultEntryPayload.Category) -> Unit, onClose: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(20.dp),
        containerColor = VaultColors.Surface,
        title = { Text(stringResource(R.string.pm_category), fontWeight = FontWeight.Bold, color = VaultColors.TextPrimary) },
        text = {
            Column {
                VaultEntryPayload.Category.entries.forEach { cat ->
                    Surface(onClick = { onSelect(cat) }, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            androidx.compose.material3.RadioButton(
                                selected = cat == current,
                                onClick = { onSelect(cat) },
                                colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = VaultColors.Primary),
                            )
                            Text(stringResource(categoryLabel(cat)), color = VaultColors.TextPrimary)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.pm_cancel), color = VaultColors.TextSecondary) } },
    )
}

@Composable
private fun WebsiteListItem(site: CachedWebsite, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = VaultColors.Surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WebsiteIcon(site)
            Column(Modifier.weight(1f)) {
                Text(site.name, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary, style = MaterialTheme.typography.titleSmall)
                Text(site.canonicalUrl, style = MaterialTheme.typography.bodySmall, color = VaultColors.TextSecondary, maxLines = 1)
            }
            Icon(painterResource(R.drawable.ic_settings_arrow_forward), null, tint = VaultColors.TextSecondary.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
        }
    }
}

// -----------------------------------------------------------------------------------------------
// Password generator dialog
// -----------------------------------------------------------------------------------------------

@Composable
private fun PasswordGeneratorDialog(generate: (PasswordGenerator.Options) -> String, onUse: (String) -> Unit, onClose: () -> Unit) {
    var length by remember { mutableFloatStateOf(20f) }
    var uppercase by remember { mutableStateOf(true) }
    var lowercase by remember { mutableStateOf(true) }
    var numbers by remember { mutableStateOf(true) }
    var symbols by remember { mutableStateOf(true) }
    var ambiguous by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    val context = LocalContext.current

    fun options() = PasswordGenerator.Options(length.toInt(), uppercase, lowercase, numbers, symbols, ambiguous)
    val anyClassSelected = uppercase || lowercase || numbers || symbols
    LaunchedEffect(length, uppercase, lowercase, numbers, symbols, ambiguous) {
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
                    Icon(painterResource(R.drawable.ic_settings_close), stringResource(R.string.pm_cancel), tint = VaultColors.TextSecondary)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        IconButton(onClick = { copyToClipboard(context, "password", password, sensitive = true) }) {
                            Icon(painterResource(R.drawable.ic_vault_copy), stringResource(R.string.pm_copy), tint = VaultColors.Primary)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pm_length, length.toInt()), style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
                    StepperButton("-") { length = (length - 1).coerceAtLeast(12f) }
                    Spacer(Modifier.width(8.dp))
                    StepperButton("+") { length = (length + 1).coerceAtMost(64f) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("12", fontSize = 11.sp, color = VaultColors.TextSecondary)
                    Slider(
                        length, { length = it },
                        valueRange = 12f..64f,
                        colors = SliderDefaults.colors(thumbColor = VaultColors.Primary, activeTrackColor = VaultColors.Primary, inactiveTrackColor = VaultColors.PrimarySoft),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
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
private fun StepperButton(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = VaultColors.SurfaceMuted,
        border = androidx.compose.foundation.BorderStroke(1.dp, VaultColors.Border),
    ) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = VaultColors.Primary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
    }
}

@Composable
private fun GeneratorToggle(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = VaultColors.TextPrimary, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(
            checked, onChecked,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedTrackColor = VaultColors.Primary,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = VaultColors.SurfaceMuted,
                uncheckedBorderColor = VaultColors.Border,
            ),
        )
    }
}
