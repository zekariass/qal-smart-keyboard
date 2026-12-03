package com.qalsmartkeyboard.passwordmanager;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultCreate;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultCryptoUpdate;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultDevice;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultDevicePage;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultDeviceRegister;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntry;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryBatch;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryBatchResult;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryChangePage;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryPut;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultExport;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultMetadata;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitPolicy;
import com.qalsmartkeyboard.platform.ratelimit.RateLimiter;

/**
 * Zero-knowledge vault sync API (contract tag {@code PasswordVault}). Bodies contain only client ciphertext, wrapping
 * metadata and revisions. Responses are {@code no-store}; ciphertext is never logged.
 */
@RestController
class PasswordVaultController {

	private final PasswordVaultService service;
	private final PasswordManagerProperties properties;
	private final RateLimiter limiter;
	private final RateLimitPolicy policy;

	PasswordVaultController(PasswordVaultService service, PasswordManagerProperties properties, RateLimiter limiter) {
		this.service = service;
		this.properties = properties;
		this.limiter = limiter;
		this.policy = new RateLimitPolicy("password-vault.user", properties.vaultRateLimit(), properties.vaultRateLimitPeriod());
	}

	@PostMapping("/api/v1/me/password-vault")
	ResponseEntity<PasswordVaultMetadata> createPasswordVault(@AuthenticationPrincipal AuthenticatedUser caller,
			@RequestBody(required = false) PasswordVaultCreate request) {
		gate(caller);
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
				.body(service.create(caller.userId(), request));
	}

	@GetMapping("/api/v1/me/password-vault")
	ResponseEntity<PasswordVaultMetadata> getPasswordVault(@AuthenticationPrincipal AuthenticatedUser caller) {
		gate(caller);
		return ok(service.metadata(caller.userId()));
	}

	@PutMapping("/api/v1/me/password-vault/crypto")
	ResponseEntity<PasswordVaultMetadata> updatePasswordVaultCrypto(@AuthenticationPrincipal AuthenticatedUser caller,
			@RequestBody(required = false) PasswordVaultCryptoUpdate request) {
		gate(caller);
		return ok(service.updateCrypto(caller.userId(), request));
	}

	@DeleteMapping("/api/v1/me/password-vault")
	ResponseEntity<Void> deletePasswordVault(@AuthenticationPrincipal AuthenticatedUser caller) {
		gate(caller);
		service.deleteVault(caller.userId());
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	@GetMapping("/api/v1/me/password-vault/export")
	ResponseEntity<PasswordVaultExport> exportPasswordVault(@AuthenticationPrincipal AuthenticatedUser caller) {
		gate(caller);
		return ok(service.export(caller.userId()));
	}

	@PostMapping("/api/v1/me/password-vault/devices")
	ResponseEntity<PasswordVaultDevice> registerPasswordVaultDevice(@AuthenticationPrincipal AuthenticatedUser caller,
			@RequestBody(required = false) PasswordVaultDeviceRegister request) {
		gate(caller);
		return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
				.body(service.registerDevice(caller.userId(), request));
	}

	@GetMapping("/api/v1/me/password-vault/devices")
	ResponseEntity<PasswordVaultDevicePage> listPasswordVaultDevices(@AuthenticationPrincipal AuthenticatedUser caller) {
		gate(caller);
		return ok(service.devices(caller.userId()));
	}

	@PostMapping("/api/v1/me/password-vault/devices/{deviceId}/revoke")
	ResponseEntity<PasswordVaultDevice> revokePasswordVaultDevice(@AuthenticationPrincipal AuthenticatedUser caller,
			@PathVariable UUID deviceId) {
		gate(caller);
		return ok(service.revokeDevice(caller.userId(), deviceId));
	}

	@GetMapping("/api/v1/me/password-vault/entries/{entryId}")
	ResponseEntity<PasswordVaultEntry> getPasswordVaultEntry(@AuthenticationPrincipal AuthenticatedUser caller,
			@PathVariable UUID entryId, @RequestParam UUID deviceId) {
		gate(caller);
		return ok(service.getEntry(caller.userId(), deviceId, entryId));
	}

	@PutMapping("/api/v1/me/password-vault/entries/{entryId}")
	ResponseEntity<PasswordVaultEntry> putPasswordVaultEntry(@AuthenticationPrincipal AuthenticatedUser caller,
			@PathVariable UUID entryId, @RequestBody(required = false) PasswordVaultEntryPut request) {
		gate(caller);
		return ok(service.putEntry(caller.userId(), entryId, request));
	}

	@DeleteMapping("/api/v1/me/password-vault/entries/{entryId}")
	ResponseEntity<Void> deletePasswordVaultEntry(@AuthenticationPrincipal AuthenticatedUser caller,
			@PathVariable UUID entryId, @RequestParam UUID deviceId, @RequestParam long baseRevision) {
		gate(caller);
		service.deleteEntry(caller.userId(), deviceId, entryId, baseRevision);
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	@PostMapping("/api/v1/me/password-vault/entries/batch")
	ResponseEntity<PasswordVaultEntryBatchResult> mutatePasswordVaultEntries(
			@AuthenticationPrincipal AuthenticatedUser caller,
			@RequestBody(required = false) PasswordVaultEntryBatch request) {
		gate(caller);
		return ok(service.mutate(caller.userId(), request));
	}

	@GetMapping("/api/v1/me/password-vault/changes")
	ResponseEntity<PasswordVaultEntryChangePage> getPasswordVaultChanges(@AuthenticationPrincipal AuthenticatedUser caller,
			@RequestParam UUID deviceId, @RequestParam(defaultValue = "0") long sinceRevision,
			@RequestParam(required = false) Integer limit) {
		gate(caller);
		return ok(service.changes(caller.userId(), deviceId, sinceRevision, limit));
	}

	private void gate(AuthenticatedUser caller) {
		if (!properties.enabled()) {
			throw PasswordVaultService.notFound();
		}
		limiter.tryConsume(policy, caller.userId().toString()).orThrow();
		if (caller.isGuest()) {
			throw new ApiException(ApiErrorCode.GUEST_NOT_ALLOWED, HttpStatus.FORBIDDEN,
					"Sign in to use the password vault.");
		}
	}

	private static <T> ResponseEntity<T> ok(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}
}
