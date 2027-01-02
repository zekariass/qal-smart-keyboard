package com.qalsmartkeyboard.passwordmanager;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

/** DTOs of the PasswordManager contract. Ciphertext members are standard base64 and are never logged. */
final class PasswordManagerDtos {

	private PasswordManagerDtos() {
	}

	public record KdfParameters(Integer memoryKiB, Integer iterations, Integer parallelism) {
	}

	public record PasswordVaultCreate(UUID vaultId, String kdfAlgorithm, Integer kdfVersion, String kdfSalt,
			KdfParameters kdfParameters, String wrappedDekNonce, String wrappedDekCiphertext,
			String recoveryWrappedDekNonce, String recoveryWrappedDekCiphertext, Integer cryptoVersion) {
	}

	public record PasswordVaultCryptoUpdate(String kdfAlgorithm, Integer kdfVersion, String kdfSalt,
			KdfParameters kdfParameters, String wrappedDekNonce, String wrappedDekCiphertext,
			String recoveryWrappedDekNonce, String recoveryWrappedDekCiphertext, Integer cryptoVersion,
			Long expectedRevision, Long expectedCryptoRevision) {
	}

	/**
	 * {@code entryCount}: entries that are not deleted. {@code entryLimit}: the most the account may hold, absent for no
	 * limit (Premium).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PasswordVaultMetadata(UUID vaultId, String status, String kdfAlgorithm, Integer kdfVersion, String kdfSalt,
			KdfParameters kdfParameters, String wrappedDekNonce, String wrappedDekCiphertext,
			String recoveryWrappedDekNonce, String recoveryWrappedDekCiphertext, Integer cryptoVersion, Long revision,
			Instant createdAt, Instant updatedAt, Long cryptoRevision, Integer entryCount, Integer entryLimit) {

		PasswordVaultMetadata withEntries(int count, Integer limit) {
			return new PasswordVaultMetadata(vaultId, status, kdfAlgorithm, kdfVersion, kdfSalt, kdfParameters,
					wrappedDekNonce, wrappedDekCiphertext, recoveryWrappedDekNonce, recoveryWrappedDekCiphertext,
					cryptoVersion, revision, createdAt, updatedAt, cryptoRevision, count, limit);
		}
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PasswordVaultEntry(UUID entryId, Long revision, String nonce, String ciphertext, Integer cryptoVersion,
			Boolean deleted, Instant createdAt, Instant updatedAt, Instant deletedAt) {
	}

	public record PasswordVaultEntryPut(UUID deviceId, Long baseRevision, String nonce, String ciphertext,
			Integer cryptoVersion) {
	}

	public record PasswordVaultEntryMutation(UUID entryId, Long baseRevision, String nonce, String ciphertext,
			Integer cryptoVersion, Boolean deleted) {
	}

	public record PasswordVaultEntryBatch(UUID deviceId, List<PasswordVaultEntryMutation> mutations) {
	}

	public record PasswordVaultEntryResult(UUID entryId, Long revision, String status) {
	}

	public record PasswordVaultEntryBatchResult(Long vaultRevision, List<PasswordVaultEntryResult> results) {
	}

	public record PasswordVaultEntryChangePage(List<PasswordVaultEntry> entries, Long vaultRevision, Boolean hasMore) {
	}

	public record PasswordVaultDeviceRegister(UUID deviceId, String deviceName, String platform) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PasswordVaultDevice(UUID id, UUID deviceId, String deviceName, String platform, String status,
			Long lastSyncRevision, Instant lastSyncAt, Instant registeredAt, Instant revokedAt) {
	}

	public record PasswordVaultDevicePage(List<PasswordVaultDevice> devices) {
	}

	public record PasswordVaultExport(PasswordVaultMetadata vault, List<PasswordVaultEntry> entries, Instant exportedAt) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PasswordWebsite(UUID id, String slug, String name, String canonicalUrl, List<String> domains, String category,
			String iconUrl, List<String> androidPackageNames, List<String> signingCertificates, String description,
			Boolean isVerified, Boolean isActive, Integer sortOrder, Long catalogVersion, Instant createdAt,
			Instant updatedAt) {
	}

	public record PasswordWebsiteUpsert(String slug, String name, String canonicalUrl, List<String> domains, String category,
			String iconUrl, List<String> androidPackageNames, List<String> signingCertificates, String description,
			Boolean isVerified, Boolean isActive, Integer sortOrder) {
	}

	public record PasswordWebsiteStatusUpdate(Boolean active) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PasswordWebsitePage(List<PasswordWebsite> websites, String nextCursor, Long catalogVersion) {
	}

	public record PasswordWebsiteCategoryCount(String category, Integer websiteCount) {
	}

	public record PasswordWebsiteCategories(List<PasswordWebsiteCategoryCount> categories, Long catalogVersion) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PasswordWebsiteCatalogVersion(Long catalogVersion, Instant updatedAt) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PasswordWebsiteChange(PasswordWebsite website, Boolean deleted) {
	}

	public record PasswordWebsiteChangePage(List<PasswordWebsiteChange> changes, Long catalogVersion, Boolean hasMore) {
	}
}
