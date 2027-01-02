package com.qalsmartkeyboard.identity.oauth;

/**
 * Google ID-token verification for other parts of the identity module (the admin console sign-in): the same verifier,
 * client ids ({@code ZEKEY_GOOGLE_CLIENT_IDS}), JWKS cache and checks as app sign-in ({@link JwksIdTokenVerifier}:
 * signature, issuer, audience, expiry, nonce; the e-mail only when {@code email_verified}).
 */
public final class GoogleIdTokens {

	/** The outcome of one verification. */
	public sealed interface Result {

		/**
		 * @param subject the Google account id ({@code sub})
		 * @param email   the address if Google says it is verified, else {@code null}
		 */
		record Accepted(String subject, String email) implements Result {

			/** Never prints the subject or the address. */
			@Override
			public String toString() {
				return "Accepted[<redacted>]";
			}
		}

		/** @param reason the failure's enum name in lower case (e.g. {@code bad_nonce}); never token content */
		record Rejected(String reason) implements Result {
		}

		/** Google's signing keys cannot be fetched right now. */
		record Unavailable() implements Result {
		}

		/** Google sign-in is off on this server (no client ids). */
		record Off() implements Result {
		}
	}

	/** {@code null} when Google sign-in is off. */
	private final JwksIdTokenVerifier verifier;

	GoogleIdTokens(JwksIdTokenVerifier verifier) {
		this.verifier = verifier;
	}

	JwksIdTokenVerifier verifier() {
		return verifier;
	}

	public Result verify(String idToken, String nonce) {
		if (verifier == null) {
			return new Result.Off();
		}
		try {
			VerifiedIdToken token = verifier.verify(idToken, nonce);
			return new Result.Accepted(token.subject(), token.email());
		}
		catch (IdTokenVerificationException e) {
			return e.failure().unavailable() ? new Result.Unavailable()
					: new Result.Rejected(e.failure().name().toLowerCase(java.util.Locale.ROOT));
		}
	}
}
