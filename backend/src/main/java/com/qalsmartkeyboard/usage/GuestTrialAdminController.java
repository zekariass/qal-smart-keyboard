package com.qalsmartkeyboard.usage;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.usage.GuestTrialAdmin.SettingsDto;
import com.qalsmartkeyboard.usage.GuestTrialAdmin.SettingsUpdate;

/** {@code getGuestTrialSettings} and {@code replaceGuestTrialSettings} (admin, ADR 0008 amendment 2026-12-30). */
@RestController
class GuestTrialAdminController {

	static final String PATH = "/admin/v1/guest-trial/settings";

	private final GuestTrialAdmin admin;

	GuestTrialAdminController(GuestTrialAdmin admin) {
		this.admin = admin;
	}

	@GetMapping(PATH)
	ResponseEntity<SettingsDto> get(@AuthenticationPrincipal AuthenticatedUser user) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(admin.get(user));
	}

	@PutMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<SettingsDto> replace(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody SettingsUpdate body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(admin.replace(user, body));
	}
}
