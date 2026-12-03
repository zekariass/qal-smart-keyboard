package com.qalsmartkeyboard.passwordmanager;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.administration.AdminAccess;
import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsite;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsitePage;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteStatusUpdate;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteUpsert;

/** Administrator management of the global website catalogue. Uses the existing admin-role and audit infrastructure. */
@RestController
class AdminPasswordWebsiteCatalogController {

	static final String READ = "password_catalog:read";
	static final String MANAGE = "password_catalog:manage";

	private final PasswordWebsiteCatalogService service;
	private final AdminAccess admins;

	AdminPasswordWebsiteCatalogController(PasswordWebsiteCatalogService service, AdminAccess admins) {
		this.service = service;
		this.admins = admins;
	}

	@GetMapping("/admin/v1/password-manager/websites")
	PasswordWebsitePage listAdminPasswordManagerWebsites(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestParam(required = false) String query, @RequestParam(required = false) String category,
			@RequestParam(required = false) Boolean active, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		admins.require(user, READ, "PASSWORD_CATALOG_LIST", "PASSWORD_WEBSITE", null);
		return service.listAdmin(query, category, active, cursor, limit);
	}

	@GetMapping("/admin/v1/password-manager/websites/{websiteId}")
	PasswordWebsite getAdminPasswordManagerWebsite(@AuthenticationPrincipal AuthenticatedUser user,
			@PathVariable UUID websiteId) {
		admins.require(user, READ, "PASSWORD_CATALOG_READ", "PASSWORD_WEBSITE", websiteId.toString());
		return service.adminWebsite(websiteId);
	}

	@PostMapping("/admin/v1/password-manager/websites")
	ResponseEntity<PasswordWebsite> createAdminPasswordManagerWebsite(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody(required = false) PasswordWebsiteUpsert request) {
		admins.require(user, MANAGE, "PASSWORD_CATALOG_CREATE", "PASSWORD_WEBSITE", null);
		return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
	}

	@PutMapping("/admin/v1/password-manager/websites/{websiteId}")
	PasswordWebsite updateAdminPasswordManagerWebsite(@AuthenticationPrincipal AuthenticatedUser user,
			@PathVariable UUID websiteId, @RequestBody(required = false) PasswordWebsiteUpsert request) {
		admins.require(user, MANAGE, "PASSWORD_CATALOG_UPDATE", "PASSWORD_WEBSITE", websiteId.toString());
		return service.update(websiteId, request);
	}

	@PatchMapping("/admin/v1/password-manager/websites/{websiteId}/status")
	PasswordWebsite updateAdminPasswordManagerWebsiteStatus(@AuthenticationPrincipal AuthenticatedUser user,
			@PathVariable UUID websiteId, @RequestBody(required = false) PasswordWebsiteStatusUpdate request) {
		admins.require(user, MANAGE, "PASSWORD_CATALOG_STATUS", "PASSWORD_WEBSITE", websiteId.toString());
		return service.updateStatus(websiteId, request);
	}

	@DeleteMapping("/admin/v1/password-manager/websites/{websiteId}")
	ResponseEntity<Void> deleteAdminPasswordManagerWebsite(@AuthenticationPrincipal AuthenticatedUser user,
			@PathVariable UUID websiteId) {
		admins.require(user, MANAGE, "PASSWORD_CATALOG_DELETE", "PASSWORD_WEBSITE", websiteId.toString());
		service.delete(websiteId);
		return ResponseEntity.noContent().build();
	}
}
