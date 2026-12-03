package com.qalsmartkeyboard.monetization;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.monetization.MonetizationDtos.AdvertisingConfigDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.CreateRewardSessionRequest;
import com.qalsmartkeyboard.monetization.MonetizationDtos.RewardSessionDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.SsvAckDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.ThemeCatalogDto;
import com.qalsmartkeyboard.monetization.MonetizationDtos.UserThemesDto;

import jakarta.servlet.http.HttpServletRequest;

/** Mobile rewarded-ad and backend theme APIs. */
@RestController
class MonetizationController {

	private final MonetizationService service;
	private final AdmobSsvVerifier verifier;

	MonetizationController(MonetizationService service, AdmobSsvVerifier verifier) {
		this.service = service;
		this.verifier = verifier;
	}

	@GetMapping("/api/v1/app-config/advertising")
	AdvertisingConfigDto advertising(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestHeader(name = "X-Client-Platform", defaultValue = "ANDROID") String platform,
			@RequestHeader(name = "X-App-Version", required = false) String appVersion, HttpServletRequest request) {
		return service.advertisingConfig(user, platform.toUpperCase(), appVersion, request);
	}

	@PostMapping("/api/v1/rewarded-ads/sessions")
	@ResponseStatus(HttpStatus.CREATED)
	RewardSessionDto createSession(@AuthenticationPrincipal AuthenticatedUser user,
			@RequestBody CreateRewardSessionRequest body,
			@RequestHeader(name = "X-Client-Platform", defaultValue = "ANDROID") String platform,
			@RequestHeader(name = "X-App-Version", required = false) String appVersion, HttpServletRequest request) {
		return service.createSession(user, body, platform.toUpperCase(), appVersion, request);
	}

	@GetMapping("/api/v1/rewarded-ads/sessions/{sessionId}")
	RewardSessionDto session(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID sessionId) {
		return service.sessionStatus(user, sessionId);
	}

	@GetMapping("/api/v1/themes")
	ThemeCatalogDto themes(@AuthenticationPrincipal AuthenticatedUser user) {
		return service.publishedThemes(user);
	}

	@GetMapping("/api/v1/me/themes")
	UserThemesDto myThemes(@AuthenticationPrincipal AuthenticatedUser user) {
		return service.myThemes(user);
	}

	/** Google's unauthenticated callback. A bare verification probe receives 200 without being treated as a reward. */
	@GetMapping("/api/v1/integrations/admob/ssv")
	SsvAckDto admobSsv(HttpServletRequest request) {
		String query = request.getQueryString();
		if (query == null || query.isBlank()) {
			return new SsvAckDto(true, "READY");
		}
		Map<String, String> parameters = verifier.verify(query);
		service.processVerifiedSsv(parameters);
		return new SsvAckDto(true, "RECEIVED");
	}
}
