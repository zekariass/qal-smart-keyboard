package com.qalsmartkeyboard.aigateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import com.qalsmartkeyboard.aigateway.spi.ProviderDescriptor;
import com.qalsmartkeyboard.aigateway.spi.ProviderException;
import com.qalsmartkeyboard.aigateway.spi.ProviderStatus;
import com.qalsmartkeyboard.entitlements.AccessState;
import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.entitlements.FeatureEntitlement;
import com.qalsmartkeyboard.entitlements.MeteringUnit;
import com.qalsmartkeyboard.entitlements.ResolvedEntitlements;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.privacy.ConsentGate;
import com.qalsmartkeyboard.usage.Metering;
import com.qalsmartkeyboard.usage.Release;
import com.qalsmartkeyboard.usage.ReleaseReason;
import com.qalsmartkeyboard.usage.Reservation;
import com.qalsmartkeyboard.usage.ReservationStatus;
import com.qalsmartkeyboard.usage.Settlement;
import com.qalsmartkeyboard.usage.UsageWindow;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * The product rule beside ADR 0014's 2026-12 amendment: a cancelled or failed request still costs the user nothing.
 * The pipeline (real router and cost control, mocked {@link Metering}) books the provider cost of every billable
 * failure against the spend cap and never settles the user's reservation for it; a success settles as before.
 * Prices and the expected estimate are those of {@link AiRouterCostBookingTest}.
 */
class AiPipelineCostBookingTest {

	static final String KEY = "6f1c2d3e-0000-4000-8000-000000000001";

	MutableClock clock;
	ScriptedProvider alpha;
	ScriptedProvider beta;
	AiRouterTest.MemoryCostStore costStore;
	Metering metering;
	UUID user;
	Reservation reservation;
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

		LanguageCatalog languages = new LanguageCatalog(() -> Map.of(
				"en", new LanguageCatalog.Language("en", "English", UnicodeScript.LATIN, true),
				"am", new LanguageCatalog.Language("am", "Amharic", UnicodeScript.ETHIOPIC, true)), Duration.ZERO, clock);
		PromptRenderer renderer = new PromptRenderer();
		PromptTemplates templates = new PromptTemplates(() -> new PromptTemplates.Snapshot(List.of(), Map.of()),
				renderer, Duration.ZERO, clock);
		pipeline = new AiPipeline(entitlements, mock(ConsentGate.class), metering, router, registry, templates,
				renderer, languages, users, new Guardrails(new Guardrails.Config(0.9)), mock(AiRequestLog.class),
				mock(AiIdempotency.class), clock, new SimpleMeterRegistry(),
				new AiPipeline.Settings(Duration.ofSeconds(3), false, 5000, 1000));
	}

	AiCommand.Translate command() {
		return AiCommand.Translate.of(AiCommand.Caller.of(user, KEY), AiRouterCostBookingTest.TEXT, "en", "am");
	}

	BigDecimal alphaSpend() {
		return costStore.spend.getOrDefault("alpha", BigDecimal.ZERO);
	}

	void assertUserNotCharged(ReleaseReason reason) {
		verify(metering, never()).settle(any(), anyLong());
		verify(metering, atLeastOnce()).release(eq(reservation.id()), eq(reason));
	}

	@Test
	void aSuccessSettlesTheUserAndBooksTheProviderAsBefore() {
		when(metering.settle(reservation.id(), 1L)).thenReturn(new Settlement(reservation.id(), user, "TRANSLATE",
				MeteringUnit.REQUEST, 1, 1, 1, 0, BigDecimal.ZERO, 0, ReservationStatus.SETTLED, 9L,
				UsageWindow.LIFETIME_END, BigDecimal.ZERO, false));
		AiResult result = pipeline.execute(command());
		assertThat(result).isInstanceOf(AiResult.TranslateResponse.class);
		verify(metering).settle(reservation.id(), 1L);
		assertThat(alphaSpend()).isEqualByComparingTo("1032");
	}

	@Test
	void aRequestCancelledInFlightBooksTheProviderEstimateAndChargesTheUserNothing() throws Exception {
		CountDownLatch entered = new CountDownLatch(1);
		alpha.script = AiRouterCostBookingTest.inFlightUntilInterrupted("alpha", entered);
		AtomicReference<Throwable> thrown = new AtomicReference<>();
		Thread worker = Thread.ofVirtual().start(() -> {
			try {
				pipeline.execute(command());
			} catch (Throwable t) {
				thrown.set(t);
			}
		});
		assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
		assertThat(pipeline.cancel(user, KEY)).isEqualTo(AiPipeline.CancelOutcome.CANCELLED); // cancelAiRequest
		worker.join(3000);

		assertThat(thrown.get()).isInstanceOf(AiRequestCancelledException.class);
		assertThat(alphaSpend()).isEqualByComparingTo(AiRouterCostBookingTest.ESTIMATE);
		assertUserNotCharged(ReleaseReason.CANCELLED);
	}

	@Test
	void aTimedOutRequestBooksTheProviderEstimateAndChargesTheUserNothing() {
		alpha.script = () -> {
			throw new ProviderException.Timeout("alpha", null);
		};
		beta.script = () -> {
			throw new ProviderException.Timeout("beta", null);
		};
		assertThatThrownBy(() -> pipeline.execute(command())).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.code().name()).isEqualTo("PROVIDER_TIMEOUT"));
		assertThat(alphaSpend()).isEqualByComparingTo(AiRouterCostBookingTest.ESTIMATE);
		assertUserNotCharged(ReleaseReason.FAILED);
	}

	@Test
	void aTruncatedAnswerBooksTheReportedUsageAndChargesTheUserNothing() {
		alpha.script = () -> {
			throw new ProviderException.OutputTruncated("alpha", AiRouterCostBookingTest.TRUNCATED_USAGE);
		};
		beta.script = () -> {
			throw new ProviderException.OutputTruncated("beta");
		};
		assertThatThrownBy(() -> pipeline.execute(command())).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.code().name()).isEqualTo("OUTPUT_GUARDRAIL_FAILED"));
		assertThat(alphaSpend()).isEqualByComparingTo("10392");
		assertUserNotCharged(ReleaseReason.FAILED);
	}

	@Test
	void aRefusalBooksTheProviderAndChargesTheUserNothing() {
		alpha.script = () -> {
			throw new ProviderException.ContentRejected("alpha");
		};
		assertThatThrownBy(() -> pipeline.execute(command())).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.code().name()).isEqualTo("CONTENT_REJECTED"));
		assertThat(alphaSpend()).isEqualByComparingTo(AiRouterCostBookingTest.ESTIMATE);
		assertUserNotCharged(ReleaseReason.FAILED);
	}
}
