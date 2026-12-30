package com.qalsmartkeyboard.identity;

/**
 * Port that guest creation uses to read the owner's per-connection limit (ADR 0008 amendment 2026-12-30). Implemented
 * by the {@code usage} module, which owns the guest trial settings ({@code guest_trial_settings}, edited in the admin
 * console); identity never depends on usage. Without an implementation guest creation uses
 * {@link #DEFAULT_BASIC_GUESTS_PER_CONNECTION}.
 */
public interface GuestTrialLimits {

	/** The default of {@link #basicGuestsPerConnectionPerDay()}: generous, because carriers share one IP widely. */
	int DEFAULT_BASIC_GUESTS_PER_CONNECTION = 10;

	/**
	 * How many new BASIC guests one internet connection (client IP) may create per UTC day that still get free credits
	 * on their first day; later ones are still created, with no free credits that day. VERIFIED guests do not count.
	 * At least 1.
	 */
	int basicGuestsPerConnectionPerDay();
}
