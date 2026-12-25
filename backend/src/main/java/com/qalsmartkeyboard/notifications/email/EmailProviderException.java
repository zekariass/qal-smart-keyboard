package com.qalsmartkeyboard.notifications.email;

/**
 * A real e-mail provider did not accept a message. Carries no cause, address, body or provider text (a provider's
 * error text can echo the recipient), only whether a later retry can succeed. {@link TemplatedEmailCodeSender} turns
 * it into an {@link com.qalsmartkeyboard.notifications.EmailDeliveryException}.
 */
final class EmailProviderException extends RuntimeException {

	private final boolean transientFailure;

	/**
	 * @param message          fixed text without personal data
	 * @param transientFailure {@code true} for 429, 5xx, timeouts and connection errors; {@code false} for a request
	 *                         the provider will always refuse (4xx, bad token, malformed response)
	 */
	EmailProviderException(String message, boolean transientFailure) {
		super(message, null, false, false);
		this.transientFailure = transientFailure;
	}

	boolean transientFailure() {
		return transientFailure;
	}
}
