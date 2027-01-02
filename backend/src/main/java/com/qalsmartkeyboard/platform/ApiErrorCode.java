package com.qalsmartkeyboard.platform;

import org.springframework.http.HttpStatus;

/**
 * Stable machine-readable error codes returned in the {@code code} member of a Problem response.
 *
 * <p>The set is exactly the list in the {@code Problem.code} description of {@code contracts/openapi.yaml}
 * (the contract is authoritative; System Design 14.4 lists some older names). Each code carries a safe
 * English title and the default HTTP status; modules may override the status via
 * {@link ApiException#ApiException(ApiErrorCode, HttpStatus, String)}. Clients switch on the code, never the title.
 */
public enum ApiErrorCode {

	VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Request validation failed"),
	INPUT_TOO_LONG(HttpStatus.BAD_REQUEST, "Input is too long"),
	UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Authentication required"),
	GUEST_SESSION_INVALID(HttpStatus.UNAUTHORIZED, "Guest session is no longer valid"),
	TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Token expired"),
	REFRESH_TOKEN_REUSED(HttpStatus.UNAUTHORIZED, "Refresh token reuse detected"),
	OTP_INVALID(HttpStatus.UNAUTHORIZED, "One-time code is invalid"),
	OTP_EXPIRED(HttpStatus.UNAUTHORIZED, "One-time code expired"),
	OTP_TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "Too many one-time code attempts"),
	PHONE_REGION_NOT_SUPPORTED(HttpStatus.BAD_REQUEST, "Phone sign-in is not available for this number's country"),
	PHONE_CARRIER_NOT_SUPPORTED(HttpStatus.BAD_REQUEST, "Phone sign-in is not available for this carrier"),
	EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "Email is already registered"),
	INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Email or password is not correct"),
	ACCOUNT_LOCKED(HttpStatus.TOO_MANY_REQUESTS, "Too many wrong passwords"),
	EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN, "Email address is not verified"),
	EMAIL_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "Email sign-in or email delivery is not available"),
	RESET_CODE_INVALID(HttpStatus.BAD_REQUEST, "Reset code is not valid"),
	ATTESTATION_REQUIRED(HttpStatus.FORBIDDEN, "Device attestation required"),
	ATTESTATION_FAILED(HttpStatus.FORBIDDEN, "Device attestation failed"),
	ACCOUNT_SUSPENDED(HttpStatus.FORBIDDEN, "Account suspended"),
	DELETION_PENDING(HttpStatus.FORBIDDEN, "Account deletion is pending"),
	GUEST_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Not available to guest sessions"),
	FORBIDDEN(HttpStatus.FORBIDDEN, "Forbidden"),
	NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found"),
	METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed"),
	NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "Requested media type not available"),
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type"),
	REVISION_CONFLICT(HttpStatus.CONFLICT, "Revision conflict"),
	IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "Idempotency key reused with a different request"),
	REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "Request is already in progress"),
	ON_DEVICE_ONLY_PREFERRED(HttpStatus.FORBIDDEN, "Server AI is turned off in the settings"),
	CONSENT_REQUIRED(HttpStatus.FORBIDDEN, "Consent required"),
	FEATURE_NOT_ENTITLED(HttpStatus.FORBIDDEN, "Feature not included in the current plan"),
	QUOTA_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Allowance used"),
	RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many requests"),
	LANGUAGE_NOT_SUPPORTED(HttpStatus.BAD_REQUEST, "Language not supported"),
	LANGUAGE_PAIR_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Language pair currently unavailable"),
	PROFILE_NOT_ACTIVE(HttpStatus.UNPROCESSABLE_CONTENT, "Profile is not active"),
	OUTPUT_GUARDRAIL_FAILED(HttpStatus.UNPROCESSABLE_CONTENT, "Output rejected by guardrails"),
	CONTENT_REJECTED(HttpStatus.UNPROCESSABLE_CONTENT, "Content rejected"),
	PROVIDER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Provider temporarily unavailable"),
	PROVIDER_TIMEOUT(HttpStatus.SERVICE_UNAVAILABLE, "Provider timed out"),
	ZERO_RETENTION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Zero-retention routing unavailable"),
	UPLOAD_EXPIRED(HttpStatus.BAD_REQUEST, "Upload expired"),
	AUDIO_TOO_LONG(HttpStatus.BAD_REQUEST, "Audio is too long"),
	UNSUPPORTED_AUDIO_FORMAT(HttpStatus.BAD_REQUEST, "Unsupported audio format"),
	REALTIME_SESSION_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "Realtime session limit reached"),
	BILLING_POLICY_DENIED(HttpStatus.FORBIDDEN, "Billing policy does not allow this action"),
	PRODUCT_NOT_AVAILABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Product not available"),
	PRICE_NOT_AVAILABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Price not available"),
	PROMOTION_INVALID(HttpStatus.UNPROCESSABLE_CONTENT, "Promotion is not valid"),
	PAYMENT_METHOD_UNAVAILABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Payment method unavailable"),
	ORDER_NOT_PAYABLE(HttpStatus.CONFLICT, "Order cannot be paid"),
	ORDER_EXPIRED(HttpStatus.CONFLICT, "Order expired"),
	PAYMENT_VERIFICATION_FAILED(HttpStatus.UNPROCESSABLE_CONTENT, "Payment verification failed"),
	MANDATE_NOT_SUPPORTED(HttpStatus.UNPROCESSABLE_CONTENT, "Mandate not supported"),
	STORE_PURCHASE_INVALID(HttpStatus.UNPROCESSABLE_CONTENT, "Store purchase is not valid"),
	STORE_PURCHASE_ALREADY_LINKED(HttpStatus.CONFLICT, "Store purchase already linked"),
	SUBSCRIPTION_NOT_RENEWABLE(HttpStatus.CONFLICT, "Subscription cannot be renewed"),
	SEAT_UNAVAILABLE(HttpStatus.CONFLICT, "No seat available"),
	API_KEY_INVALID(HttpStatus.UNAUTHORIZED, "API key is invalid"),
	API_SCOPE_MISSING(HttpStatus.FORBIDDEN, "API key scope missing"),
	WEBHOOK_SIGNATURE_INVALID(HttpStatus.UNAUTHORIZED, "Webhook signature invalid"),
	APP_VERSION_UNSUPPORTED(HttpStatus.UPGRADE_REQUIRED, "App version is no longer supported"),
	PACK_REJECTED(HttpStatus.UNPROCESSABLE_CONTENT, "Language pack rejected"),
	PUBLICATION_CONFLICT(HttpStatus.CONFLICT, "Publication state conflict"),
	SYNC_CURSOR_EXPIRED(HttpStatus.GONE, "Sync cursor expired"),
	APPROVAL_REQUIRED(HttpStatus.FORBIDDEN, "A second admin must approve this action"),
	ADVERTISING_DISABLED(HttpStatus.FORBIDDEN, "Advertising is disabled"),
	REWARD_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS, "Reward limit reached"),
	REWARD_SESSION_INVALID(HttpStatus.CONFLICT, "Reward session is invalid"),
	THEME_UNAVAILABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Theme is not available"),
	BACKUP_ITEM_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "Backup item is too large"),
	BACKUP_QUOTA_EXCEEDED(HttpStatus.CONFLICT, "Backup storage limit reached"),
	PASSWORD_LIMIT_REACHED(HttpStatus.FORBIDDEN, "Free password limit reached"),
	PASSWORD_MANAGER_DISABLED(HttpStatus.SERVICE_UNAVAILABLE, "The password manager is temporarily unavailable"),
	INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error");

	private final HttpStatus defaultStatus;
	private final String title;

	ApiErrorCode(HttpStatus defaultStatus, String title) {
		this.defaultStatus = defaultStatus;
		this.title = title;
	}

	public HttpStatus defaultStatus() {
		return defaultStatus;
	}

	/** Short, safe, static English summary. Never contains user-supplied text. */
	public String title() {
		return title;
	}
}
