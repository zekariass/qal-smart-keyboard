package com.qalsmartkeyboard.privacy;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Deletion of unused guest accounts (ADR 0020, rule {@value InactiveGuestRetention#INACTIVE_GUESTS}). The idle period
 * is the rule's period, set like every other one with {@code qal.retention.periods.inactive-guest-accounts} (default
 * 90 days); this switch only turns the rule off.
 *
 * @param enabled whether the retention job hands inactive guests to the account deletion executor; {@code false}
 *                keeps every guest (the rule stays listed in the policy)
 */
@ConfigurationProperties("qal.retention.inactive-guests")
record InactiveGuestProperties(@DefaultValue("true") boolean enabled) {
}
