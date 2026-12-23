package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.a11y.sweepAt200
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.OffsetDateTime
import java.util.UUID

/** U5.7: the Zekey Password Manager screens (setup, unlock, list, detail, editor, devices, empty and error states) at 200% font size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultFontScaleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun entry(name: String, username: String = "selam.tadesse@example.com", favourite: Boolean = false, notes: String = "") =
        PasswordVaultRepository.EntryView(
            UUID.randomUUID(),
            VaultEntryPayload(
                kind = VaultEntryPayload.Kind.LOGIN, websiteName = name, websiteUrl = "https://accounts.example-long-domain-name.com/login", username = username,
                password = "pw-$name", favourite = favourite, notes = notes, createdAt = 1, updatedAt = 1,
            ),
            1,
        )

    private val entries = listOf(
        entry("Commercial Bank of Ethiopia online banking", favourite = true), entry("Gmail"), entry("Ethio telecom self-care portal"), entry("A note", username = ""),
    )

    private fun device(id: UUID, name: String, platform: String = "ANDROID") = PasswordVaultDevice(
        id = UUID.randomUUID(), deviceId = id, deviceName = name, platform = platform, status = PasswordVaultDevice.Status.ACTIVE,
        lastSyncRevision = 0, registeredAt = OffsetDateTime.now(), lastSyncAt = OffsetDateTime.now(),
    )

    @Test fun everyVaultScreenFits() {
        val me = UUID.randomUUID()
        val long = entry("Commercial Bank of Ethiopia online banking", notes = "branch code 4411 and a long note about the account")
        val screens: List<Pair<String, @androidx.compose.runtime.Composable () -> Unit>> = buildList {
            add("list (filled)" to { VaultDashboard(entries, VaultListState(), false, false, emptySet(), false, {}, {}, {}, {}, {}, {}, {}) })
            add("list (loading)" to { VaultDashboard(emptyList(), VaultListState(), true, false, emptySet(), false, {}, {}, {}, {}, {}, {}, {}) })
            add("list (failed)" to { VaultDashboard(emptyList(), VaultListState(), false, true, emptySet(), false, {}, {}, {}, {}, {}, {}, {}) })
            add("list (empty)" to { VaultDashboard(emptyList(), VaultListState(), false, false, emptySet(), false, {}, {}, {}, {}, {}, {}, {}) })
            add("detail" to { CredentialDetailScreen(long, {}, {}, {}, {}) })
            add("detail (read-only)" to { CredentialDetailScreen(entry("Gmail"), {}, {}, {}, {}, readOnly = true) })
            add("editor (new)" to { AddCredentialScreen(remember { EditorDraftState(null) }, emptyList(), false, false, emptyList(), false, { "generated" }, PasswordGenerator.Options(), {}, {}, {}, { _, _ -> }) })
            add("editor (edit)" to { AddCredentialScreen(remember { EditorDraftState(entries.first()) }, emptyList(), false, false, emptyList(), false, { "generated" }, PasswordGenerator.Options(), {}, {}, {}, { _, _ -> }) })
            for (status in StartStatus.entries) add("start ($status)" to { VaultStartScreen(status, {}, {}, {}) })
            add("setup" to { VaultSetupScreen(false, {}, {}) })
            add("sign-in required" to { SignInRequiredScreen {} })
            add("unlock" to { UnlockVaultScreen(false, true, false, 0, {}, {}, {}, { _, _ -> }, {}) })
            add("unlock (wrong password)" to { UnlockVaultScreen(false, false, false, 0, {}, {}, {}, { _, _ -> }, {}, passwordError = "That is not your master password.") })
            add("reset" to { ResetVaultScreen(false, {}, {}) })
            add("devices" to { DevicesScreen(listOf(device(me, "Selam's very long phone name Samsung Galaxy"), device(UUID.randomUUID(), "Old tablet", "IOS")), false, me, {}, {}, {}) })
            add("devices (failed)" to { DevicesScreen(null, true, me, {}, {}, {}) })
            add("strength meter" to { VaultStrengthMeter("Ab1!xy", minLength = MasterPasswordPolicy.MIN_LENGTH) })
        }
        compose.sweepAt200("Password Manager", screens, wrap = { c -> VaultBackdrop(dark = false) { c() } }) { it() }
    }
}
