package com.qalsmartkeyboard.notifications.email;

/**
 * Port to an e-mail delivery service (ADR 0033). Development adapters: {@code log} and {@code capture}. The real vendor is
 * ZeptoMail ({@link ZeptoMailEmailSender}, chosen 2026-12-24); another vendor is one more implementation selected in
 * {@link EmailConfiguration}. Implementations must not log the body or the full address and
 * must not put either into exception messages.
 */
public interface EmailSender {

	/** Stable id for metrics and logs, e.g. {@code log}. */
	String id();

	/**
	 * @param to       the address
	 * @param subject  plain-text subject
	 * @param textBody plain-text body (no HTML, no tracking links)
	 * @throws RuntimeException if the provider did not accept the message (the message must not echo the address);
	 *                          an {@link EmailProviderException} says whether a later retry can succeed
	 */
	void send(String to, String subject, String textBody);
}
