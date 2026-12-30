package com.qalsmartkeyboard.identity;

import java.util.UUID;

/**
 * What the admin console sign-in (ADR 0019 amendment 2026-12-30: Google, then a 6-digit code e-mailed to a second
 * address) needs from the {@code administration} module. Identity owns the sign-in; administration owns admin roles
 * and the audit trail and implements this interface, so identity never depends on administration.
 *
 * <p>Implementations write audit rows in their own transaction, so a refusal is kept even when the request fails.
 */
public interface AdminConsoleAccess {

	/** The two sign-in steps, audited as {@code ADMIN_SIGN_IN_START} and {@code ADMIN_SIGN_IN_VERIFY}. */
	enum Step {
		START, VERIFY
	}

	/** As the audit trail's outcomes. */
	enum Outcome {
		SUCCESS, FAILURE, DENIED
	}

	/** Whether the admin surface is on ({@code qal.admin.enabled}); when off, sign-in answers 404 like every admin call. */
	boolean enabled();

	/** Whether the user is a registered, active account with at least one unexpired admin role. */
	boolean isAdmin(UUID userId);

	/**
	 * Records one sign-in outcome.
	 *
	 * @param userId      the account, or {@code null} when the Google account is not a Zekey user
	 * @param challengeId the code challenge, or {@code null} before one exists
	 * @param reason      a short lower-case code such as {@code code_sent} or {@code wrong_code}; never an address,
	 *                    token or code
	 */
	void audit(Step step, UUID userId, UUID challengeId, Outcome outcome, String reason);
}
