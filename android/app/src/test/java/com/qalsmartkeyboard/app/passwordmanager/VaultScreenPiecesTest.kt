package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.api.generated.models.PasswordVaultDevice
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.OffsetDateTime
import java.util.UUID

/** The package D1 screen pieces on their own: what each one enables, shows and asks before it calls back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultScreenPiecesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun exists(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun field(index: Int) = compose.onAllNodes(hasSetTextAction())[index]

    private val key = "ABCD-EFGH-JKLM-NPQR-STUV-W234"

    // ------------------------------------------------------------------ recovery key confirmation

    @Test fun theKeyIsConfirmedOnlyByTypingBackItsLastGroup() {
        val confirmed = mutableListOf<String>()
        compose.setContent { RecoveryKeyConfirmScreen("Title", "Explain", key, "Confirm it", busy = false, onConfirm = { confirmed += it }, onBack = {}) }
        compose.onNodeWithText(key).assertExists()
        compose.onNodeWithText("Confirm it").assertIsNotEnabled()

        field(0).performTextReplacement("ABCD")
        compose.onNodeWithText("Confirm it").assertIsNotEnabled()
        field(0).performTextReplacement("XXXXXX")
        assertTrue("a full-length wrong group is called out", exists(str(R.string.pm_err_recovery_mismatch)))
        compose.onNodeWithText("Confirm it").assertIsNotEnabled()

        field(0).performTextReplacement("w234")
        assertFalse(exists(str(R.string.pm_err_recovery_mismatch)))
        compose.onNodeWithText("Confirm it").assertIsEnabled().performClick()
        assertEquals(listOf("w234"), confirmed)
    }

    @Test fun aBusyKeyScreenCannotBeConfirmedTwice() {
        compose.setContent { RecoveryKeyConfirmScreen("Title", "Explain", key, "Confirm it", busy = true, onConfirm = {}, onBack = {}) }
        field(0).performTextReplacement("W234")
        compose.onNodeWithText("Confirm it").assertIsNotEnabled()
    }

    @Test fun theRecoveryIntroOffersKeepingTheCurrentKeyOnlyWhenOneWasLeftUnconfirmed() {
        var kept = 0
        compose.setContent { RecoveryIntroScreen(unconfirmed = true, busy = false, onCreate = {}, onKeepCurrent = { kept++ }, onBack = {}) }
        assertTrue(exists(str(R.string.pm_recovery_unconfirmed_title)))
        compose.onNodeWithText(str(R.string.pm_recovery_keep_current)).performClick()
        assertEquals(1, kept)
    }

    @Test fun aPlainNewKeyIntroHasNoKeepButton() {
        compose.setContent { RecoveryIntroScreen(unconfirmed = false, busy = false, onCreate = {}, onKeepCurrent = {}, onBack = {}) }
        assertTrue(exists(str(R.string.pm_recovery_intro_title)))
        assertFalse(exists(str(R.string.pm_recovery_keep_current)))
    }

    // ------------------------------------------------------------------ unlock screen: reset

    @Test fun resetVaultIsBehindForgotAndNeedsThePhrase() {
        var reset = 0
        compose.setContent { UnlockVaultScreen(false, false, false, 0, {}, {}, {}, { _, _ -> }, { reset++ }) }
        compose.onNodeWithText(str(R.string.pm_forgot_password)).performClick()
        compose.onNodeWithText(str(R.string.pm_reset_vault)).performClick()
        compose.onNodeWithText(str(R.string.pm_reset_vault_confirm)).assertIsNotEnabled()
        field(0).performTextReplacement("nope")
        compose.onNodeWithText(str(R.string.pm_reset_vault_confirm)).assertIsNotEnabled()
        field(0).performTextReplacement(str(R.string.pm_reset_phrase))
        compose.onNodeWithText(str(R.string.pm_reset_vault_confirm)).assertIsEnabled().performClick()
        assertEquals(1, reset)
    }

    @Test fun cancellingTheResetScreenDoesNothingAndReturnsToUnlock() {
        var reset = 0
        compose.setContent { UnlockVaultScreen(false, false, false, 0, {}, {}, {}, { _, _ -> }, { reset++ }) }
        compose.onNodeWithText(str(R.string.pm_forgot_password)).performClick()
        compose.onNodeWithText(str(R.string.pm_reset_vault)).performClick()
        field(0).performTextReplacement(str(R.string.pm_reset_phrase))
        compose.onNodeWithText(str(R.string.pm_cancel)).performClick()
        assertEquals(0, reset)
        assertTrue("back behind Forgot, where Reset vault is", exists(str(R.string.pm_reset_vault)))
    }

    // ------------------------------------------------------------------ re-authentication dialog

    @Test fun theReauthScreenNeedsAPasswordAndOffersTheFingerprintOnlyWhenEnrolled() {
        val typed = mutableListOf<String>()
        var fingerprint = 0
        compose.setContent {
            ReauthScreen("T", "B", "Delete it", biometricAvailable = true, onPassword = { typed += it }, onBiometric = { fingerprint++ }, onBack = {})
        }
        compose.onNodeWithText("Delete it").assertIsNotEnabled()
        field(0).performTextReplacement("secret words")
        compose.onNodeWithText("Delete it").assertIsEnabled().performClick()
        assertEquals(listOf("secret words"), typed)
        compose.onNodeWithText(str(R.string.pm_use_fingerprint)).performClick()
        assertEquals(1, fingerprint)
    }

    @Test fun withoutAnEnrolmentThereIsNoFingerprintButton() {
        compose.setContent { ReauthScreen("T", "B", "Delete it", biometricAvailable = false, onPassword = {}, onBiometric = {}, onBack = {}) }
        assertFalse(exists(str(R.string.pm_use_fingerprint)))
    }

    // ------------------------------------------------------------------ revoke asks first

    private fun device(id: UUID, name: String) = PasswordVaultDevice(
        id = UUID.randomUUID(), deviceId = id, deviceName = name, platform = "ANDROID", status = PasswordVaultDevice.Status.ACTIVE,
        lastSyncRevision = 0, registeredAt = OffsetDateTime.now(),
    )

    @Test fun revokingADeviceAsksForConfirmationFirst() {
        val me = UUID.randomUUID()
        val other = UUID.randomUUID()
        val revoked = mutableListOf<UUID>()
        compose.setContent {
            DevicesScreen(listOf(device(me, "My phone"), device(other, "Old tablet")), false, me, onBack = {}, onRetry = {}, onRevokeDevice = { revoked += it })
        }
        assertEquals("this device offers no revoke", 1, compose.onAllNodesWithText(str(R.string.pm_revoke)).fetchSemanticsNodes().size)
        compose.onNodeWithText(str(R.string.pm_revoke)).performClick()
        assertTrue(exists(str(R.string.pm_revoke_title)))
        assertTrue("the dialog names the device", exists(str(R.string.pm_revoke_body, "Old tablet")))
        assertTrue("nothing revoked yet", revoked.isEmpty())

        compose.onNodeWithText(str(R.string.pm_cancel)).performClick()
        assertTrue(revoked.isEmpty())
        assertFalse(exists(str(R.string.pm_revoke_title)))

        compose.onNodeWithText(str(R.string.pm_revoke)).performClick()
        compose.onAllNodesWithText(str(R.string.pm_revoke)).onLast().performClick()
        assertEquals(listOf(other), revoked)
    }

    // ------------------------------------------------------------------ new master password with a fresh fingerprint

    @Test fun theSetNewPasswordLinkAppearsOnlyWithAFingerprint() {
        compose.setContent { ChangePasswordScreen(busy = false, biometricEnabled = false, onBack = {}, onForgotCurrent = {}, onChangePassword = { _, _ -> }) }
        assertFalse(exists(str(R.string.pm_set_new_password_link)))
    }

    @Test fun theSetNewPasswordLinkLeadsToTheFingerprintFlow() {
        var forgot = 0
        compose.setContent { ChangePasswordScreen(busy = false, biometricEnabled = true, onBack = {}, onForgotCurrent = { forgot++ }, onChangePassword = { _, _ -> }) }
        compose.onNodeWithText(str(R.string.pm_set_new_password_link)).performClick()
        assertEquals(1, forgot)
    }

    @Test fun aNewPasswordWithoutTheOldOneNeedsAMatchingAcceptablePassword() {
        val set = mutableListOf<String>()
        compose.setContent { SetNewPasswordScreen(busy = false, onBack = {}, onSet = { set += it }) }
        val button = str(R.string.pm_set_new_password_button)
        compose.onNodeWithText(button).assertIsNotEnabled()
        field(0).performTextReplacement("a new long passphrase")
        field(1).performTextReplacement("something different")
        compose.onNodeWithText(button).assertIsNotEnabled()
        field(1).performTextReplacement("a new long passphrase")
        compose.onNodeWithText(button).assertIsEnabled().performClick()
        assertEquals(listOf("a new long passphrase"), set)
    }

    // ------------------------------------------------------------------ read-only: saves disabled with a reason

    @Test fun theEditorExplainsWhySaveIsOffInAReadOnlyVault() {
        val saved = mutableListOf<UUID>()
        val entry = PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Gmail", websiteUrl = "https://mail.google.com/", username = "alice",
            password = "secret-1", createdAt = 1, updatedAt = 1), 1)
        compose.setContent {
            AddCredentialScreen(EditorDraftState(entry), emptyList(), false, false, emptyList(), false, { "x" }, PasswordGenerator.Options(), {}, {}, {}, { _, id -> saved += id }, saveBlockedReason = str(R.string.pm_ro_save_blocked))
        }
        assertTrue(exists(str(R.string.pm_ro_save_blocked)))
        compose.onNodeWithText(str(R.string.pm_save)).assertIsNotEnabled().performClick()
        assertTrue(saved.isEmpty())
    }

    @Test fun theDetailScreenDisablesDeleteWithAReasonInAReadOnlyVault() {
        var deleted = 0
        val entry = PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Gmail", username = "alice", password = "secret-1", createdAt = 1, updatedAt = 1), 1)
        compose.setContent { CredentialDetailScreen(entry, {}, {}, { deleted++ }, {}, readOnly = true) }
        compose.onNodeWithText(str(R.string.pm_delete)).assertIsNotEnabled().performClick()
        assertEquals(0, deleted)
        assertTrue(exists(str(R.string.pm_ro_save_blocked)))
    }

    // ------------------------------------------------------------------ banners

    private fun banners(state: VaultSyncState, recovery: Boolean = false, restore: () -> Unit = {}, switch: () -> Unit = {},
                        reupload: () -> Unit = {}, confirm: () -> Unit = {}, sync: () -> Unit = {}) {
        compose.setContent { VaultStatusBanners(state, recovery, true, restore, switch, reupload, confirm, sync) }
    }

    @Test fun aMissingVaultOffersRestore() {
        var restored = 0
        banners(VaultSyncState(serverVault = ServerVaultStatus.MISSING), restore = { restored++ })
        assertTrue(exists(str(R.string.pm_ro_missing_title)))
        compose.onNodeWithText(str(R.string.pm_ro_restore)).performClick()
        assertEquals(1, restored)
    }

    @Test fun aReplacedVaultOffersToOpenTheAccountsVault() {
        var switched = 0
        banners(VaultSyncState(serverVault = ServerVaultStatus.OTHER_VAULT), switch = { switched++ })
        assertTrue(exists(str(R.string.pm_ro_other_title)))
        compose.onNodeWithText(str(R.string.pm_ro_switch)).performClick()
        assertEquals(1, switched)
    }

    @Test fun changedKeySettingsOnTheServerOfferToPutThisPhonesBack() {
        var reuploaded = 0
        banners(VaultSyncState(serverKeyMaterialChanged = true), reupload = { reuploaded++ })
        compose.onNodeWithText(str(R.string.pm_key_changed_action)).performClick()
        assertEquals(1, reuploaded)
    }

    @Test fun aServerInMaintenanceIsACalmBannerWithDetails() {
        var details = 0
        banners(VaultSyncState(lastError = VaultSyncError.SERVER_UNAVAILABLE), sync = { details++ })
        assertTrue(exists(str(R.string.pm_sync_unavailable_title)))
        compose.onNodeWithText(str(R.string.pm_sync_details)).performClick()
        assertEquals(1, details)
    }

    @Test fun beingOfflineIsNotABanner() {
        banners(VaultSyncState(lastError = VaultSyncError.OFFLINE, pendingCount = 2))
        assertFalse(exists(str(R.string.pm_sync_unavailable_title)))
    }

    @Test fun anUnconfirmedRecoveryKeyHasABannerWithAConfirmButton() {
        var confirmed = 0
        banners(VaultSyncState(), recovery = true, confirm = { confirmed++ })
        compose.onNodeWithText(str(R.string.pm_recovery_banner_action)).performClick()
        assertEquals(1, confirmed)
    }

    @Test fun refusedEntriesHaveABannerThatLeadsToTheList() {
        var opened = 0
        banners(VaultSyncState(rejected = listOf(RejectedEntry(UUID.randomUUID(), "ciphertext:INVALID", 1))), sync = { opened++ })
        compose.onNodeWithText(str(R.string.pm_sync_see_which)).performClick()
        assertEquals(1, opened)
    }

    // ------------------------------------------------------------------ sync status and recently deleted

    @Test fun theSyncScreenNamesRefusedEntriesWithAReasonAndOffersRetryAndSyncNow() {
        val id = UUID.randomUUID()
        val unknown = UUID.randomUUID()
        var syncs = 0
        var retries = 0
        val state = VaultSyncState(
            pendingCount = 3, lastSyncedAt = 1_000_000L, lastError = VaultSyncError.SERVER_UNAVAILABLE,
            rejected = listOf(RejectedEntry(id, "ciphertext:INVALID", 5), RejectedEntry(unknown, "VALIDATION_FAILED", 6)),
        )
        compose.setContent { SyncStatusScreen(state, mapOf(id to "BigSite"), busy = false, onBack = {}, onSyncNow = { syncs++ }, onRetryRejected = { retries++ }) }
        compose.onNodeWithText("BigSite").assertExists()
        compose.onNodeWithText(str(R.string.pm_sync_reason_too_large)).assertExists()
        compose.onNodeWithText(str(R.string.pm_sync_unknown_entry)).assertExists()
        compose.onNodeWithText(str(R.string.pm_sync_reason_refused)).assertExists()
        compose.onNodeWithText("3").assertExists()
        compose.onNodeWithText(str(R.string.pm_sync_err_server)).assertExists()
        compose.onNodeWithText(str(R.string.pm_sync_now)).performClick()
        compose.onNodeWithText(str(R.string.pm_sync_retry_rejected)).performClick()
        assertEquals(1, syncs)
        assertEquals(1, retries)
    }

    @Test fun aRunningSyncDisablesSyncNow() {
        compose.setContent { SyncStatusScreen(VaultSyncState(running = true), emptyMap(), busy = false, onBack = {}, onSyncNow = {}, onRetryRejected = {}) }
        compose.onNodeWithText(str(R.string.pm_sync_running)).assertIsNotEnabled()
    }

    @Test fun recentlyDeletedListsEntriesAndRestoresOne() {
        val id = UUID.randomUUID()
        val restored = mutableListOf<UUID>()
        val items = listOf(DeletedEntryView(id, VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Gmail", username = "alice",
            password = "x", createdAt = 1, updatedAt = 1), 1_000_000L))
        compose.setContent { RecentlyDeletedScreen(items, readOnly = false, busy = false, onBack = {}, onRestore = { restored += it }) }
        compose.onNodeWithText("Gmail").assertExists()
        compose.onNodeWithText(str(R.string.pm_restore)).assertIsEnabled().performClick()
        assertEquals(listOf(id), restored)
    }

    @Test fun recentlyDeletedCannotRestoreInAReadOnlyVault() {
        val items = listOf(DeletedEntryView(UUID.randomUUID(), VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Gmail",
            password = "x", createdAt = 1, updatedAt = 1), 1_000_000L))
        compose.setContent { RecentlyDeletedScreen(items, readOnly = true, busy = false, onBack = {}, onRestore = {}) }
        compose.onNodeWithText(str(R.string.pm_restore)).assertIsNotEnabled()
        assertTrue(exists(str(R.string.pm_ro_save_blocked)))
    }

    @Test fun anEmptyRecentlyDeletedListSaysSo() {
        compose.setContent { RecentlyDeletedScreen(emptyList(), readOnly = false, busy = false, onBack = {}, onRestore = {}) }
        assertTrue(exists(str(R.string.pm_recently_deleted_empty)))
    }

    // ------------------------------------------------------------------ settings entries

    @Test fun securityOffersTheNewRecoveryKeyTheSyncStatusAndRecentlyDeleted() {
        var recovery = 0
        var sync = 0
        var deleted = 0
        compose.setContent {
            SecurityScreen(
                onBack = {}, onExport = {}, autoLockSeconds = 60, onAutoLockSeconds = {}, onOpenDevices = {}, onOpenChangePassword = {},
                biometricEnabled = false, biometricSupported = false, onEnableBiometric = {}, onDisableBiometric = {},
                syncState = VaultSyncState(pendingCount = 4), onOpenSync = { sync++ }, onOpenNewRecoveryKey = { recovery++ },
                onOpenRecentlyDeleted = { deleted++ }, onDeleteVaultWithPassword = {}, onDeleteVaultWithBiometric = {},
            )
        }
        assertTrue("the queue is on the sync row", exists(str(R.string.pm_sync_pending_count, 4)))
        compose.onNodeWithText(str(R.string.pm_recovery_row_title)).performClick()
        compose.onNodeWithText(str(R.string.pm_recently_deleted_title)).performClick()
        compose.onNodeWithText(str(R.string.pm_sync_title)).performClick()
        assertEquals(1, recovery)
        assertEquals(1, deleted)
        assertEquals(1, sync)
    }
}
