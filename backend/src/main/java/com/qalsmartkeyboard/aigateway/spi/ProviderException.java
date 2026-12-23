package com.qalsmartkeyboard.aigateway.spi;

import java.time.Duration;
import java.util.Objects;

/**
 * Typed provider failures (B5.1, ADR 0014). Adapters throw only these. Messages are fixed text and the cause chain is
 * never a provider response: provider raw errors, bodies, prompts and user text are never carried or logged (SD 19).
 * The pipeline (B5.2/B5.3) decides retry, fallback, circuit-breaker accounting and the contract {@code code}; each
 * {@link Kind} carries the default so the mapping lives in one place.
 *
 * <p><b>Provider cost of a failed call</b> (ADR 0014 "Cost cap", amendment 2026-12). A call that failed after it reached
 * the vendor may still be billed: {@link Kind#billable()} says the vendor may have done (and charge for) the work,
 * {@link #dispatched()} says the request left this process, and {@link #reportedUsage()} carries the vendor's own usage
 * figures when the failing answer had them (a truncated answer, a refusal). The router books the reported usage, else a
 * conservative estimate, against the provider's daily spend cap; the user is never charged for a failed call.
 */
public abstract sealed class ProviderException extends RuntimeException {

	/**
	 * Failure classes. {@code contractCode} is the {@code Problem.code} the gateway answers with when no fallback
	 * succeeds (null for failures that are not a client-visible outcome); {@code retryable} says a retry on the same
	 * route can help (the pipeline still bounds it); {@code countsAgainstHealth} feeds the circuit breaker (the
	 * provider, not the request, is at fault); {@code billable} says the vendor may have processed the request and bill
	 * for it although it failed (a timeout or a client abort while the model runs, a refusal, an unusable or truncated
	 * answer), so its cost is booked against the provider's spend cap. Not billable: the vendor refused the call at its
	 * front door (credentials, our quota) or could not be reached or failed (5xx), and a language pair it does not serve.
	 */
	public enum Kind {
		UNAVAILABLE("PROVIDER_UNAVAILABLE", true, true, false),
		TIMEOUT("PROVIDER_TIMEOUT", true, true, true),
		CONTENT_REJECTED("CONTENT_REJECTED", false, false, true),
		UNSUPPORTED_LANGUAGE_PAIR("LANGUAGE_PAIR_UNAVAILABLE", false, false, false),
		QUOTA_EXHAUSTED_AT_PROVIDER("PROVIDER_UNAVAILABLE", false, true, false),
		AUTHENTICATION_FAILED("PROVIDER_UNAVAILABLE", false, true, false),
		INVALID_RESPONSE("PROVIDER_UNAVAILABLE", true, true, true),
		/**
		 * The answer was cut at the output-token cap ({@code finish_reason: length}) for a task that needs the whole
		 * result: the provider worked, the request was too big for the cap (or a reasoning model spent it), so it is no
		 * health signal; answered as an output-check failure (nothing charged).
		 */
		OUTPUT_TRUNCATED("OUTPUT_GUARDRAIL_FAILED", false, false, true),
		CANCELLED(null, false, false, true);

		private final String contractCode;
		private final boolean retryable;
		private final boolean countsAgainstHealth;
		private final boolean billable;

		Kind(String contractCode, boolean retryable, boolean countsAgainstHealth, boolean billable) {
			this.contractCode = contractCode;
			this.retryable = retryable;
			this.countsAgainstHealth = countsAgainstHealth;
			this.billable = billable;
		}

		public String contractCode() {
			return contractCode;
		}

		public boolean retryable() {
			return retryable;
		}

		public boolean countsAgainstHealth() {
			return countsAgainstHealth;
		}

		/** The vendor may bill a call that failed this way once it was sent (booked against the spend cap). */
		public boolean billable() {
			return billable;
		}
	}

	private final Kind kind;
	private final String providerCode;
	private final boolean dispatched;
	private final ProviderUsage reportedUsage;

	private ProviderException(Kind kind, String providerCode, String message, Throwable cause) {
		this(kind, providerCode, message, cause, true, null);
	}

	private ProviderException(Kind kind, String providerCode, String message, Throwable cause, boolean dispatched,
			ProviderUsage reportedUsage) {
		super(message, cause);
		this.kind = Objects.requireNonNull(kind);
		this.providerCode = Objects.requireNonNull(providerCode);
		this.dispatched = dispatched;
		this.reportedUsage = reportedUsage;
	}

	public Kind kind() {
		return kind;
	}

	public String providerCode() {
		return providerCode;
	}

	/**
	 * False only when the adapter knows the request never left this process (an interrupt before the send, a connect
	 * timeout): nothing can be billed. True otherwise, the conservative default for cost accounting.
	 */
	public boolean dispatched() {
		return dispatched;
	}

	/** The vendor's usage figures for the failed call, when its answer reported them; null otherwise. */
	public ProviderUsage reportedUsage() {
		return reportedUsage;
	}

	/** Network failure, connection refused, HTTP 5xx or a misconfigured integration. */
	public static final class Unavailable extends ProviderException {
		public Unavailable(String providerCode, Throwable cause) {
			super(Kind.UNAVAILABLE, providerCode, "provider unavailable", cause);
		}
	}

	/** The call exceeded the caller's deadline. */
	public static final class Timeout extends ProviderException {
		public Timeout(String providerCode, Throwable cause) {
			this(providerCode, cause, true);
		}

		/** @param dispatched false for a connect timeout: the request was never sent */
		public Timeout(String providerCode, Throwable cause, boolean dispatched) {
			super(Kind.TIMEOUT, providerCode, "provider timed out", cause, dispatched, null);
		}
	}

	/** The provider safety filter or policy refused the content. Not retried, not a provider-health signal. */
	public static final class ContentRejected extends ProviderException {
		public ContentRejected(String providerCode) {
			this(providerCode, null);
		}

		/** @param reportedUsage the vendor's usage figures of the refusal, or null */
		public ContentRejected(String providerCode, ProviderUsage reportedUsage) {
			super(Kind.CONTENT_REJECTED, providerCode, "provider rejected the content", null, true, reportedUsage);
		}
	}

	/** The provider does not serve this language pair (or feature). */
	public static final class UnsupportedLanguagePair extends ProviderException {
		public UnsupportedLanguagePair(String providerCode) {
			super(Kind.UNSUPPORTED_LANGUAGE_PAIR, providerCode, "language pair not supported by provider", null);
		}
	}

	/** Our account at the provider is out of quota or credit (HTTP 429/402 from the vendor): alert ops, route away. */
	public static final class QuotaExhaustedAtProvider extends ProviderException {
		private final Duration retryAfter;

		public QuotaExhaustedAtProvider(String providerCode, Duration retryAfter) {
			super(Kind.QUOTA_EXHAUSTED_AT_PROVIDER, providerCode, "provider quota exhausted", null);
			this.retryAfter = retryAfter;
		}

		/** The vendor Retry-After hint, or null. */
		public Duration retryAfter() {
			return retryAfter;
		}
	}

	/** Our credential was refused (HTTP 401/403). Misconfiguration: page someone, never retry. */
	public static final class AuthenticationFailed extends ProviderException {
		public AuthenticationFailed(String providerCode) {
			super(Kind.AUTHENTICATION_FAILED, providerCode, "provider credentials rejected", null);
		}
	}

	/** The answer was malformed, incomplete or truncated, so it cannot be settled or shown. */
	public static final class InvalidResponse extends ProviderException {
		public InvalidResponse(String providerCode, Throwable cause) {
			super(Kind.INVALID_RESPONSE, providerCode, "provider response invalid", cause);
		}
	}

	/** The answer hit the output-token cap and the task cannot use a partial result (every task but AI_CHAT). */
	public static final class OutputTruncated extends ProviderException {
		public OutputTruncated(String providerCode) {
			this(providerCode, null);
		}

		/** @param reportedUsage the vendor's usage figures of the cut answer (known when it arrives), or null */
		public OutputTruncated(String providerCode, ProviderUsage reportedUsage) {
			super(Kind.OUTPUT_TRUNCATED, providerCode, "provider output truncated at the token cap", null, true,
					reportedUsage);
		}
	}

	/** The calling thread was interrupted (client went away, shutdown). The interrupt flag is restored. */
	public static final class Cancelled extends ProviderException {
		public Cancelled(String providerCode) {
			this(providerCode, true);
		}

		/** @param dispatched false when the interrupt came before the request was sent */
		public Cancelled(String providerCode, boolean dispatched) {
			super(Kind.CANCELLED, providerCode, "provider call cancelled", null, dispatched, null);
		}
	}
}
