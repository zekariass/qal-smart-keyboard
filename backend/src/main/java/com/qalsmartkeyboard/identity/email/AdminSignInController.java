package com.qalsmartkeyboard.identity.email;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.identity.email.AdminSignInService.PendingCode;
import com.qalsmartkeyboard.identity.email.AdminSignInService.SignedIn;
import com.qalsmartkeyboard.identity.session.AuthSessionDto;
import com.qalsmartkeyboard.identity.session.SessionContext;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Admin console sign-in (ADR 0019 amendment 2026-12-30): {@code startAdminSignIn} and {@code verifyAdminSignIn}.
 * Anonymous ({@code security: [{}]}, any {@code Authorization} header is ignored, see {@code ApiPaths}); under
 * {@code /admin/v1}, so the admin console's CORS origins apply. The client IP is
 * {@link HttpServletRequest#getRemoteAddr()}.
 */
@RestController
class AdminSignInController {

	private final AdminSignInService service;

	AdminSignInController(AdminSignInService service) {
		this.service = service;
	}

	/** {@code AdminSignInStartRequest}. */
	record AdminSignInStartRequest(@NotBlank @Size(max = 8192) String idToken, @NotBlank @Size(max = 256) String nonce) {

		@Override
		public String toString() {
			return "AdminSignInStartRequest[...]";
		}
	}

	/** {@code AdminSignInVerifyRequest}. */
	record AdminSignInVerifyRequest(@NotNull UUID challengeId, @NotNull @Pattern(regexp = "^[0-9]{6}$") String code) {

		@Override
		public String toString() {
			return "AdminSignInVerifyRequest[challengeId=" + challengeId + ", code=<redacted>]";
		}
	}

	/** {@code AdminSignInChallenge}. */
	record AdminSignInChallenge(UUID challengeId, String maskedEmail, Instant expiresAt, Instant resendAvailableAt,
			int codeLength) {

		static AdminSignInChallenge of(PendingCode pending) {
			return new AdminSignInChallenge(pending.challengeId(), pending.maskedEmail(), pending.expiresAt(),
					pending.resendAvailableAt(), pending.codeLength());
		}
	}

	@PostMapping(path = "/admin/v1/auth/google", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<AdminSignInChallenge> start(@Valid @RequestBody AdminSignInStartRequest body,
			HttpServletRequest request) {
		PendingCode pending = service.start(body.idToken(), body.nonce(), request.getRemoteAddr());
		return ResponseEntity.status(HttpStatus.ACCEPTED).cacheControl(CacheControl.noStore())
				.body(AdminSignInChallenge.of(pending));
	}

	@PostMapping(path = "/admin/v1/auth/verify", consumes = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<AuthSessionDto> verify(@Valid @RequestBody AdminSignInVerifyRequest body,
			HttpServletRequest request) {
		SignedIn signedIn = service.verify(body.challengeId(), body.code(),
				new SessionContext(null, request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT)),
				request.getRemoteAddr());
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.body(AuthSessionDto.of(signedIn.session(), signedIn.user(), false));
	}
}
