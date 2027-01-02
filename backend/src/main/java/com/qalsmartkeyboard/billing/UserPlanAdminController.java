package com.qalsmartkeyboard.billing;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.billing.UserPlanAdmin.GrantRequest;
import com.qalsmartkeyboard.billing.UserPlanAdmin.SearchRequest;
import com.qalsmartkeyboard.billing.UserPlanAdmin.UserDetailDto;
import com.qalsmartkeyboard.billing.UserPlanAdmin.UserListDto;
import com.qalsmartkeyboard.identity.AuthenticatedUser;

/** The admin console's Users page: look an account up, give and remove Premium ({@link UserPlanAdmin}). */
@RestController
class UserPlanAdminController {

	private final UserPlanAdmin users;

	UserPlanAdminController(UserPlanAdmin users) {
		this.users = users;
	}

	/** POST, so that an email address or phone number never lands in a URL or an access log. */
	@PostMapping(path = "/admin/v1/users/search", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<UserListDto> search(@AuthenticationPrincipal AuthenticatedUser user, @RequestBody SearchRequest body) {
		return ok(users.search(user, body));
	}

	@GetMapping("/admin/v1/users/{userId}")
	ResponseEntity<UserDetailDto> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID userId) {
		return ok(users.get(user, userId));
	}

	@PutMapping(path = "/admin/v1/users/{userId}/premium", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<UserDetailDto> grant(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID userId,
			@RequestBody GrantRequest body) {
		return ok(users.grant(user, userId, body));
	}

	@DeleteMapping("/admin/v1/users/{userId}/premium")
	ResponseEntity<UserDetailDto> revoke(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID userId) {
		return ok(users.revoke(user, userId));
	}

	private static <T> ResponseEntity<T> ok(T body) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}
}
