package com.qalsmartkeyboard.aigateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.qalsmartkeyboard.aigateway.ProviderRegistryTest.MutableClock;
import com.qalsmartkeyboard.aigateway.RouteResult.Outcome;
import com.qalsmartkeyboard.aigateway.RouteResult.SkipReason;
import com.qalsmartkeyboard.aigateway.routing.CircuitBreaker;
import com.qalsmartkeyboard.aigateway.routing.CircuitBreakers;
import com.qalsmartkeyboard.aigateway.routing.CostControl;
import com.qalsmartkeyboard.aigateway.routing.CostStore;
import com.qalsmartkeyboard.aigateway.routing.KillSwitch;
import com.qalsmartkeyboard.aigateway.routing.RoutingMetrics;
import com.qalsmartkeyboard.aigateway.routing.RoutingPolicies;
import com.qalsmartkeyboard.aigateway.routing.RoutingPolicy;
import com.qalsmartkeyboard.aigateway.spi.AiFeature;
import com.qalsmartkeyboard.aigateway.spi.AiProvider;
import com.qalsmartkeyboard.aigateway.spi.ProviderCallMetadata;
import com.qalsmartkeyboard.aigateway.spi.ProviderDescriptor;
import com.qalsmartkeyboard.aigateway.spi.ProviderException;
import com.qalsmartkeyboard.aigateway.spi.ProviderStatus;
import com.qalsmartkeyboard.aigateway.spi.ProviderUsage;
import com.qalsmartkeyboard.aigateway.spi.TranslateRequest;
import com.qalsmartkeyboard.aigateway.spi.TranslateResult;
import com.qalsmartkeyboard.aigateway.spi.UserText;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * ADR 0014 "Cost cap", amendment 2026-12: a call the vendor may bill is booked against the provider's daily spend cap
 * even when it failed (cancelled or timed out after it was sent: an estimate; truncated or refused: the reported
 * usage), and a call never sent books nothing. Real registry, router, breakers and cost control, in-memory stores.
 *
 * <p>Prices for {@code alpha} (micro-USD): 1000 per request, 10 per input token, 1 per output token. The text is 12
 * characters (3 tokens at four characters per token) and alpha's output cap is 8192 tokens, so the estimate of an
 * aborted call is 1000 + 3 x 10 + (8192 x 0.5) x 1 = 5126.
 */
class AiRouterCostBookingTest {

	static final String TEXT = "hello world!";
	static final BigDecimal ESTIMATE = new BigDecimal("5126");
	static final ProviderUsage SUCCESS_USAGE = new ProviderUsage(12, 4, 3L, 2L, null); // 1000 + 30 + 2
	static final ProviderUsage TRUNCATED_USAGE = new ProviderUsage(12, 40, 120L, 8192L, null); // 1000 + 1200 + 8192

	MutableClock clock;
	ScriptedProvider alpha;
	ScriptedProvider beta;
	List<ProviderDescriptor> descriptors;
	AiRouterTest.MemoryCostStore costStore;
	CircuitBreakers breakers;
	AiRouter router;

	@BeforeEach
	void setUp() {
		clock = new MutableClock();
		alpha = new ScriptedProvider("alpha", 8192);
		beta = new ScriptedProvider("beta", null);
		descriptors = new ArrayList<>(List.of(AiRouterTest.descriptor("alpha", ProviderStatus.ACTIVE, AiRouterTest.CLEAN),
				AiRouterTest.descriptor("beta", ProviderStatus.ACTIVE, AiRouterTest.ZDR)));
		costStore = new AiRouterTest.MemoryCostStore();
		costStore.prices.put("alpha", List.of(new CostStore.Price(null, CostStore.PriceUnit.REQUEST, new BigDecimal("1000")),
				new CostStore.Price(null, CostStore.PriceUnit.INPUT_TOKEN, BigDecimal.TEN),
				new CostStore.Price(null, CostStore.PriceUnit.OUTPUT_TOKEN, BigDecimal.ONE)));
		router = router(AiRouter.Settings.DEFAULT_ABORTED_CALL_OUTPUT_SHARE);
	}

	AiRouter router(double share) {
		RoutingMetrics metrics = new RoutingMetrics(new SimpleMeterRegistry());
		ProviderRegistry registry = new ProviderRegistry(() -> descriptors, List.of(alpha, beta), Duration.ZERO, clock);
		breakers = new CircuitBreakers(new CircuitBreaker.Config(4, 2, 50, Duration.ofSeconds(3), 80,
				Duration.ofSeconds(30), 2), clock, metrics::circuitTransition);
		List<RoutingPolicy> noPolicies = List.of();
		return new AiRouter(registry, new RoutingPolicies(() -> noPolicies, Duration.ZERO, clock, () -> 0.5),
				new KillSwitch(() -> KillSwitch.Switches.NONE, Set.of(), Set.of(), Duration.ZERO, clock), breakers,
				new CostControl(costStore, Duration.ZERO, clock, null),
				new AiRouter.Settings(3, Duration.ofSeconds(1), Duration.ofSeconds(3), share), metrics);
	}

	RouteResult<TranslateResult> translate() {
		return router.route(RouteRequest.translate(TranslateRequest.of(TEXT, "en", "am"), null, null));
	}

	BigDecimal alphaSpend() {
		return costStore.spend.getOrDefault("alpha", BigDecimal.ZERO);
	}

	/** The scripted call sleeps until interrupted (a request in flight at the vendor) and reports the abort. */
	static Supplier<TranslateResult> inFlightUntilInterrupted(String code, CountDownLatch entered) {
		return () -> {
			entered.countDown();
			try {
				Thread.sleep(5000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new ProviderException.Cancelled(code);
			}
			throw new AssertionError("not interrupted");
		};
	}

	RouteResult<TranslateResult> cancelInFlight() throws Exception {
		CountDownLatch entered = new CountDownLatch(1);
		alpha.script = inFlightUntilInterrupted("alpha", entered);
		AtomicReference<RouteResult<TranslateResult>> out = new AtomicReference<>();
		Thread worker = Thread.ofVirtual().start(() -> out.set(translate()));
		assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
		worker.interrupt();
		worker.join(3000);
		return out.get();
	}

	// ------------------------------------------------------------------------------------------------ success

	@Test
	void aSuccessBooksItsReportedUsageAsBefore() {
		RouteResult<TranslateResult> r = translate();
		assertThat(r.outcome()).isEqualTo(Outcome.SUCCEEDED);
		assertThat(alphaSpend()).isEqualByComparingTo("1032");
	}

	// ------------------------------------------------------------------------------------------------ cancel

	@Test
	void aCallCancelledAfterItWasSentBooksTheEstimate() throws Exception {
		RouteResult<TranslateResult> r = cancelInFlight();
		assertThat(r.outcome()).isEqualTo(Outcome.CANCELLED);
		assertThat(r.attempts()).hasSize(1);
		assertThat(alphaSpend()).isEqualByComparingTo(ESTIMATE);
		assertThat(beta.calls.get()).isZero();
	}

	@Test
	void aCancelBeforeTheCallWasSentBooksNothing() {
		// interrupted before the router reached any provider: no attempt at all
		Thread.currentThread().interrupt();
		try {
			assertThat(translate().outcome()).isEqualTo(Outcome.CANCELLED);
		} finally {
			Thread.interrupted();
		}
		assertThat(alpha.calls.get()).isZero();
		// the adapter saw the interrupt before it sent the request (JsonHttpTransport's pre-send check)
		alpha.script = () -> {
			throw new ProviderException.Cancelled("alpha", false);
		};
		RouteResult<TranslateResult> r = translate();
		assertThat(r.outcome()).isEqualTo(Outcome.CANCELLED);
		assertThat(r.attempts()).hasSize(1);
		assertThat(costStore.spend).isEmpty();
	}

	/** The abuse case: starting and cancelling requests now drives the provider into its hard cap. */
	@Test
	void repeatedCancelsReachTheHardCapAndTheProviderIsSkipped() throws Exception {
		costStore.budgets.put("alpha", new CostStore.Budget(null, new BigDecimal("10000")));
		cancelInFlight();
		cancelInFlight(); // 2 x 5126 >= 10000
		alpha.script = null;
		RouteResult<TranslateResult> r = translate();
		assertThat(r.providerCode()).isEqualTo("beta");
		assertThat(r.skipped()).anySatisfy(s -> assertThat(s.reason()).isEqualTo(SkipReason.COST_CAP));
	}

	// ------------------------------------------------------------------------------------------------ timeout

	@Test
	void aTimeoutAfterTheCallWasSentBooksTheEstimateAndAConnectTimeoutBooksNothing() {
		alpha.script = () -> {
			throw new ProviderException.Timeout("alpha", null);
		};
		RouteResult<TranslateResult> r = translate();
		assertThat(r.providerCode()).isEqualTo("beta"); // the fallback still serves
		assertThat(alphaSpend()).isEqualByComparingTo(ESTIMATE);

		breakers.resetAll();
		alpha.script = () -> {
			throw new ProviderException.Timeout("alpha", null, false); // never connected
		};
		translate();
		assertThat(alphaSpend()).isEqualByComparingTo(ESTIMATE); // unchanged
	}

	@Test
	void aRealTimeoutOfTheAttemptBooksTheEstimate() {
		alpha.script = () -> {
			try {
				Thread.sleep(250); // longer than the 200 ms attempt
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			throw new ProviderException.Timeout("alpha", null);
		};
		RouteResult<TranslateResult> r = router.route(RouteRequest.translate(TranslateRequest.of(TEXT, "en", "am"),
				null, null).withLimits(Duration.ofMillis(400), Duration.ofMillis(200), 1).pinnedTo("alpha"));
		assertThat(r.outcome()).isEqualTo(Outcome.PROVIDER_TIMEOUT);
		assertThat(alphaSpend()).isEqualByComparingTo(ESTIMATE);
	}

	// ------------------------------------------------------------------------------------------------ truncation

	@Test
	void aTruncatedAnswerBooksTheUsageTheVendorReported() {
		alpha.script = () -> {
			throw new ProviderException.OutputTruncated("alpha", TRUNCATED_USAGE);
		};
		RouteResult<TranslateResult> r = translate();
		assertThat(r.providerCode()).isEqualTo("beta");
		assertThat(alphaSpend()).isEqualByComparingTo("10392");

		// cut without figures: the estimate
		costStore.spend.clear();
		alpha.script = () -> {
			throw new ProviderException.OutputTruncated("alpha");
		};
		translate();
		assertThat(alphaSpend()).isEqualByComparingTo(ESTIMATE);
	}

	// ------------------------------------------------------------------------------------- other failures

	@Test
	void aRefusalBooksItsReportedUsageOrTheEstimate() {
		alpha.script = () -> {
			throw new ProviderException.ContentRejected("alpha", SUCCESS_USAGE);
		};
		assertThat(translate().outcome()).isEqualTo(Outcome.CONTENT_REJECTED);
		assertThat(alphaSpend()).isEqualByComparingTo("1032");
		alpha.script = () -> {
			throw new ProviderException.ContentRejected("alpha");
		};
		translate();
		assertThat(alphaSpend()).isEqualByComparingTo(new BigDecimal("1032").add(ESTIMATE));
	}

	@Test
	void failuresTheVendorDoesNotBillBookNothing() {
		List<Supplier<ProviderException>> unbilled = List.of(() -> new ProviderException.Unavailable("alpha", null),
				() -> new ProviderException.AuthenticationFailed("alpha"),
				() -> new ProviderException.QuotaExhaustedAtProvider("alpha", null),
				() -> new ProviderException.UnsupportedLanguagePair("alpha"));
		for (Supplier<ProviderException> failure : unbilled) {
			breakers.resetAll();
			alpha.script = () -> {
				throw failure.get();
			};
			RouteResult<TranslateResult> r = translate();
			assertThat(r.attempts().get(0).errorKind()).isEqualTo(failure.get().kind());
			assertThat(r.providerCode()).isEqualTo("beta");
		}
		assertThat(costStore.spend).isEmpty();
	}

	// ------------------------------------------------------------------------------------- estimate and config

	@Test
	void theEstimateUsesTheConfiguredShareOfTheCapAndTheInputWhenThereIsNoCap() {
		router = router(0.25);
		alpha.script = () -> {
			throw new ProviderException.Timeout("alpha", null);
		};
		translate();
		assertThat(alphaSpend()).isEqualByComparingTo("3078"); // 1000 + 30 + 2048

		var query = RouteRequest.translate(TranslateRequest.of(TEXT, "en", "am"), null, null).query();
		assertThat(router.estimatedUsage(alpha, query)).isEqualTo(new ProviderUsage(12, 8192, 3L, 2048L, null));
		// no cap known (a translation API): the answer is assumed as long as the input
		assertThat(router.estimatedUsage(beta, query)).isEqualTo(new ProviderUsage(12, 12, 3L, 3L, null));
		assertThatThrownBy(() -> new AiRouter.Settings(3, Duration.ofSeconds(1), Duration.ofSeconds(3), 1.5))
				.isInstanceOf(IllegalArgumentException.class);
		assertThat(new AiRouter.Settings(3, Duration.ofSeconds(1), Duration.ofSeconds(3)).abortedCallOutputShare())
				.isEqualTo(0.5);
	}

	@Test
	void billabilityFollowsTheFailureKinds() {
		assertThat(List.of(ProviderException.Kind.values()).stream().filter(ProviderException.Kind::billable))
				.containsExactlyInAnyOrder(ProviderException.Kind.TIMEOUT, ProviderException.Kind.CONTENT_REJECTED,
						ProviderException.Kind.INVALID_RESPONSE, ProviderException.Kind.OUTPUT_TRUNCATED,
						ProviderException.Kind.CANCELLED);
		assertThat(new ProviderException.Cancelled("x").dispatched()).isTrue();
		assertThat(new ProviderException.Cancelled("x", false).dispatched()).isFalse();
		assertThat(new ProviderException.InvalidResponse("x", null).reportedUsage()).isNull();
	}

	/** A test adapter: a translate script (null = success) and an output-token cap. */
	static final class ScriptedProvider implements AiProvider {
		final String code;
		final Integer cap;
		final AtomicInteger calls = new AtomicInteger();
		volatile Supplier<TranslateResult> script;

		ScriptedProvider(String code, Integer cap) {
			this.code = code;
			this.cap = cap;
		}

		@Override
		public String code() {
			return code;
		}

		@Override
		public Integer maxOutputTokens(AiFeature feature) {
			return cap;
		}

		@Override
		public TranslateResult translate(TranslateRequest request, Duration timeout) {
			calls.incrementAndGet();
			Supplier<TranslateResult> s = script;
			if (s != null) {
				return s.get();
			}
			return new TranslateResult(UserText.of("ሰላም ዓለም"), null, null, List.of(),
					new ProviderCallMetadata(code, "m", code + "-1", Duration.ofMillis(5)), SUCCESS_USAGE);
		}
	}
}
