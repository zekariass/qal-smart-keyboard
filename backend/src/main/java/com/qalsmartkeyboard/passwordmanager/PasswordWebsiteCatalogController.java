package com.qalsmartkeyboard.passwordmanager;

import java.time.Duration;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsite;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteCatalogVersion;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteCategories;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteChangePage;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsitePage;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitPolicy;
import com.qalsmartkeyboard.platform.ratelimit.RateLimiter;

/** User-facing global website catalogue (contract tag {@code PasswordWebsiteCatalog}). Read-only and cacheable by version. */
@RestController
class PasswordWebsiteCatalogController {

	private final PasswordWebsiteCatalogService service;
	private final PasswordManagerProperties properties;
	private final RateLimiter limiter;
	private final RateLimitPolicy policy;

	PasswordWebsiteCatalogController(PasswordWebsiteCatalogService service, PasswordManagerProperties properties,
			RateLimiter limiter) {
		this.service = service;
		this.properties = properties;
		this.limiter = limiter;
		this.policy = new RateLimitPolicy("password-catalog.user", properties.catalogueRateLimit(), Duration.ofMinutes(1));
	}

	@GetMapping("/api/v1/password-manager/websites")
	ResponseEntity<PasswordWebsitePage> listPasswordManagerWebsites(@AuthenticationPrincipal AuthenticatedUser caller,
			@RequestParam(required = false) String query, @RequestParam(required = false) String category,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		gate(caller);
		return ok(service.listPublic(query, category, cursor, limit));
	}

	@GetMapping("/api/v1/password-manager/websites/categories")
	ResponseEntity<PasswordWebsiteCategories> listPasswordManagerWebsiteCategories(
			@AuthenticationPrincipal AuthenticatedUser caller) {
		gate(caller);
		return ok(service.categories());
	}

	@GetMapping("/api/v1/password-manager/websites/version")
	ResponseEntity<PasswordWebsiteCatalogVersion> getPasswordManagerWebsiteCatalogVersion(
			@AuthenticationPrincipal AuthenticatedUser caller) {
		gate(caller);
		return ok(service.catalogVersion());
	}

	@GetMapping("/api/v1/password-manager/websites/changes")
	ResponseEntity<PasswordWebsiteChangePage> getPasswordManagerWebsiteChanges(
			@AuthenticationPrincipal AuthenticatedUser caller, @RequestParam(defaultValue = "0") long sinceVersion,
			@RequestParam(required = false) Integer limit) {
		gate(caller);
		return ok(service.changes(sinceVersion, limit));
	}

	@GetMapping("/api/v1/password-manager/websites/recently-updated")
	ResponseEntity<PasswordWebsitePage> getRecentlyUpdatedPasswordManagerWebsites(
			@AuthenticationPrincipal AuthenticatedUser caller, @RequestParam(required = false) Integer limit) {
		gate(caller);
		return ok(service.recentlyUpdated(limit));
	}

	@GetMapping("/api/v1/password-manager/websites/{websiteId}")
	ResponseEntity<PasswordWebsite> getPasswordManagerWebsite(@AuthenticationPrincipal AuthenticatedUser caller,
			@PathVariable UUID websiteId) {
		gate(caller);
		return ok(service.publicWebsite(websiteId));
	}

	private void gate(AuthenticatedUser caller) {
		if (!properties.enabled()) {
			throw PasswordVaultService.notFound();
		}
		limiter.tryConsume(policy, caller.userId().toString()).orThrow();
	}

	private static <T> ResponseEntity<T> ok(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}
}
