package com.qalsmartkeyboard.aigateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.Character.UnicodeScript;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.qalsmartkeyboard.aigateway.AiRouterCostBookingTest.ScriptedProvider;
import com.qalsmartkeyboard.aigateway.ProviderRegistryTest.MutableClock;
import com.qalsmartkeyboard.aigateway.pipeline.AiRequestLog;
import com.qalsmartkeyboard.aigateway.pipeline.AiUserContext;
import com.qalsmartkeyboard.aigateway.pipeline.Guardrails;
import com.qalsmartkeyboard.aigateway.pipeline.LanguageCatalog;
import com.qalsmartkeyboard.aigateway.pipeline.PromptRenderer;
import com.qalsmartkeyboard.aigateway.pipeline.PromptTemplates;
import com.qalsmartkeyboard.aigateway.routing.CircuitBreaker;
import com.qalsmartkeyboard.aigateway.routing.CircuitBreakers;
import com.qalsmartkeyboard.aigateway.routing.CostControl;
import com.qalsmartkeyboard.aigateway.routing.CostStore;
import com.qalsmartkeyboard.aigateway.routing.KillSwitch;
import com.qalsmartkeyboard.aigateway.routing.RoutingMetrics;
import com.qalsmartkeyboard.aigateway.routing.RoutingPolicies;
import com.qalsmartkeyboard.aigateway.routing.RoutingPolicy;
import com.qalsmartkeyboard.aigateway.spi.ProviderCallMetadata;
import com.qalsmartkeyboard.aigateway.spi.ProviderDescriptor;
import com.qalsmartkeyboard.aigateway.spi.ProviderStatus;
import com.qalsmartkeyboard.aigateway.spi.TranslateResult;
import com.qalsmartkeyboard.aigateway.spi.UserText;
import com.qalsmartkeyboard.entitlements.AccessState;
import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.entitlements.FeatureEntitlement;
import com.qalsmartkeyboard.entitlements.MeteringUnit;
import com.qalsmartkeyboard.entitlements.ResolvedEntitlements;
import com.qalsmartkeyboard.privacy.ConsentGate;
import com.qalsmartkeyboard.usage.Metering;
import com.qalsmartkeyboard.usage.Release;
import com.qalsmartkeyboard.usage.ReleaseReason;
import com.qalsmartkeyboard.usage.Reservation;
import com.qalsmartkeyboard.usage.ReservationClosedException;
import com.qalsmartkeyboard.usage.ReservationStatus;
import com.qalsmartkeyboard.usage.UsageWindow;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * AI-01 cancellation (ADR 0017 decision 5) with the real router and a mocked {@link Metering}: a cancel interrupts the
 * worker only inside a provider call, never in the template, routing-policy or cost-store work around it (JDBC fails on
 * an interrupted thread, and the request would end as a 500 instead of cancelled). The cancel answer follows the
 * reservation's actual state: a reservation the expiry sweep released first is COMPLETED unless the worker was stopped.
 */
class AiPipelineCancelTest {

	static final String KEY = "6f1c2d3e-0000-4000-8000-000000000002";

	MutableClock clock;
	ScriptedProvider alpha;
	ScriptedProvider beta;
	AiRouterTest.MemoryCostStore costStore;
	Metering metering;
	AiRequestLog requests;
	AiIdempotency idempotency;
	UUID user;
	Reservation reservation;
	/** The template source the pipeline reads before routing (stands for the JDBC read). */
	volatile Supplier<PromptTemplates.Snapshot> templateSource = () -> new PromptTemplates.Snapshot(List.of(), Map.of());
	AiPipeline pipeline;

	@BeforeEach
	void setUp() {
		clock = new MutableClock();
		alpha = new ScriptedProvider("alpha", 8192);
		beta = new ScriptedProvider("beta", null);
		List<ProviderDescriptor> descriptors = List.of(
				AiRouterTest.descriptor("alpha", ProviderStatus.ACTIVE, AiRouterTest.CLEAN),
				AiRouterTest.descriptor("beta", ProviderStatus.ACTIVE, AiRouterTest.ZDR));
		costStore = new AiRouterTest.MemoryCostStore();
		costStore.prices.put("alpha", List.of(new CostStore.Price(null, CostStore.PriceUnit.REQUEST, new BigDecimal("1000")),
				new CostStore.Price(null, CostStore.PriceUnit.INPUT_TOKEN, BigDecimal.TEN),
				new CostStore.Price(null, CostStore.PriceUnit.OUTPUT_TOKEN, BigDecimal.ONE)));

		RoutingMetrics metrics = new RoutingMetrics(new SimpleMeterRegistry());
		ProviderRegistry registry = new ProviderRegistry(() -> descriptors, List.of(alpha, beta), Duration.ZERO, clock);
		CircuitBreakers breakers = new CircuitBreakers(new CircuitBreaker.Config(4, 2, 50, Duration.ofSeconds(3), 80,
				Duration.ofSeconds(30), 2), clock, metrics::circuitTransition);
		List<RoutingPolicy> noPolicies = List.of();
		AiRouter router = new AiRouter(registry, new RoutingPolicies(() -> noPolicies, Duration.ZERO, clock, () -> 0.5),
				new KillSwitch(() -> KillSwitch.Switches.NONE, Set.of(), Set.of(), Duration.ZERO, clock), breakers,
				new CostControl(costStore, Duration.ZERO, clock, null),
				new AiRouter.Settings(3, Duration.ofSeconds(1), Duration.ofSeconds(3)), metrics);

		user = UUID.randomUUID();
		EntitlementResolver entitlements = mock(EntitlementResolver.class);
		when(entitlements.resolve(any())).thenReturn(new ResolvedEntitlements(user, Instant.now(), AccessState.GRANTED,
				Optional.empty(), "v", Map.of("TRANSLATE", new FeatureEntitlement("TRANSLATE", true, true,
						MeteringUnit.REQUEST, 10L, null, BigDecimal.ONE, false, FeatureEntitlement.Origin.PLAN))));
		AiUserContext users = mock(AiUserContext.class);
		when(users.defaults(any())).thenReturn(AiUserContext.Defaults.NONE);

		reservation = new Reservation(UUID.randomUUID(), user, "TRANSLATE", MeteringUnit.REQUEST, 1, 1, 0,
				BigDecimal.ZERO, BigDecimal.ZERO, Instant.now().plusSeconds(60),
				new UsageWindow(UsageWindow.LIFETIME_START, UsageWindow.LIFETIME_END), ReservationStatus.RESERVED,
				false);
		metering = mock(Metering.class);
		when(metering.reserve(any(), anyString(), anyLong(), anyString(), any())).thenReturn(reservation);
		when(metering.findByKey(user, KEY)).thenReturn(Optional.of(reservation));
		when(metering.release(any(), any())).thenAnswer(i -> new Release(i.getArgument(0), ReservationStatus.RELEASED,
				i.getArgument(1), 1, false));
		requests = mock(AiRequestLog.class);
		idempotency = mock(AiIdempotency.class);

		LanguageCatalog languages = new LanguageCatalog(() -> Map.of(
				"en", new LanguageCatalog.Language("en", "English", UnicodeScript.LATIN, true),
				"am", new LanguageCatalog.Language("am", "Amharic", UnicodeScript.ETHIOPIC, true)), Duration.ZERO, clock);
		PromptRenderer renderer = new PromptRenderer();
		PromptTemplates templates = new PromptTemplates(() -> templateSource.get(), renderer, Duration.ZERO, clock);
		pipeline = new AiPipeline(entitlements, mock(ConsentGate.class), metering, router, registry, templates,
				renderer, languages, users, new Guardrails(new Guardrails.Config(0.9)), requests,
				idempotency, clock, new SimpleMeterRegistry(),
				new AiPipeline.Settings(Duration.ofSeconds(3), false, 5000, 1000));
	}

	AiCommand.Translate command() {
		return AiCommand.Translate.of(AiCommand.Caller.of(user, KEY), AiRouterCostBookingTest.TEXT, "en", "am");
	}

	/** Runs the request on a worker thread; what it answered or threw, and whether its interrupt flag was left set. */
	record Outcome(AiResult result, Throwable thrown, boolean interruptedAfter) {
	}

	Thread start(AtomicReference<Outcome> outcome) {
		return Thread.ofVirtual().start(() -> {
			AiResult result = null;
			Throwable thrown = null;
			try {
				result = pipeline.execute(command());
			} catch (Throwable t) {
				thrown = t;
			}
			outcome.set(new Outcome(result, thrown, Thread.currentThread().isInterrupted()));
		});
	}

	/** Every release answers with this state, as when the reservation was already closed so. */
	void releasesAnswer(ReservationStatus status, ReleaseReason reason) {
		when(metering.release(any(), any())).thenReturn(new Release(reservation.id(), status, reason, 0, true));
	}

	@Test
	void aCancelDuringTheTemplateLookupIsACancellationNotAnInternalError() throws Exception {
		CountDownLatch inLookup = new CountDownLatch(1);
		CountDownLatch cancelled = new CountDownLatch(1);
		AtomicBoolean first = new AtomicBoolean(true);
		templateSource = () -> {
			if (first.compareAndSet(true, false)) {
				inLookup.countDown();
				try {
					cancelled.await(3, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				if (Thread.currentThread().isInterrupted()) {
					// what JDBC does on an interrupted thread (Hikari waiting for a pooled connection, the driver)
					throw new IllegalStateException("interrupted while waiting for a connection");
				}
			}
			return new PromptTemplates.Snapshot(List.of(), Map.of());
		};
		AtomicReference<Outcome> outcome = new AtomicReference<>();
		Thread worker = start(outcome);
		assertThat(inLookup.await(3, TimeUnit.SECONDS)).isTrue();

		assertThat(pipeline.cancel(user, KEY)).isEqualTo(AiPipeline.CancelOutcome.CANCELLED);
		cancelled.countDown();
		worker.join(3000);

		assertThat(outcome.get().thrown()).isInstanceOf(AiRequestCancelledException.class);
		assertThat(outcome.get().interruptedAfter()).isFalse();
		// the provider was never called (the cancel came before it), so nothing is booked and nothing charged
		assertThat(alpha.calls.get() + beta.calls.get()).isZero();
		assertThat(costStore.spend).isEmpty();
		verify(metering, never()).settle(any(), anyLong());
		verify(metering, never()).release(reservation.id(), ReleaseReason.FAILED);
		verify(requests).write(argThat(e -> e.status() == AiRequestLog.Status.CANCELLED));
	}

	@Test
	void aCancelInsideTheProviderCallStillInterruptsItAndTheCostIsBooked() throws Exception {
		CountDownLatch entered = new CountDownLatch(1);
		alpha.script = AiRouterCostBookingTest.inFlightUntilInterrupted("alpha", entered);
		AtomicReference<Outcome> outcome = new AtomicReference<>();
		Thread worker = start(outcome);
		assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();

		assertThat(pipeline.cancel(user, KEY)).isEqualTo(AiPipeline.CancelOutcome.CANCELLED);
		worker.join(3000);

		assertThat(outcome.get().thrown()).isInstanceOf(AiRequestCancelledException.class);
		assertThat(outcome.get().interruptedAfter()).isFalse();
		assertThat(beta.calls.get()).isZero(); // no fallback after a cancel
		// the cost booking after the call ran on a thread whose cancel interrupt was cleared
		assertThat(costStore.spend.get("alpha")).isEqualByComparingTo(AiRouterCostBookingTest.ESTIMATE);
		verify(metering, never()).settle(any(), anyLong());
		verify(metering, atLeastOnce()).release(eq(reservation.id()), eq(ReleaseReason.CANCELLED));
	}

	// ------------------------------------------------------------------ the answer follows the release (ADR 0017 5.)

	@ParameterizedTest
	@CsvSource({ "CANCELLED, CANCELLED", "FAILED, CANCELLED", "EXPIRED, COMPLETED", "NOTHING_USED, COMPLETED" })
	void theCancelAnswerFollowsTheReleaseReason(ReleaseReason reason, AiPipeline.CancelOutcome expected) {
		releasesAnswer(ReservationStatus.RELEASED, reason);
		assertThat(pipeline.cancel(user, KEY)).isEqualTo(expected);
		verify(metering).release(reservation.id(), ReleaseReason.CANCELLED);
	}

	@Test
	void aSettledRequestIsCompletedAndAnUnknownKeyNotFound() {
		releasesAnswer(ReservationStatus.SETTLED, null);
		assertThat(pipeline.cancel(user, KEY)).isEqualTo(AiPipeline.CancelOutcome.COMPLETED);
		assertThat(pipeline.cancel(user, "6f1c2d3e-0000-4000-8000-0000000000ff"))
				.isEqualTo(AiPipeline.CancelOutcome.NOT_FOUND);
	}

	@Test
	void aCancelAfterTheSweepIsCompletedWhenTheWorkerIsPastItsProviderCallsAndDeliversUncharged() throws Exception {
		releasesAnswer(ReservationStatus.RELEASED, ReleaseReason.EXPIRED);
		CountDownLatch settling = new CountDownLatch(1);
		CountDownLatch cancelled = new CountDownLatch(1);
		when(metering.settle(any(), anyLong())).thenAnswer(i -> {
			settling.countDown();
			cancelled.await(3, TimeUnit.SECONDS);
			throw new ReservationClosedException(reservation.id(), ReservationStatus.RELEASED, "expired");
		});
		AtomicReference<Outcome> outcome = new AtomicReference<>();
		Thread worker = start(outcome);
		assertThat(settling.await(3, TimeUnit.SECONDS)).isTrue();

		assertThat(pipeline.cancel(user, KEY)).isEqualTo(AiPipeline.CancelOutcome.COMPLETED);
		cancelled.countDown();
		worker.join(3000);

		// the cancel could not stop it: answered uncharged and cached, as the COMPLETED answer says
		assertThat(outcome.get().thrown()).isNull();
		assertThat(outcome.get().result()).isInstanceOfSatisfying(AiResult.TranslateResponse.class,
				r -> assertThat(r.usage().usageSource()).isEqualTo("UNMETERED"));
		verify(idempotency).onCompleted(any(), eq(reservation.id()), any());
	}

	@Test
	void aCancelAfterTheSweepStopsAWorkerStillInItsProviderCallAndDropsTheResult() throws Exception {
		releasesAnswer(ReservationStatus.RELEASED, ReleaseReason.EXPIRED);
		CountDownLatch entered = new CountDownLatch(1);
		CountDownLatch cancelled = new CountDownLatch(1);
		alpha.script = () -> {
			entered.countDown();
			// the provider answers although the call was interrupted (the answer was already on its way)
			boolean interrupted = false;
			while (true) {
				try {
					cancelled.await(3, TimeUnit.SECONDS);
					break;
				} catch (InterruptedException e) {
					interrupted = true;
				}
			}
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
			return new TranslateResult(UserText.of("ሰላም ዓለም"), null, null, List.of(),
					new ProviderCallMetadata("alpha", "m", "alpha-1", Duration.ofMillis(5)),
					AiRouterCostBookingTest.SUCCESS_USAGE);
		};
		AtomicReference<Outcome> outcome = new AtomicReference<>();
		Thread worker = start(outcome);
		assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();

		assertThat(pipeline.cancel(user, KEY)).isEqualTo(AiPipeline.CancelOutcome.CANCELLED);
		cancelled.countDown();
		worker.join(3000);

		// as the CANCELLED answer says: nothing delivered, cached or charged, recorded CANCELLED
		assertThat(outcome.get().thrown()).isInstanceOf(AiRequestCancelledException.class);
		assertThat(outcome.get().interruptedAfter()).isFalse();
		verify(metering, never()).settle(any(), anyLong());
		verify(idempotency, never()).onCompleted(any(), any(), any());
		verify(requests).write(argThat(e -> e.status() == AiRequestLog.Status.CANCELLED));
	}
}
