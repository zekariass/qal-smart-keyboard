package com.qalsmartkeyboard.aigateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
import java.util.function.Supplier;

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
import com.qalsmartkeyboard.aigateway.routing.KillSwitch;
import com.qalsmartkeyboard.aigateway.routing.RoutingMetrics;
import com.qalsmartkeyboard.aigateway.routing.RoutingPolicies;
import com.qalsmartkeyboard.aigateway.routing.RoutingPolicy;
import com.qalsmartkeyboard.aigateway.spi.ProviderCallMetadata;
import com.qalsmartkeyboard.aigateway.spi.ProviderDescriptor;
import com.qalsmartkeyboard.aigateway.spi.ProviderException;
import com.qalsmartkeyboard.aigateway.spi.ProviderStatus;
import com.qalsmartkeyboard.aigateway.spi.TranslateResult;
import com.qalsmartkeyboard.aigateway.spi.UserText;
import com.qalsmartkeyboard.entitlements.AccessState;
import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.entitlements.FeatureEntitlement;
import com.qalsmartkeyboard.entitlements.MeteringUnit;
import com.qalsmartkeyboard.entitlements.ResolvedEntitlements;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.privacy.ConsentGate;
import com.qalsmartkeyboard.usage.Metering;
import com.qalsmartkeyboard.usage.Release;
import com.qalsmartkeyboard.usage.ReleaseReason;
import com.qalsmartkeyboard.usage.Reservation;
import com.qalsmartkeyboard.usage.ReservationStatus;
import com.qalsmartkeyboard.usage.UsageWindow;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * AI-08 (ADR 0017 "Text already in the destination language"): an undetected echo is "already in this language" only
 * when the other provider agrees, or when there is no other provider at all. A fallback that could not answer (it
 * failed, or was switched off) must not turn one provider's echo into a {@code SAME_LANGUAGE} answer during an outage.
 */
class AiPipelineSameLanguageTest {

	static final String KEY = "6f1c2d3e-0000-4000-8000-000000000003";
	/** Three words or more, so an unchanged answer is NO_OP. */
	static final String AMHARIC = "ሰላም ዓለም እንዴት ነህ";

	MutableClock clock;
	ScriptedProvider alpha;
	ScriptedProvider beta;
	Metering metering;
	UUID user;
	Reservation reservation;

	@BeforeEach
	void setUp() {
		clock = new MutableClock();
		alpha = new ScriptedProvider("alpha", null);
		beta = new ScriptedProvider("beta", null);
		alpha.script = echo("alpha");
		beta.script = echo("beta");
		user = UUID.randomUUID();
		reservation = new Reservation(UUID.randomUUID(), user, "TRANSLATE", MeteringUnit.REQUEST, 1, 1, 0,
				BigDecimal.ZERO, BigDecimal.ZERO, Instant.now().plusSeconds(60),
				new UsageWindow(UsageWindow.LIFETIME_START, UsageWindow.LIFETIME_END), ReservationStatus.RESERVED,
				false);
		metering = mock(Metering.class);
		when(metering.reserve(any(), anyString(), anyLong(), anyString(), any())).thenReturn(reservation);
		when(metering.release(any(), any())).thenAnswer(i -> new Release(i.getArgument(0), ReservationStatus.RELEASED,
				i.getArgument(1), 1, false));
	}

	/** The input back unchanged, with no detected source (the provider does not say it is Amharic already). */
	static Supplier<TranslateResult> echo(String code) {
		return () -> new TranslateResult(UserText.of(AMHARIC), null, null, List.of(),
				new ProviderCallMetadata(code, "m", code + "-1", Duration.ofMillis(5)), AiRouterCostBookingTest.SUCCESS_USAGE);
	}

	/** A pipeline over the given providers (registry order: alpha first), with the given providers switched off. */
	AiPipeline pipeline(List<ScriptedProvider> providers, Set<String> switchedOff) {
		List<ProviderDescriptor> descriptors = providers.stream()
				.map(p -> AiRouterTest.descriptor(p.code(), ProviderStatus.ACTIVE, AiRouterTest.CLEAN)).toList();
		RoutingMetrics metrics = new RoutingMetrics(new SimpleMeterRegistry());
		ProviderRegistry registry = new ProviderRegistry(() -> descriptors, List.copyOf(providers), Duration.ZERO,
				clock);
		CircuitBreakers breakers = new CircuitBreakers(new CircuitBreaker.Config(4, 2, 50, Duration.ofSeconds(3), 80,
				Duration.ofSeconds(30), 2), clock, metrics::circuitTransition);
		List<RoutingPolicy> noPolicies = List.of();
		AiRouter router = new AiRouter(registry, new RoutingPolicies(() -> noPolicies, Duration.ZERO, clock, () -> 0.5),
				new KillSwitch(() -> KillSwitch.Switches.NONE, switchedOff, Set.of(), Duration.ZERO, clock), breakers,
				new CostControl(new AiRouterTest.MemoryCostStore(), Duration.ZERO, clock, null),
				new AiRouter.Settings(3, Duration.ofSeconds(1), Duration.ofSeconds(3)), metrics);

		EntitlementResolver entitlements = mock(EntitlementResolver.class);
		when(entitlements.resolve(any())).thenReturn(new ResolvedEntitlements(user, Instant.now(), AccessState.GRANTED,
				Optional.empty(), "v", Map.of("TRANSLATE", new FeatureEntitlement("TRANSLATE", true, true,
						MeteringUnit.REQUEST, 10L, null, BigDecimal.ONE, false, FeatureEntitlement.Origin.PLAN))));
		AiUserContext users = mock(AiUserContext.class);
		when(users.defaults(any())).thenReturn(AiUserContext.Defaults.NONE);
		LanguageCatalog languages = new LanguageCatalog(() -> Map.of(
				"en", new LanguageCatalog.Language("en", "English", UnicodeScript.LATIN, true),
				"am", new LanguageCatalog.Language("am", "Amharic", UnicodeScript.ETHIOPIC, true)), Duration.ZERO, clock);
		PromptRenderer renderer = new PromptRenderer();
		PromptTemplates templates = new PromptTemplates(() -> new PromptTemplates.Snapshot(List.of(), Map.of()),
				renderer, Duration.ZERO, clock);
		return new AiPipeline(entitlements, mock(ConsentGate.class), metering, router, registry, templates, renderer,
				languages, users, new Guardrails(new Guardrails.Config(0.9)), mock(AiRequestLog.class),
				mock(AiIdempotency.class), clock, new SimpleMeterRegistry(),
				new AiPipeline.Settings(Duration.ofSeconds(3), false, 5000, 1000));
	}

	/** Amharic text into Amharic with the source left to detection. */
	Throwable translate(AiPipeline pipeline) {
		return catchThrowable(() -> pipeline
				.execute(AiCommand.Translate.of(AiCommand.Caller.of(user, KEY), AMHARIC, null, "am")));
	}

	static void assertSameLanguage(Throwable thrown) {
		assertThat(thrown).isInstanceOfSatisfying(ApiException.class, e -> {
			assertThat(e.code()).isEqualTo(ApiErrorCode.VALIDATION_FAILED);
			assertThat(e.errors()).singleElement().satisfies(f -> {
				assertThat(f.field()).isEqualTo("destinationLanguage");
				assertThat(f.code()).isEqualTo("SAME_LANGUAGE");
			});
		});
	}

	static void assertGuardrailFailure(Throwable thrown) {
		assertThat(thrown).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.code()).isEqualTo(ApiErrorCode.OUTPUT_GUARDRAIL_FAILED));
	}

	void assertNotCharged() {
		verify(metering, never()).settle(any(), anyLong());
		verify(metering).release(reservation.id(), ReleaseReason.FAILED);
	}

	@Test
	void twoProvidersThatBothEchoAnswerSameLanguage() {
		assertSameLanguage(translate(pipeline(List.of(alpha, beta), Set.of())));
		assertThat(alpha.calls.get()).isEqualTo(1); // no same-provider retry for an echo
		assertThat(beta.calls.get()).isEqualTo(1);
		assertNotCharged();
	}

	@Test
	void anEchoWithNoOtherProviderAnswersSameLanguage() {
		assertSameLanguage(translate(pipeline(List.of(alpha), Set.of())));
		assertThat(alpha.calls.get()).isEqualTo(1);
		assertNotCharged();
	}

	@Test
	void anEchoWhoseFallbackIsUnavailableIsAGuardrailFailureNotSameLanguage() {
		beta.script = () -> {
			throw new ProviderException.Unavailable("beta", null);
		};
		assertGuardrailFailure(translate(pipeline(List.of(alpha, beta), Set.of())));
		assertThat(beta.calls.get()).isEqualTo(1);
		assertNotCharged();
	}

	@Test
	void anEchoWhoseFallbackTimesOutIsAGuardrailFailureNotSameLanguage() {
		beta.script = () -> {
			throw new ProviderException.Timeout("beta", null);
		};
		assertGuardrailFailure(translate(pipeline(List.of(alpha, beta), Set.of())));
		assertNotCharged();
	}

	@Test
	void anEchoWhoseFallbackIsSwitchedOffIsAGuardrailFailureNotSameLanguage() {
		assertGuardrailFailure(translate(pipeline(List.of(alpha, beta), Set.of("beta"))));
		assertThat(beta.calls.get()).isZero();
		assertNotCharged();
	}
}
