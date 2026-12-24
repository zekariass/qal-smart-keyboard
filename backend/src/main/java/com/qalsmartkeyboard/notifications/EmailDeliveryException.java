package com.qalsmartkeyboard.notifications;

/**
 * No e-mail provider is configured, or it did not accept a message. Never contains the code or the address.
 * {@link #transientFailure()} tells a caller whether asking again later can succeed (provider overloaded, rate limited,
 * unreachable) or not (rejected request, bad credentials, no provider configured).
 */
public class EmailDeliveryException extends RuntimeException {

	private final boolean transientFailure;

	public EmailDeliveryException(String message) {
		this(message, false);
	}

	public EmailDeliveryException(String message, boolean transientFailure) {
		super(message);
		this.transientFailure = transientFailure;
	}

	/** @return whether the failure is temporary (429, 5xx, timeout, connection error) */
	public boolean transientFailure() {
		return transientFailure;
	}
}
