package com.qalsmartkeyboard.monetization;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;

import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ApiFieldError;

/** Safe Problem helpers for the monetisation module. */
final class MonetizationErrors {

	private MonetizationErrors() {
	}

	static ApiException invalid(String field, String code, String message) {
		return new ApiException(ApiErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST, null,
				List.of(new ApiFieldError(field, code, message)), Map.of());
	}

	static ApiException notFound() {
		return new ApiException(ApiErrorCode.NOT_FOUND);
	}

	static ApiException adsDisabled() {
		return new ApiException(ApiErrorCode.ADVERTISING_DISABLED);
	}

	static ApiException rewardLimit() {
		return new ApiException(ApiErrorCode.REWARD_LIMIT_REACHED);
	}

	static ApiException conflict(String detail) {
		return new ApiException(ApiErrorCode.REQUEST_IN_PROGRESS, HttpStatus.CONFLICT, detail);
	}

	static String sha256Hex(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
