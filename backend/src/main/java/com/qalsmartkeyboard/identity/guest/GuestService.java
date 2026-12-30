package com.qalsmartkeyboard.identity.guest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.identity.AttestationChecker;
import com.qalsmartkeyboard.identity.AttestationChecker.Evidence;
import com.qalsmartkeyboard.identity.DeviceAttestation;
import com.qalsmartkeyboard.identity.DeviceInfo;
import com.qalsmartkeyboard.identity.DeviceRegistrar;
import com.qalsmartkeyboard.identity.GuestTrialLimits;
import com.qalsmartkeyboard.identity.account.UserAccount;
import com.qalsmartkeyboard.identity.account.UserAccountStore;
import com.qalsmartkeyboard.identity.session.IssuedSession;
import com.qalsmartkeyboard.identity.session.SessionContext;
import com.qalsmartkeyboard.identity.session.SessionIssuer;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ApiFieldError;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitPolicy;
import com.qalsmartkeyboard.platform.ratelimit.RateLimiter;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * {@code POST /auth/guest} (SD 9.1, ADR 0008 and its amendment 2026-12-30): an anonymous {@code GUEST} account for the
 * small AI trial. <b>Play Integrity never decides whether a guest is created</b> (owner decision 2026-12-30): it only
 * decides the guest's trial tier.
 *
 * <ul>
 * <li><b>VERIFIED:</b> a valid Play Integrity / App Attest verdict over a fresh server nonce (or the dev mock's). Gets
 * the VERIFIED daily credits.</li>
 * <li><b>BASIC:</b> everything else: no attestation (direct build, no Google Play services, Play Integrity errored on the
 * phone), no verifier configured on the server (production until the owner sets Play Integrity up), a rejected or
 * unavailable verdict, a spent, expired or foreign nonce. Gets the smaller BASIC daily credits.</li>
 * </ul>
 *
 * <p>Order: platform (native only, else 400) → per-IP and per-installation rate limits (429; floods only) → attestation
 * if evidence was sent (consumes the nonce in its own committed transaction, calls the platform's verifier outside any
 * transaction) → one transaction that claims the installation, counts a BASIC guest for its connection
 * ({@link GuestConnections}, the IP is never stored), creates the {@code GUEST} user with its tier, registers the device
 * with the verdict and issues the session through the {@link SessionIssuer}.
 *
 * <p><b>Per-connection limit (BASIC only).</b> More than {@link GuestTrialLimits#basicGuestsPerConnectionPerDay()} new
 * BASIC guests from one connection on one UTC day are still created, but marked
 * {@code guest_trial_connection_limited}: they get no free credits on the day they were created, so the app shows its
 * usual sign-up prompt. VERIFIED guests do not count. The daily pool of free guest credits is the usage module's.
 *
 * <p><b>One guest per installation, no resume.</b> The contract says "creates (or resumes)", but the installation id is a
 * random value the client sends in clear inside TLS and the attestation does not bind to it, so resuming on the id alone
 * would let anyone who learns an id take over that guest. A second request for the same installation is refused with
 * 403 {@code GUEST_NOT_ALLOWED} (generic detail); that is now the only 403 of this endpoint.
 *
 * <p><b>Plan:</b> the {@code GUEST} plan is the effective plan of a {@code GUEST} account when it has no subscription
 * (SD 15.5), so no subscription row is written; the seeded {@code subscription_plans} row and its
 * {@code plan_entitlements} are what the entitlement resolver (B4.1) reads. Guests still cannot buy.
 */
public class GuestService {

	private static final Logger log = LoggerFactory.getLogger(GuestService.class);
	static final String DETAIL = "A guest session could not be created.";

	/** The trial tier of a guest ({@code users.guest_trial_tier}). */
	public enum Tier {
		VERIFIED, BASIC
	}

	/**
	 * @param user              the new guest account
	 * @param tier              its trial tier
	 * @param connectionLimited created over the per-connection limit: no free credits on its first day
	 */
	public record GuestSession(UserAccount user, IssuedSession session, Tier tier, boolean connectionLimited) {
	}

	private sealed interface Outcome {
		record Created(GuestSession guest) implements Outcome {
		}

		record InstallationTaken() implements Outcome {
		}
	}

	private final AttestationChecker attestation;
	private final ObjectProvider<DeviceRegistrar> devices;
	private final UserAccountStore accounts;
	private final SessionIssuer sessions;
	private final RateLimiter limiter;
	private final RateLimitPolicy perIp;
	private final RateLimitPolicy perInstallation;
	private final GuestConnections connections;
	private final ObjectProvider<GuestTrialLimits> limits;
	private final TransactionTemplate transactions;
	private final Clock clock;
	private final MeterRegistry meters;

	GuestService(AttestationChecker attestation, ObjectProvider<DeviceRegistrar> devices, UserAccountStore accounts,
			SessionIssuer sessions, RateLimiter limiter, RateLimitPolicy perIp, RateLimitPolicy perInstallation,
			GuestConnections connections, ObjectProvider<GuestTrialLimits> limits, TransactionTemplate transactions,
			Clock clock, MeterRegistry meters) {
		this.attestation = attestation;
		this.devices = devices;
		this.accounts = accounts;
		this.sessions = sessions;
		this.limiter = limiter;
		this.perIp = perIp;
		this.perInstallation = perInstallation;
		this.connections = connections;
		this.limits = limits;
		this.transactions = transactions;
		this.clock = clock;
		this.meters = meters;
	}

	/**
	 * @param evidence   may be {@code null} (the client sent none: it cannot attest)
	 * @param clientIp   the client's connection address for the limits (the trusted edge's {@code CF-Connecting-IP},
	 *                   else the peer); never stored, only a keyed daily hash of it
	 * @param sessionIp  the peer address recorded on the session row, as for every sign-in
	 * @throws ApiException 400 for a non-native platform, 429 over a rate limit, 403 {@code GUEST_NOT_ALLOWED} when the
	 *                      installation already has a guest
	 */
	public GuestSession create(UUID installationId, String platform, Evidence evidence, String clientIp,
			String sessionIp, String userAgent, String appVersion) {
		if (!"ANDROID".equals(platform) && !"IOS".equals(platform)) {
			count("invalid_platform");
			throw new ApiException(ApiErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST, null,
					List.of(new ApiFieldError("platform", "UNSUPPORTED_PLATFORM",
							"Guest sessions exist for ANDROID and IOS only.")), Map.of());
		}
		try {
			limiter.tryConsume(perIp, clientIp).orThrow();
			limiter.tryConsume(perInstallation, installationId.toString()).orThrow();
		}
		catch (ApiException e) {
			count("rate_limited");
			throw e;
		}
		Tier tier;
		DeviceAttestation deviceAttestation;
		String reason;
		if (evidence == null || evidence.token() == null || evidence.token().isBlank()) {
			tier = Tier.BASIC;
			deviceAttestation = null; // NOT_CHECKED
			reason = "no_attestation";
		}
		else {
			AttestationChecker.Result verdict = attestation.check(null, platform, evidence);
			switch (verdict.status()) {
				case VALID -> {
					tier = Tier.VERIFIED;
					deviceAttestation = new DeviceAttestation(verdict.provider(), "VALID", verdict.checkedAt());
				}
				case FAILED -> {
					tier = Tier.BASIC;
					deviceAttestation = new DeviceAttestation(verdict.provider(), "FAILED", verdict.checkedAt());
				}
				default -> {
					tier = Tier.BASIC;
					deviceAttestation = new DeviceAttestation(verdict.provider(), "UNSUPPORTED", verdict.checkedAt());
				}
			}
			reason = "attestation_" + verdict.status().name().toLowerCase(Locale.ROOT);
		}
		DeviceRegistrar registrar = devices.getIfAvailable();
		if (registrar == null) {
			count("no_device_registry");
			throw notAllowed();
		}
		Outcome outcome = transactions.execute(status -> {
			if (!registrar.claimGuestInstallation(installationId)) {
				return new Outcome.InstallationTaken();
			}
			Instant now = clock.instant();
			boolean connectionLimited = tier == Tier.BASIC
					&& connections.increment(LocalDate.ofInstant(now, ZoneOffset.UTC), clientIp) > perConnectionLimit();
			UserAccount user = accounts.createGuest(now, tier.name(), connectionLimited);
			UUID deviceId = registrar.register(user.id(),
					new DeviceInfo(installationId, platform, null, appVersion, null, null, null), deviceAttestation);
			IssuedSession session = sessions.issue(user, new SessionContext(deviceId, sessionIp, userAgent));
			return new Outcome.Created(new GuestSession(user, session, tier, connectionLimited));
		});
		return switch (outcome) {
			case Outcome.Created c -> {
				count("created");
				countTier(c.guest(), reason);
				log.info("Guest account {} created, trial tier {}{}", c.guest().user().id(), c.guest().tier(),
						c.guest().connectionLimited() ? " (over the per-connection limit: no free credits today)" : "");
				yield c.guest();
			}
			case Outcome.InstallationTaken t -> {
				count("installation_taken");
				throw notAllowed();
			}
		};
	}

	private int perConnectionLimit() {
		GuestTrialLimits port = limits.getIfAvailable();
		return port == null ? GuestTrialLimits.DEFAULT_BASIC_GUESTS_PER_CONNECTION
				: Math.max(1, port.basicGuestsPerConnectionPerDay());
	}

	private void countTier(GuestSession guest, String reason) {
		if (meters != null) {
			meters.counter("qal.identity.guest.tier", "tier", guest.tier().name(), "reason", reason,
					"connection_limited", String.valueOf(guest.connectionLimited())).increment();
		}
	}

	static ApiException notAllowed() {
		return new ApiException(ApiErrorCode.GUEST_NOT_ALLOWED, HttpStatus.FORBIDDEN, DETAIL);
	}

	private void count(String outcome) {
		if (meters != null) {
			meters.counter("qal.identity.guest", "outcome", outcome).increment();
		}
	}
}
