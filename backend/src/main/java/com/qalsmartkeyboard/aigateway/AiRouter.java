package com.qalsmartkeyboard.aigateway;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.qalsmartkeyboard.aigateway.RouteResult.Attempt;
import com.qalsmartkeyboard.aigateway.RouteResult.Outcome;
import com.qalsmartkeyboard.aigateway.RouteResult.Skip;
import com.qalsmartkeyboard.aigateway.RouteResult.SkipReason;
import com.qalsmartkeyboard.aigateway.routing.CircuitBreaker;
import com.qalsmartkeyboard.aigateway.routing.CircuitBreakers;
import com.qalsmartkeyboard.aigateway.routing.CostControl;
import com.qalsmartkeyboard.aigateway.routing.KillSwitch;
import com.qalsmartkeyboard.aigateway.routing.RoutingMetrics;
import com.qalsmartkeyboard.aigateway.routing.RoutingPolicies;
import com.qalsmartkeyboard.aigateway.routing.RoutingPolicy;
import com.qalsmartkeyboard.aigateway.spi.AiProvider;
import com.qalsmartkeyboard.aigateway.spi.DataPolicyRequirement;
import com.qalsmartkeyboard.aigateway.spi.ProviderCapability;
import com.qalsmartkeyboard.aigateway.spi.ProviderException;
import com.qalsmartkeyboard.aigateway.spi.ProviderException.Kind;
import com.qalsmartkeyboard.aigateway.spi.ProviderUsage;
import com.qalsmartkeyboard.aigateway.spi.ResolvedProvider;
import com.qalsmartkeyboard.aigateway.spi.RouteQuery;

/**
 * Executes one AI call against an ordered list of providers (B5.2, ADR 0014 "Routing", SD 11 and 17/19).
 *
 * <ol>
 * <li><b>Candidates.</b> {@link ProviderRegistry} decides who may serve the query (ACTIVE, data policy, capability).
 * The enabled {@code ai_routing_policies} rows then order them: the most specific language scope that matches wins,
 * lowest priority first, equal priorities by weighted random draw; a matching policy is also an allow-list. With no
 * matching row the registry order (provider code) applies. DEGRADED providers that would otherwise qualify are
 * appended after every ACTIVE one (ADR 0007 D29: last resort only).</li>
 * <li><b>Gates per candidate</b> (a gated candidate is skipped, not an attempt): feature kill switch (whole route),
 * provider kill switch, hard cost cap, circuit breaker.</li>
 * <li><b>Attempt</b> with {@code min(attempt timeout, time left)}; at most {@code maxAttempts} calls and the overall
 * deadline. The provider is never retried within a request: the next attempt is the next provider.</li>
 * <li><b>Failure handling</b> by {@link Kind}: UNAVAILABLE, TIMEOUT, INVALID_RESPONSE, QUOTA_EXHAUSTED_AT_PROVIDER and
 * AUTHENTICATION_FAILED fall back (the last two also trip that provider's breaker at once); UNSUPPORTED_LANGUAGE_PAIR
 * falls back (every remaining candidate was matched to the pair by the registry) without touching health, and so does
 * OUTPUT_TRUNCATED (an answer cut at the output-token cap: the request was too big, the provider is fine; when nothing
 * else failed the route ends as OUTPUT_TRUNCATED, answered {@code OUTPUT_GUARDRAIL_FAILED});
 * CONTENT_REJECTED ends the route (a refusal is not a provider fault and is not shopped around); CANCELLED ends it as a
 * client abort.</li>
 * <li><b>Request filters</b> ({@link RouteRequest#onlyProviders()}, {@link RouteRequest#excludedProviders()}) narrow the
 * candidates further; B5.3 uses them for the guardrail retry on the same provider and the fallback to another one. A
 * request whose filters leave no candidate fails with PROVIDER_UNAVAILABLE.</li>
 * <li><b>Long-form features</b> (ADR 0027): a request whose attempt timeout is longer than the configured one (an e-mail
 * draft: 20 s instead of 4 s) reports its latency to the breaker scaled by {@code configured / requested}, so a 12 s
 * e-mail is as "slow" as a 2.4 s translation and long-form calls do not open the breaker for the provider's short
 * calls. Metrics get the real latency.</li>
 * <li><b>Provider cost</b> (ADR 0014 "Cost cap", amendment 2026-12) is booked with {@link CostControl} for every call
 * the vendor may bill: a success with its usage; a failure whose {@link Kind#billable()} is true and that was
 * {@link ProviderException#dispatched() sent} (cancelled, timed out, refused, unusable or truncated answer) with the
 * usage the vendor reported, else the conservative {@link #estimatedUsage estimate}. A call never sent (cancelled or
 * gated before the attempt, an interrupt before the send, a connect timeout) books nothing. This is the internal spend
 * cap only: the user is still charged for successes alone (the pipeline releases every other reservation).</li>
 * </ol>
 * Nothing here sees user text: it is inside the request closure and the result value, and the router logs only
 * provider codes, attempt numbers and error kinds. A request thread interrupt is the cancellation signal (SPI contract).
 */
public class AiRouter {

	private static final Logger log = LoggerFactory.getLogger(AiRouter.class);

	/** One token per four characters: the rough rule the code already uses where a vendor reports no tokens. */
	static final int CHARACTERS_PER_TOKEN = 4;

	/**
	 * Router limits; a request may override the first three per call.
	 *
	 * @param abortedCallOutputShare share (0 to 1) of the adapter's output-token cap for the feature that is booked as
	 *                               output of a call sent but ended without a usage report (cancelled, timed out)
	 */
	public record Settings(int maxAttempts, Duration attemptTimeout, Duration deadline, double abortedCallOutputShare) {

		public static final double DEFAULT_ABORTED_CALL_OUTPUT_SHARE = 0.5;

		public Settings {
			if (maxAttempts < 1 || !attemptTimeout.isPositive() || !deadline.isPositive()
					|| !(abortedCallOutputShare >= 0 && abortedCallOutputShare <= 1)) {
				throw new IllegalArgumentException("invalid router settings");
			}
		}

		public Settings(int maxAttempts, Duration attemptTimeout, Duration deadline) {
			this(maxAttempts, attemptTimeout, deadline, DEFAULT_ABORTED_CALL_OUTPUT_SHARE);
		}
	}

	private record Candidate(ResolvedProvider provider, boolean lastResort) {
	}

	private final ProviderRegistry registry;
	private final RoutingPolicies policies;
	private final KillSwitch killSwitch;
	private final CircuitBreakers breakers;
	private final CostControl cost;
	private final Settings settings;
	private final RoutingMetrics metrics;

	public AiRouter(ProviderRegistry registry, RoutingPolicies policies, KillSwitch killSwitch,
			CircuitBreakers breakers, CostControl cost, Settings settings, RoutingMetrics metrics) {
		this.registry = registry;
		this.policies = policies;
		this.killSwitch = killSwitch;
		this.breakers = breakers;
		this.cost = cost;
		this.settings = settings;
		this.metrics = metrics;
	}

	public <T> RouteResult<T> route(RouteRequest<T> request) {
		long start = System.nanoTime();
		RouteQuery query = request.query();
		String feature = query.feature().name();
		List<Attempt> attempts = new ArrayList<>();
		List<Skip> skipped = new ArrayList<>();

		if (killSwitch.featureKilled(query.feature())) {
			skipped.add(new Skip(null, SkipReason.KILL_SWITCH_FEATURE));
			metrics.skipped("*", SkipReason.KILL_SWITCH_FEATURE.name());
			log.warn("AI feature {} is switched off", feature);
			return finish(Outcome.PROVIDER_UNAVAILABLE, null, null, false, attempts, skipped, null, start, feature);
		}

		List<ResolvedProvider> active = registry.resolve(query);
		List<ResolvedProvider> lastResort = registry.resolveLastResort(query);
		Optional<RoutingPolicy.Plan> plan = plan(query);
		List<Candidate> candidates = new ArrayList<>();
		order(active, plan).stream().filter(p -> request.allows(p.code()))
				.forEach(p -> candidates.add(new Candidate(p, false)));
		order(lastResort, plan).stream().filter(p -> request.allows(p.code()))
				.forEach(p -> candidates.add(new Candidate(p, true)));
		if (candidates.isEmpty()) {
			return finish(noRoute(query, active, lastResort), null, null, false, attempts, skipped, null, start,
					feature);
		}

		int maxAttempts = request.maxAttempts() > 0 ? request.maxAttempts() : settings.maxAttempts();
		Duration attemptCap = request.attemptTimeout() != null ? request.attemptTimeout() : settings.attemptTimeout();
		long deadlineNanos = (request.deadline() != null ? request.deadline() : settings.deadline()).toNanos();
		Kind lastHealthKind = null;
		boolean truncated = false;
		boolean deadlineHit = false;

		for (Candidate c : candidates) {
			if (attempts.size() >= maxAttempts) {
				break;
			}
			if (Thread.currentThread().isInterrupted()) {
				return finish(Outcome.CANCELLED, null, null, false, attempts, skipped, Kind.CANCELLED, start, feature);
			}
			long remaining = deadlineNanos - (System.nanoTime() - start);
			if (remaining <= 0) {
				deadlineHit = true;
				break;
			}
			String code = c.provider().code();
			if (killSwitch.providerKilled(code)) {
				skip(skipped, code, SkipReason.KILL_SWITCH_PROVIDER);
				continue;
			}
			CircuitBreaker breaker = breakers.forProvider(code);
			metrics.watch(code, breaker, cost);
			if (cost.status(code) == CostControl.Status.HARD_EXCEEDED) {
				skip(skipped, code, SkipReason.COST_CAP);
				continue;
			}
			if (!breaker.tryAcquire()) {
				skip(skipped, code, SkipReason.CIRCUIT_OPEN);
				continue;
			}

			Duration timeout = Duration.ofNanos(Math.min(attemptCap.toNanos(), remaining));
			boolean shortened = timeout.compareTo(attemptCap) < 0;
			int number = attempts.size() + 1;
			long t0 = System.nanoTime();
			try {
				T value = request.call().execute(c.provider().adapter(), timeout);
				Duration latency = Duration.ofNanos(System.nanoTime() - t0);
				breaker.recordSuccess(healthLatency(latency, attemptCap));
				attempts.add(new Attempt(number, code, c.lastResort(), latency, null));
				metrics.attempt(code, feature, "SUCCEEDED", latency);
				book(code, query, request.usage().apply(value));
				if (number > 1) {
					metrics.failover(feature);
				}
				return finish(Outcome.SUCCEEDED, value, code, c.lastResort(), attempts, skipped, null, start, feature,
						c.provider().capability());
			} catch (ProviderException e) {
				Duration latency = Duration.ofNanos(System.nanoTime() - t0);
				Kind kind = e.kind();
				attempts.add(new Attempt(number, code, c.lastResort(), latency, kind));
				metrics.attempt(code, feature, kind.name(), latency);
				log.warn("AI provider {} attempt {} failed: {}", code, number, kind);
				if (kind.billable() && e.dispatched()) {
					// the vendor may bill it although it failed: the spend cap must see it (never the user's quota).
					// A cancelled call left the interrupt flag set, and JDBC refuses to work on an interrupted thread.
					boolean interrupted = Thread.interrupted();
					try {
						book(code, query, e.reportedUsage() != null ? e.reportedUsage()
								: estimatedUsage(c.provider().adapter(), query));
					} finally {
						if (interrupted) {
							Thread.currentThread().interrupt();
						}
					}
				}
				switch (kind) {
					case CANCELLED -> {
						breaker.release();
						return finish(Outcome.CANCELLED, null, null, false, attempts, skipped, kind, start, feature);
					}
					case CONTENT_REJECTED -> {
						breaker.release();
						return finish(Outcome.CONTENT_REJECTED, null, null, false, attempts, skipped, kind, start,
								feature);
					}
					case UNSUPPORTED_LANGUAGE_PAIR -> breaker.release();
					case OUTPUT_TRUNCATED -> {
						// the request did not fit the output cap: says nothing about the provider's health (AI-04); the
						// next provider may have more room
						breaker.release();
						truncated = true;
					}
					case QUOTA_EXHAUSTED_AT_PROVIDER -> {
						breaker.recordFailure();
						Duration wait = e instanceof ProviderException.QuotaExhaustedAtProvider q
								&& q.retryAfter() != null ? q.retryAfter() : breakers.openDuration();
						breaker.trip(wait);
						lastHealthKind = kind;
					}
					case AUTHENTICATION_FAILED -> {
						breaker.recordFailure();
						breaker.trip(breakers.openDuration());
						log.error("AI provider {} refused our credentials; breaker tripped", code);
						lastHealthKind = kind;
					}
					default -> {
						if (kind == Kind.TIMEOUT && shortened) {
							breaker.release(); // our deadline cut the call short, not the provider being slow
						} else {
							breaker.recordFailure();
						}
						lastHealthKind = kind;
					}
				}
			} catch (RuntimeException e) {
				// An adapter broke the SPI contract (only ProviderException may escape): treat it as the provider being
				// unavailable and log the class only, never the message, which could carry request data.
				Duration latency = Duration.ofNanos(System.nanoTime() - t0);
				breaker.recordFailure();
				attempts.add(new Attempt(number, code, c.lastResort(), latency, Kind.UNAVAILABLE));
				metrics.attempt(code, feature, Kind.UNAVAILABLE.name(), latency);
				log.error("AI provider {} attempt {} threw {}", code, number, e.getClass().getSimpleName());
				lastHealthKind = Kind.UNAVAILABLE;
			}
		}

		if (!deadlineHit && !attempts.isEmpty() && System.nanoTime() - start >= deadlineNanos) {
			deadlineHit = true;
		}
		Outcome outcome;
		Kind finalKind;
		if (deadlineHit) {
			outcome = Outcome.PROVIDER_TIMEOUT;
			finalKind = Kind.TIMEOUT;
		} else if (lastHealthKind != null) {
			outcome = lastHealthKind == Kind.TIMEOUT ? Outcome.PROVIDER_TIMEOUT : Outcome.PROVIDER_UNAVAILABLE;
			finalKind = lastHealthKind;
		} else if (truncated) {
			outcome = Outcome.OUTPUT_TRUNCATED;
			finalKind = Kind.OUTPUT_TRUNCATED;
		} else if (!attempts.isEmpty()) {
			outcome = Outcome.LANGUAGE_PAIR_UNAVAILABLE; // every call said it does not serve the pair
			finalKind = Kind.UNSUPPORTED_LANGUAGE_PAIR;
		} else {
			outcome = Outcome.PROVIDER_UNAVAILABLE; // every candidate was gated
			finalKind = null;
		}
		return finish(outcome, null, null, false, attempts, skipped, finalKind, start, feature);
	}

	/** The latency the breaker judges: scaled down for a request allowed a longer attempt than the configured one. */
	Duration healthLatency(Duration latency, Duration attemptCap) {
		if (attemptCap.compareTo(settings.attemptTimeout()) <= 0) {
			return latency;
		}
		double factor = (double) settings.attemptTimeout().toNanos() / attemptCap.toNanos();
		return Duration.ofNanos((long) (latency.toNanos() * factor));
	}

	private Optional<RoutingPolicy.Plan> plan(RouteQuery query) {
		try {
			return policies.planFor(query);
		} catch (RuntimeException e) {
			log.warn("Routing policies unreadable, using registry order: {}", e.getClass().getSimpleName());
			return Optional.empty();
		}
	}

	/** Applies the policy order and allow-list; registry (code) order when no policy row matches. */
	private static List<ResolvedProvider> order(List<ResolvedProvider> resolved, Optional<RoutingPolicy.Plan> plan) {
		if (plan.isEmpty()) {
			return resolved;
		}
		List<String> order = plan.get().providers();
		return resolved.stream().filter(p -> order.contains(p.code()))
				.filter(p -> !plan.get().zeroRetentionOnly().contains(p.code())
						|| p.descriptor().dataPolicy().zeroDataRetention())
				.sorted(Comparator.comparingInt(p -> order.indexOf(p.code()))).toList();
	}

	/** Why nothing can even be tried: ZDR gap, no capability for the pair, or a policy that names nobody usable. */
	private Outcome noRoute(RouteQuery query, List<ResolvedProvider> active, List<ResolvedProvider> lastResort) {
		if (active.isEmpty() && lastResort.isEmpty()) {
			if (query.dataPolicy().zeroRetentionRequired()) {
				RouteQuery relaxed = query.withDataPolicy(DataPolicyRequirement.STANDARD);
				if (!registry.resolve(relaxed).isEmpty() || !registry.resolveLastResort(relaxed).isEmpty()) {
					return Outcome.ZERO_RETENTION_UNAVAILABLE;
				}
			}
			return Outcome.LANGUAGE_PAIR_UNAVAILABLE;
		}
		return Outcome.PROVIDER_UNAVAILABLE;
	}

	/**
	 * Conservative usage of a call that was sent but ended without a usage report (cancelled, timed out, refused or
	 * cut without figures): the measured input characters, input tokens at {@link #CHARACTERS_PER_TOKEN}, and as output
	 * {@link Settings#abortedCallOutputShare()} of the adapter's output-token cap for the feature (characters at the
	 * same rate). An adapter without a cap is assumed to answer as long as the input. One request unit as always.
	 */
	ProviderUsage estimatedUsage(AiProvider adapter, RouteQuery query) {
		int in = Math.max(0, query.inputCharacters());
		long inTokens = Math.ceilDiv(in, CHARACTERS_PER_TOKEN);
		Integer cap = null;
		try {
			cap = adapter.maxOutputTokens(query.feature());
		} catch (RuntimeException e) {
			// no cap known: fall through to the input-sized estimate
		}
		if (cap == null || cap <= 0) {
			return new ProviderUsage(in, in, inTokens, inTokens, null);
		}
		long outTokens = (long) Math.ceil(cap * settings.abortedCallOutputShare());
		int outCharacters = (int) Math.min(Integer.MAX_VALUE, outTokens * CHARACTERS_PER_TOKEN);
		return new ProviderUsage(in, outCharacters, inTokens, outTokens, null);
	}

	private void book(String code, RouteQuery query, ProviderUsage usage) {
		try {
			double micros = cost.record(code, query.feature(), usage).doubleValue();
			if (micros > 0) {
				metrics.cost(code, micros);
			}
		} catch (RuntimeException e) {
			log.warn("Cost accounting failed for provider {}: {}", code, e.getClass().getSimpleName());
		}
	}

	private void skip(List<Skip> skipped, String code, SkipReason reason) {
		skipped.add(new Skip(code, reason));
		metrics.skipped(code, reason.name());
	}

	private <T> RouteResult<T> finish(Outcome outcome, T value, String code, boolean lastResort, List<Attempt> attempts,
			List<Skip> skipped, Kind kind, long start, String feature) {
		return finish(outcome, value, code, lastResort, attempts, skipped, kind, start, feature, null);
	}

	private <T> RouteResult<T> finish(Outcome outcome, T value, String code, boolean lastResort, List<Attempt> attempts,
			List<Skip> skipped, Kind kind, long start, String feature, ProviderCapability capability) {
		metrics.outcome(feature, outcome.name());
		return new RouteResult<>(outcome, value, code, lastResort, List.copyOf(attempts), List.copyOf(skipped), kind,
				Duration.ofNanos(System.nanoTime() - start), capability);
	}
}
