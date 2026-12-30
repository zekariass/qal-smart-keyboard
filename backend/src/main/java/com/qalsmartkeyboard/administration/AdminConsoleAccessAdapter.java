package com.qalsmartkeyboard.administration;

import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.qalsmartkeyboard.identity.AdminConsoleAccess;

/**
 * Gives the identity module's admin console sign-in the admin-role check of {@link AdminAccess} and the
 * {@link AuditTrail}. Rows have entity type {@value #ENTITY_TYPE} (kept 2 years, {@link AuditRetention}) and metadata
 * {@code {"reason": ...}} only.
 */
@Component
class AdminConsoleAccessAdapter implements AdminConsoleAccess {

	static final String ENTITY_TYPE = "admin_sign_in";

	private final AdminAccess access;
	private final AuditTrail audit;

	AdminConsoleAccessAdapter(AdminAccess access, AuditTrail audit) {
		this.access = access;
		this.audit = audit;
	}

	@Override
	public boolean enabled() {
		return access.enabled();
	}

	@Override
	public boolean isAdmin(UUID userId) {
		return access.isAdmin(userId);
	}

	@Override
	public void audit(Step step, UUID userId, UUID challengeId, Outcome outcome, String reason) {
		audit.recordIndependently(new AuditTrail.Entry(userId, null, "ADMIN_SIGN_IN_" + step.name(), ENTITY_TYPE,
				challengeId == null ? null : challengeId.toString(), AuditTrail.Outcome.valueOf(outcome.name()),
				reason == null ? Map.of() : Map.of("reason", reason)));
	}
}
