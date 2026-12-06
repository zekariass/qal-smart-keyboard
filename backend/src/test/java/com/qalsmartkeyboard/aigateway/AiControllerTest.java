package com.qalsmartkeyboard.aigateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.qalsmartkeyboard.aigateway.pipeline.AiUserContext;
import com.qalsmartkeyboard.aigateway.pipeline.LanguageCatalog;
import com.qalsmartkeyboard.aigateway.spi.Addressee;
import com.qalsmartkeyboard.aigateway.spi.AiFeature;
import com.qalsmartkeyboard.aigateway.spi.DataPolicy;
import com.qalsmartkeyboard.aigateway.spi.ProviderCapability;
import com.qalsmartkeyboard.aigateway.spi.ProviderDescriptor;
import com.qalsmartkeyboard.aigateway.spi.ProviderStatus;
import com.qalsmartkeyboard.aigateway.spi.ProviderType;
import com.qalsmartkeyboard.aigateway.spi.QualityTier;
import com.qalsmartkeyboard.entitlements.AccessState;
import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.entitlements.FeatureEntitlement;
import com.qalsmartkeyboard.entitlements.MeteringUnit;
import com.qalsmartkeyboard.entitlements.ResolvedEntitlements;
import com.qalsmartkeyboard.identity.security.ApiSecurityConfiguration;
import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitDecision;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitPolicy;
import com.qalsmartkeyboard.platform.ratelimit.RateLimiter;
import com.qalsmartkeyboard.platform.web.ServletProblemResponseWriter;
import com.qalsmartkeyboard.testsupport.contract.ContractValidated;
import com.qalsmartkeyboard.usage.QuotaExceededException;

/**
 * B5.5: every AI operation and every error mapping against {@code contracts/openapi.yaml} (pipeline mocked) behind the
 * real security chain. The pipeline's own behaviour is proven in {@link AiPipelineIT}, the full stack in
 * {@link AiEndpointsIT}.
 */
@WebMvcTest(AiController.class)
@ContractValidated
@Import({ ApiSecurityConfiguration.class, ServletProblemResponseWriter.class, AiControllerTest.Properties.class })
class AiControllerTest {

	@TestConfiguration(proxyBeanMethods = false)
	@EnableConfigurationProperties(AiGatewayProperties.class)
	static class Properties {
	}

	static final String SECRET = "Zebra lighthouse 7741 marmalade";
	static final UUID REQUEST_ID = UUID.fromString("0193a5c2-6f1e-7c3a-9b2d-4e5f6a7b8c9d");

	@Autowired
	MockMvc mvc;
	@Autowired
	AccessTokenService tokens;
	@MockitoBean
	AiPipeline pipeline;
	@MockitoBean
	RateLimiter limiter;
	@MockitoBean
	ProviderRegistry registry;
	@MockitoBean
	EntitlementResolver entitlements;
	@MockitoBean
	AiUserContext users;
	@MockitoBean
	AiFeedback feedback;
	@MockitoBean
	LanguageCatalog languages;

	final UUID userId = UUID.randomUUID();

	@BeforeEach
	void allowRequests() {
		when(limiter.tryConsume(any(), any())).thenAnswer(i -> new RateLimitDecision(i.getArgument(0), true, 29,
				Duration.ZERO, Duration.ofSeconds(60)));
		when(users.defaults(any())).thenReturn(AiUserContext.Defaults.NONE);
	}

	String bearer() {
		return "Bearer " + tokens.issue(userId, UUID.randomUUID(), null, "REGISTERED").value();
	}

	static String key() {
		return UUID.randomUUID().toString();
	}

	static AiResult.UsageSummary usage() {
		return new AiResult.UsageSummary("TRANSLATE", 1, "REQUEST", "PLAN_ALLOWANCE", 9L, null, null, null,
				Instant.parse("2026-11-19T21:00:00Z"));
	}

	static AiResult.TranslateResponse translated() {
		return new AiResult.TranslateResponse(REQUEST_ID, "en", null, null, "am", "ሰላም", List.of(),
				List.of(new AiResult.AiNote("QUALITY", "Beta quality: please review the result before sending.")),
				QualityTier.BETA, false, null, usage());
	}

	// ============================================================================================= translate

	@Test
	void translateMapsTheBodyToACommandAndReturnsTheContractResponse() throws Exception {
		when(pipeline.execute(any())).thenReturn(translated());
		UUID profile = UUID.randomUUID();
		String k = key();
		mvc.perform(post("/api/v1/ai/translate").header("Authorization", bearer()).header("Idempotency-Key", k)
				.header("X-Client-Surface", "COMPANION").contentType(MediaType.APPLICATION_JSON).content("""
						{"text":"%s","sourceLanguage":"en","destinationLanguage":"am","style":"POLITE",
						 "preserveNames":false,"addressee":{"formality":"HONORIFIC","gender":"FEMININE"},
						 "culturalOptions":{"calendar":"ETHIOPIAN","numerals":"ETHIOPIC","adaptIdioms":false},
						 "destinationProfileId":"%s","saveToHistory":true}
						""".formatted(SECRET, profile)))
				.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(header().string("RateLimit-Limit", "30")).andExpect(header().string("RateLimit-Remaining", "29"))
				.andExpect(header().exists("RateLimit-Reset")).andExpect(jsonPath("$.requestId").value(REQUEST_ID.toString()))
				.andExpect(jsonPath("$.translatedText").value("ሰላም")).andExpect(jsonPath("$.replayed").value(false))
				.andExpect(jsonPath("$.qualityTier").value("BETA")).andExpect(jsonPath("$.usage.remaining").value(9))
				.andExpect(jsonPath("$.usage.creditBalance").doesNotExist());

		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline).execute(captor.capture());
		AiCommand.Translate c = (AiCommand.Translate) captor.getValue();
		assertThat(c.text().value()).isEqualTo(SECRET);
		assertThat(c.sourceLanguage()).isEqualTo("en");
		assertThat(c.destinationLanguage()).isEqualTo("am");
		assertThat(c.style()).isEqualTo("POLITE");
		assertThat(c.preserveNames()).isFalse();
		assertThat(c.addressee()).isEqualTo(new Addressee(Addressee.Formality.HONORIFIC, Addressee.Gender.FEMININE));
		assertThat(c.culturalOptions()).isEqualTo(new AiCommand.CulturalOptions("ETHIOPIAN", null, "ETHIOPIC", false));
		assertThat(c.destinationProfileId()).isEqualTo(profile);
		assertThat(c.caller().userId()).isEqualTo(userId);
		assertThat(c.caller().idempotencyKey()).isEqualTo(k);
		assertThat(c.caller().surface()).isEqualTo(AiCommand.Surface.COMPANION);
		assertThat(c.toString()).doesNotContain(SECRET);
	}

	@Test
	void translateRequiresAnIdempotencyKeyThatIsAUuid() throws Exception {
		String body = "{\"text\":\"" + SECRET + "\",\"destinationLanguage\":\"am\"}";
		mvc.perform(post("/api/v1/ai/translate").header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content(body)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		mvc.perform(post("/api/v1/ai/translate").header("Authorization", bearer()).header("Idempotency-Key", "not-a-uuid")
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
		verifyNoInteractions(pipeline);
	}

	/** AI-01 {@code cancelAiRequest}: the caller's own key, the pipeline's outcome, contract-validated. */
	@Test
	void cancelHandsTheCallersKeyToThePipelineAndReturnsItsOutcome() throws Exception {
		String k = key();
		when(pipeline.cancel(userId, k)).thenReturn(AiPipeline.CancelOutcome.CANCELLED);
		mvc.perform(post("/api/v1/ai/requests/{key}/cancel", k.toUpperCase()).header("Authorization", bearer()))
				.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(jsonPath("$.outcome").value("CANCELLED"));
		when(pipeline.cancel(userId, k)).thenReturn(AiPipeline.CancelOutcome.COMPLETED);
		mvc.perform(post("/api/v1/ai/requests/{key}/cancel", k).header("Authorization", bearer()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"));

		mvc.perform(post("/api/v1/ai/requests/{key}/cancel", "not-a-uuid").header("Authorization", bearer()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("idempotencyKey"));
		mvc.perform(post("/api/v1/ai/requests/{key}/cancel", k)).andExpect(status().isUnauthorized());
		verify(pipeline, org.mockito.Mockito.times(2)).cancel(userId, k);
		verify(limiter, org.mockito.Mockito.times(3)).tryConsume(eq(AiController.CANCEL_PER_USER),
				eq(userId.toString()));
	}

	@Test
	void malformedBodiesAre400WithoutEchoingTheText() throws Exception {
		String t = "{\"text\":\"" + SECRET + "\"";
		for (String body : List.of(t, t + ",", "", "[]", "\"" + SECRET + "\"", "{\"destinationLanguage\":\"am\"}",
				"{\"text\":12345}", t + ",\"preserveNames\":\"" + SECRET + "\"}",
				t + ",\"glossaryId\":\"" + SECRET + "\"}", t + ",\"destinationProfileId\":[\"" + SECRET + "\"]}",
				t + ",\"style\":{\"" + SECRET + "\":1}}", t + ",\"addressee\":\"" + SECRET + "\"}",
				t + ",\"addressee\":{\"formality\":\"" + SECRET + "\"}}",
				t + ",\"addressee\":{\"gender\":\"" + SECRET + "\"}}",
				t + ",\"culturalOptions\":{\"adaptIdioms\":\"" + SECRET + "\"}}",
				t + ",\"culturalOptions\":{\"calendar\":7}}")) {
			String response = mvc.perform(post("/api/v1/ai/translate").header("Authorization", bearer())
					.header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
					.andReturn().getResponse().getContentAsString();
			assertThat(response).doesNotContain(SECRET);
		}
		verifyNoInteractions(pipeline);
	}

	@Test
	void anOversizedBodyIs400WithoutReachingTheParserOrThePipeline() throws Exception {
		// A4-14: the body is read with a bound, not buffered whole
		String text = "a".repeat(AiController.MAX_BODY_BYTES);
		String body = "{\"text\":\"" + text + "\",\"destinationLanguage\":\"am\"}";
		for (String path : List.of("/api/v1/ai/translate", "/api/v1/ai/chat", "/api/v1/ai/feedback")) {
			mvc.perform(post(path).header("Authorization", bearer()).header("Idempotency-Key", key())
					.contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
					.andExpect(jsonPath("$.errors[0].code").value("REQUEST_BODY_TOO_LARGE"));
		}
		verifyNoInteractions(pipeline);
	}

	@Test
	void withoutATokenEveryPostIs401() throws Exception {
		for (String path : List.of("/api/v1/ai/translate", "/api/v1/ai/transform", "/api/v1/ai/detect-language")) {
			mvc.perform(post(path).header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
					.content("{\"text\":\"x\"}")).andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		}
		verifyNoInteractions(pipeline);
	}

	@Test
	void anInvalidSurfaceIs400() throws Exception {
		mvc.perform(post("/api/v1/ai/translate").header("Authorization", bearer()).header("Idempotency-Key", key())
				.header("X-Client-Surface", "WATCH").contentType(MediaType.APPLICATION_JSON)
				.content("{\"text\":\"x\",\"destinationLanguage\":\"am\"}")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("X-Client-Surface"));
	}

	// ============================================================================================= transform

	@Test
	void transformMapsOptionsAndReturnsTheContractResponse() throws Exception {
		when(pipeline.execute(any())).thenReturn(new AiResult.TransformResponse(REQUEST_ID, "TONE_ADJUST", "am", "ሰላም",
				List.of(new AiResult.TextEdit(0, 3, null, "ሰላም", "STYLE")), List.of(), List.of(), QualityTier.BETA,
				false, null, new AiResult.UsageSummary("TONE_ADJUST", 1, "REQUEST", "AI_CREDITS", 0L,
						new BigDecimal("12"), new BigDecimal("0.500000"), null, null)));
		mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"task":"TONE_ADJUST","text":"%s","language":"am",
						 "options":{"tone":"HONORIFIC","targetLength":"SHORT"},
						 "addressee":{"formality":"HONORIFIC","gender":"UNKNOWN"},"applyStyleProfile":false}
						""".formatted(SECRET)))
				.andExpect(status().isOk()).andExpect(header().string("RateLimit-Limit", "30"))
				.andExpect(jsonPath("$.task").value("TONE_ADJUST")).andExpect(jsonPath("$.resultText").value("ሰላም"))
				.andExpect(jsonPath("$.edits[0].category").value("STYLE"))
				.andExpect(jsonPath("$.usage.creditsCharged").value(0.5));

		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline).execute(captor.capture());
		AiCommand.Transform c = (AiCommand.Transform) captor.getValue();
		assertThat(c.task()).isEqualTo(AiFeature.TONE_ADJUST);
		assertThat(c.language()).isEqualTo("am");
		assertThat(c.tone()).isEqualTo("HONORIFIC");
		assertThat(c.targetLength()).isEqualTo("SHORT");
		assertThat(c.mode()).isNull();
		assertThat(c.addressee().gender()).isEqualTo(Addressee.Gender.UNKNOWN);
	}

	@Test
	void grammarAndRewriteTasksReachThePipelineWithTheirMode() throws Exception {
		when(pipeline.execute(any())).thenReturn(new AiResult.TransformResponse(REQUEST_ID, "GRAMMAR_CORRECTION", null,
				"fixed", List.of(), List.of(), List.of(), QualityTier.PRODUCTION, false, null, usage()));
		for (String[] t : new String[][] { { "GRAMMAR_CORRECTION", "SPELLING_ONLY" }, { "REWRITE", "SHORTEN" } }) {
			mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"task\":\"" + t[0] + "\",\"text\":\"abc\",\"options\":{\"mode\":\"" + t[1] + "\"}}"))
					.andExpect(status().isOk());
		}
		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline, org.mockito.Mockito.times(2)).execute(captor.capture());
		assertThat(captor.getAllValues()).extracting(c -> ((AiCommand.Transform) c).mode())
				.containsExactly("SPELLING_ONLY", "SHORTEN");
	}

	@Test
	void anUnknownOrNonTransformTaskIs400() throws Exception {
		for (String task : List.of("TRANSLATE", "DETECT_LANGUAGE", "NOPE")) {
			mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
					.contentType(MediaType.APPLICATION_JSON).content("{\"task\":\"" + task + "\",\"text\":\"abc\"}"))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("task"));
		}
		verify(pipeline, never()).execute(any());
	}

	@Test
	void aTaskTheGatewayDoesNotServeYetIsThePipelinesValidationProblem() throws Exception {
		when(pipeline.execute(any())).thenThrow(new ApiException(ApiErrorCode.VALIDATION_FAILED, HttpStatus.BAD_REQUEST,
				"This task is not available.",
				List.of(new com.qalsmartkeyboard.platform.ApiFieldError("task", "NOT_AVAILABLE", "This task is not available.")),
				Map.of()));
		mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON).content("{\"task\":\"SCRIPT_CONVERSION\",\"text\":\"abc\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].code").value("NOT_AVAILABLE"));
	}

	@Test
	void transformCarriesTheVariationAndRejectsANonInteger() throws Exception {
		when(pipeline.execute(any())).thenReturn(new AiResult.TransformResponse(REQUEST_ID, "REWRITE", "en", "x",
				List.of(), List.of(), List.of(), QualityTier.BETA, false, null, usage()));
		mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"task\":\"REWRITE\",\"text\":\"abc\",\"variation\":4}")).andExpect(status().isOk());
		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline).execute(captor.capture());
		assertThat(((AiCommand.Transform) captor.getValue()).variation()).isEqualTo(4);
		mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"task\":\"REWRITE\",\"text\":\"abc\",\"variation\":1.5}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void transformCarriesTheOutputLanguageAndExplainInIsItsAlias() throws Exception {
		when(pipeline.execute(any())).thenReturn(new AiResult.TransformResponse(REQUEST_ID, "EXPLAIN_TEXT", "en",
				"Explanation", List.of(), List.of(), List.of(), QualityTier.BETA, false, null, usage()));
		mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"task\":\"REWRITE\",\"text\":\"abc\",\"language\":\"am\",\"outputLanguage\":\"en\","
						+ "\"options\":{\"mode\":\"SIMPLIFY\"}}"))
				.andExpect(status().isOk());
		mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"task\":\"EXPLAIN_TEXT\",\"text\":\"abc\",\"options\":{\"explainIn\":\"en\"}}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.language").value("en"));
		// explainIn of another task is ignored; a different outputLanguage next to it is a conflict
		mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON).content("{\"task\":\"SUMMARIZE\",\"text\":\"abc\","
						+ "\"options\":{\"explainIn\":\"en\"}}"))
				.andExpect(status().isOk());
		mvc.perform(post("/api/v1/ai/transform").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON).content("{\"task\":\"EXPLAIN_TEXT\",\"text\":\"abc\","
						+ "\"outputLanguage\":\"am\",\"options\":{\"explainIn\":\"en\"}}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("options.explainIn"))
				.andExpect(jsonPath("$.errors[0].code").value("CONFLICT"));

		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline, org.mockito.Mockito.times(3)).execute(captor.capture());
		List<AiCommand.Transform> sent = captor.getAllValues().stream().map(c -> (AiCommand.Transform) c).toList();
		assertThat(sent).extracting(AiCommand.Transform::task).containsExactly(AiFeature.REWRITE,
				AiFeature.EXPLAIN_TEXT, AiFeature.SUMMARIZE);
		assertThat(sent).extracting(AiCommand.Transform::outputLanguage).containsExactly("en", "en", null);
		assertThat(sent.get(0).mode()).isEqualTo("SIMPLIFY");
	}

	// ============================================================================================= replies (ADR 0027)

	static AiResult.RepliesResponse repliesResult() {
		return new AiResult.RepliesResponse(REQUEST_ID, "am",
				List.of(new AiResult.RepliesResponse.Suggestion("እሺ፣ ሐሙስ ይመቸኛል።", "POLITE"),
						new AiResult.RepliesResponse.Suggestion("ሐሙስ [ሰዓት] ላይ እንገናኝ።", "POLITE")),
				List.of(new AiResult.AiNote("QUALITY", "Beta quality: please review the result before sending.")),
				QualityTier.BETA, false, null, new AiResult.UsageSummary("SMART_REPLY", 1, "REQUEST", "PLAN_ALLOWANCE",
						149L, null, null, null, Instant.parse("2026-12-01T00:00:00Z")));
	}

	@Test
	void repliesMapTheBodyToACommandAndReturnTheContractResponse() throws Exception {
		when(pipeline.execute(any())).thenReturn(repliesResult());
		String k = key();
		mvc.perform(post("/api/v1/ai/replies").header("Authorization", bearer()).header("Idempotency-Key", k)
				.header("X-Client-Surface", "COMPANION").contentType(MediaType.APPLICATION_JSON).content("""
						{"contextText":"%s","contextLanguage":"en","replyLanguage":"am","count":2,"tone":"POLITE",
						 "addressee":{"formality":"FORMAL","gender":"MASCULINE"},"instructions":"%s notes",
						 "variation":3,"saveToHistory":true,"applyStyleProfile":false}
						""".formatted(SECRET, SECRET)))
				.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(header().string("RateLimit-Limit", "30")).andExpect(jsonPath("$.language").value("am"))
				.andExpect(jsonPath("$.suggestions.length()").value(2))
				.andExpect(jsonPath("$.suggestions[1].text").value("ሐሙስ [ሰዓት] ላይ እንገናኝ።"))
				.andExpect(jsonPath("$.suggestions[1].tone").value("POLITE"))
				.andExpect(jsonPath("$.usage.featureCode").value("SMART_REPLY"))
				.andExpect(jsonPath("$.replayed").value(false));

		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline).execute(captor.capture());
		AiCommand.Reply r = (AiCommand.Reply) captor.getValue();
		assertThat(r.feature()).isEqualTo(AiFeature.SMART_REPLY);
		assertThat(r.text().value()).isEqualTo(SECRET);
		assertThat(r.instructions().value()).isEqualTo(SECRET + " notes");
		assertThat(r.contextLanguage()).isEqualTo("en");
		assertThat(r.replyLanguage()).isEqualTo("am");
		assertThat(r.count()).isEqualTo(2);
		assertThat(r.variation()).isEqualTo(3);
		assertThat(r.tone()).isEqualTo("POLITE");
		assertThat(r.saveToHistory()).isTrue();
		assertThat(r.addressee()).isEqualTo(new Addressee(Addressee.Formality.FORMAL, Addressee.Gender.MASCULINE));
		assertThat(r.caller().idempotencyKey()).isEqualTo(k);
		assertThat(r.caller().surface()).isEqualTo(AiCommand.Surface.COMPANION);
		assertThat(r.toString()).doesNotContain(SECRET);
		assertThat(repliesResult().toString()).doesNotContain("ሐሙስ");
	}

	// ============================================================================================= drafts (ADR 0027)

	static AiResult.DraftResponse draftResult() {
		return new AiResult.DraftResponse(REQUEST_ID, "REPLY", "en", "Re: Meeting on Thursday",
				"Dear Sarah,\n\nThursday afternoon works for me. Shall we meet at [time]?\n\nBest regards,\nAbebe",
				List.of("[time]"),
				List.of(new AiResult.AiNote("QUALITY", "Beta quality: please review the result before sending.")),
				QualityTier.BETA, false, null, new AiResult.UsageSummary("DRAFT_DOCUMENT", 1, "REQUEST",
						"AI_CREDITS", 0L, new BigDecimal("7"), new BigDecimal("3.000000"), null, null));
	}

	@Test
	void draftsMapTheBodyToACommandAndReturnTheContractResponse() throws Exception {
		when(pipeline.execute(any())).thenReturn(draftResult());
		mvc.perform(post("/api/v1/ai/drafts").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"documentType":"EMAIL","mode":"REPLY","language":"en","instructions":"%s",
						 "originalEmail":"Original %s","tone":"FRIENDLY","length":"SHORT","includeSubject":true,
						 "recipient":{"name":"Sarah","role":"HR manager","formality":"FORMAL","gender":"FEMININE"},
						 "senderName":"Abebe","culturalOptions":{"calendar":"GREGORIAN"},"variation":1,
						 "saveToHistory":false,"glossaryId":"%s"}
						""".formatted(SECRET, SECRET, UUID.randomUUID())))
				.andExpect(status().isOk()).andExpect(header().string("RateLimit-Limit", "10"))
				.andExpect(jsonPath("$.mode").value("REPLY")).andExpect(jsonPath("$.language").value("en"))
				.andExpect(jsonPath("$.subject").value("Re: Meeting on Thursday"))
				.andExpect(jsonPath("$.placeholders[0]").value("[time]"))
				.andExpect(jsonPath("$.usage.featureCode").value("DRAFT_DOCUMENT"))
				.andExpect(jsonPath("$.usage.creditsCharged").value(3.0));

		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline).execute(captor.capture());
		AiCommand.Draft d = (AiCommand.Draft) captor.getValue();
		assertThat(d.feature()).isEqualTo(AiFeature.DRAFT_DOCUMENT);
		assertThat(d.mode()).isEqualTo("REPLY");
		assertThat(d.text().value()).isEqualTo("Original " + SECRET); // REPLY: the e-mail answered is the main text
		assertThat(d.instructions().value()).isEqualTo(SECRET);
		assertThat(d.tone()).isEqualTo("FRIENDLY");
		assertThat(d.length()).isEqualTo("SHORT");
		assertThat(d.includeSubject()).isTrue();
		assertThat(d.recipientName().value()).isEqualTo("Sarah");
		assertThat(d.recipientRole().value()).isEqualTo("HR manager");
		assertThat(d.senderName().value()).isEqualTo("Abebe");
		assertThat(d.addressee()).isEqualTo(new Addressee(Addressee.Formality.FORMAL, Addressee.Gender.FEMININE));
		assertThat(d.culturalOptions().calendar()).isEqualTo("GREGORIAN");
		assertThat(d.variation()).isEqualTo(1);
		assertThat(d.toString()).doesNotContain(SECRET);
		assertThat(draftResult().toString()).doesNotContain("Thursday", "[time]");
	}

	@Test
	void draftsAcceptTheOlderPurposeAndKeyPointsButNotBothNames() throws Exception {
		when(pipeline.execute(any())).thenReturn(draftResult());
		mvc.perform(post("/api/v1/ai/drafts").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"documentType":"EMAIL","language":"en","purpose":"Ask for leave",
						 "keyPoints":["from Monday"," back on Friday ",""]}"""))
				.andExpect(status().isOk());
		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline).execute(captor.capture());
		AiCommand.Draft d = (AiCommand.Draft) captor.getValue();
		assertThat(d.instructions().value()).isEqualTo("Ask for leave\n- from Monday\n- back on Friday");
		assertThat(d.modeOrDefault()).isEqualTo("NEW");
		assertThat(d.text()).isEqualTo(d.instructions());

		for (String body : List.of("{\"language\":\"en\",\"purpose\":\"a\",\"instructions\":\"b\"}",
				"{\"language\":\"en\",\"instructions\":\"b\",\"keyPoints\":\"" + SECRET + "\"}",
				"{\"language\":\"en\",\"instructions\":\"b\",\"keyPoints\":[1]}",
				"{\"language\":\"en\",\"instructions\":\"b\",\"keyPoints\":[\"" + "x".repeat(301) + "\"]}",
				"{\"language\":\"en\",\"instructions\":\"b\",\"keyPoints\":" + "[\"k\",".repeat(10) + "\"k\"]}",
				"{\"language\":\"en\",\"instructions\":\"" + SECRET + "\",\"variation\":\"" + SECRET + "\"}",
				"{\"language\":\"en\",\"instructions\":\"" + SECRET + "\",\"variation\":1.5}",
				"{\"language\":\"en\",\"instructions\":\"" + SECRET + "\",\"variation\":99999999999}",
				"{\"language\":\"en\",\"instructions\":\"" + SECRET + "\",\"recipient\":\"" + SECRET + "\"}",
				"{\"language\":\"en\",\"instructions\":\"" + SECRET + "\",\"recipient\":{\"gender\":\"" + SECRET + "\"}}",
				"{\"language\":\"en\",\"instructions\":\"" + SECRET + "\",\"includeSubject\":\"" + SECRET + "\"}")) {
			String response = mvc.perform(post("/api/v1/ai/drafts").header("Authorization", bearer())
					.header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
					.andReturn().getResponse().getContentAsString();
			assertThat(response).doesNotContain(SECRET);
		}
		verify(pipeline, org.mockito.Mockito.times(1)).execute(any());
	}

	@Test
	void malformedRepliesAre400WithoutEchoingTheText() throws Exception {
		for (String body : List.of("{\"replyLanguage\":\"am\"}", "{\"contextText\":12}",
				"{\"contextText\":\"" + SECRET + "\",\"count\":\"" + SECRET + "\"}",
				"{\"contextText\":\"" + SECRET + "\",\"instructions\":[\"" + SECRET + "\"]}",
				"{\"contextText\":\"" + SECRET + "\",\"addressee\":{\"formality\":\"" + SECRET + "\"}}")) {
			String response = mvc.perform(post("/api/v1/ai/replies").header("Authorization", bearer())
					.header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
					.andReturn().getResponse().getContentAsString();
			assertThat(response).doesNotContain(SECRET);
		}
		verifyNoInteractions(pipeline);
	}

	@Test
	void repliesAndDraftsNeedATokenAndAUuidKeyAndAreRateLimitedOnTheirOwn() throws Exception {
		for (String path : List.of("/api/v1/ai/replies", "/api/v1/ai/drafts")) {
			mvc.perform(post(path).header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
					.content("{\"contextText\":\"x\",\"language\":\"en\"}")).andExpect(status().isUnauthorized());
			mvc.perform(post(path).header("Authorization", bearer()).header("Idempotency-Key", "nope")
					.contentType(MediaType.APPLICATION_JSON).content("{\"contextText\":\"x\",\"language\":\"en\"}"))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
		}
		verifyNoInteractions(pipeline);
		org.mockito.Mockito.doAnswer(i -> new RateLimitDecision(i.getArgument(0), false, 0, Duration.ofSeconds(9),
				Duration.ofSeconds(9))).when(limiter).tryConsume(any(), any());
		for (String path : List.of("/api/v1/ai/replies", "/api/v1/ai/drafts")) {
			mvc.perform(post(path).header("Authorization", bearer()).header("Idempotency-Key", key())
					.contentType(MediaType.APPLICATION_JSON).content("{\"contextText\":\"x\",\"language\":\"en\"}"))
					.andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMITED"));
		}
		ArgumentCaptor<RateLimitPolicy> policies = ArgumentCaptor.forClass(RateLimitPolicy.class);
		verify(limiter, org.mockito.Mockito.times(4)).tryConsume(policies.capture(), eq(userId.toString()));
		assertThat(policies.getAllValues()).extracting(RateLimitPolicy::name).containsSubsequence("ai.replies.user",
				"ai.drafts.user");
		assertThat(AiController.DRAFTS_PER_USER.capacity()).isEqualTo(10);
		verifyNoInteractions(pipeline);
	}

	/** Every Problem the pipeline can raise for the ADR 0027 operations is a contract-valid response. */
	static Stream<Arguments> textActionProblems() {
		return Stream.of(ApiErrorCode.VALIDATION_FAILED, ApiErrorCode.INPUT_TOO_LONG, ApiErrorCode.LANGUAGE_NOT_SUPPORTED,
				ApiErrorCode.ACCOUNT_SUSPENDED, ApiErrorCode.DELETION_PENDING, ApiErrorCode.FEATURE_NOT_ENTITLED,
				ApiErrorCode.ON_DEVICE_ONLY_PREFERRED, ApiErrorCode.IDEMPOTENCY_KEY_REUSED,
				ApiErrorCode.REQUEST_IN_PROGRESS, ApiErrorCode.OUTPUT_GUARDRAIL_FAILED, ApiErrorCode.CONTENT_REJECTED,
				ApiErrorCode.PROVIDER_UNAVAILABLE, ApiErrorCode.PROVIDER_TIMEOUT, ApiErrorCode.LANGUAGE_PAIR_UNAVAILABLE,
				ApiErrorCode.GUEST_SESSION_INVALID)
				.flatMap(code -> Stream.of("replies", "drafts").map(op -> Arguments.of(op, code)));
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("textActionProblems")
	void everyTextActionProblemIsAContractValidProblem(String op, ApiErrorCode code) throws Exception {
		ApiException problem = code == ApiErrorCode.REQUEST_IN_PROGRESS
				? new ApiException(code, code.defaultStatus(), "Busy.", List.of(), Map.of(), Map.of("Retry-After", "2"))
				: new ApiException(code, code.defaultStatus(), "Detail.");
		when(pipeline.execute(any())).thenThrow(problem);
		mvc.perform(post("/api/v1/ai/" + op).header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"contextText\":\"abc\",\"replyLanguage\":\"am\",\"language\":\"en\",\"instructions\":\"x\"}"))
				.andExpect(status().is(code.defaultStatus().value())).andExpect(jsonPath("$.code").value(code.name()));
	}

	@Test
	void aQuotaProblemOnADraftCarriesItsExtensionMembers() throws Exception {
		when(pipeline.execute(any())).thenThrow(new QuotaExceededException("DRAFT_DOCUMENT",
				Instant.parse("2026-12-01T00:00:00Z"), BigDecimal.ONE,
				List.of(new QuotaExceededException.UpgradeOption("PLAN", "PLAN_PREMIUM"))));
		String body = mvc.perform(post("/api/v1/ai/drafts").header("Authorization", bearer())
				.header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"language\":\"en\",\"instructions\":\"" + SECRET + "\"}"))
				.andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("QUOTA_EXCEEDED"))
				.andExpect(jsonPath("$.featureCode").value("DRAFT_DOCUMENT")).andReturn().getResponse()
				.getContentAsString();
		assertThat(body).doesNotContain(SECRET);
	}

	// ============================================================================================= chat (ADR 0048)

	static AiResult.ChatResponse chatResult() {
		return new AiResult.ChatResponse(REQUEST_ID, new AiResult.ChatResponse.Message("ASSISTANT", "ከታላቅ አክብሮት ጋር፣"),
				"am", "STOP",
				List.of(new AiResult.AiNote("QUALITY", "Beta quality: please review the result before sending.")),
				QualityTier.BETA, false, new AiResult.UsageSummary("AI_CHAT", 1, "REQUEST", "PLAN_ALLOWANCE", 99L, null,
						null, null, Instant.parse("2026-12-01T00:00:00Z")));
	}

	@Test
	void chatMapsTheBodyToACommandAndReturnsTheContractResponse() throws Exception {
		when(pipeline.execute(any())).thenReturn(chatResult());
		String k = key();
		mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer()).header("Idempotency-Key", k)
				.header("X-Client-Surface", "KEYBOARD").contentType(MediaType.APPLICATION_JSON).content("""
						{"messages":[{"role":"USER","text":"%s"},{"role":"ASSISTANT","text":"Sure"},
						             {"role":"USER","text":"Write it"}],
						 "language":"am","context":{"fieldText":"%s field"},"saveToHistory":false}
						""".formatted(SECRET, SECRET)))
				.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
				.andExpect(header().string("RateLimit-Limit", "20")).andExpect(jsonPath("$.message.role").value("ASSISTANT"))
				.andExpect(jsonPath("$.message.text").value("ከታላቅ አክብሮት ጋር፣"))
				.andExpect(jsonPath("$.language").value("am")).andExpect(jsonPath("$.finishReason").value("STOP"))
				.andExpect(jsonPath("$.usage.featureCode").value("AI_CHAT"))
				.andExpect(jsonPath("$.usage.remaining").value(99)).andExpect(jsonPath("$.replayed").value(false))
				.andExpect(jsonPath("$.historyItemId").doesNotExist());

		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline).execute(captor.capture());
		AiCommand.Chat c = (AiCommand.Chat) captor.getValue();
		assertThat(c.feature()).isEqualTo(AiFeature.AI_CHAT);
		assertThat(c.messages()).extracting(AiCommand.Chat.Turn::role).containsExactly("USER", "ASSISTANT", "USER");
		assertThat(c.messages().get(0).text().value()).isEqualTo(SECRET);
		assertThat(c.text().value()).isEqualTo("Write it");
		assertThat(c.language()).isEqualTo("am");
		assertThat(c.fieldText().value()).isEqualTo(SECRET + " field");
		assertThat(c.saveToHistory()).isFalse();
		assertThat(c.caller().idempotencyKey()).isEqualTo(k);
		assertThat(c.toString()).doesNotContain(SECRET);
		assertThat(chatResult().toString()).doesNotContain("አክብሮት");
		// a truncated reply says so, and the replay marker is part of the contract
		when(pipeline.execute(any())).thenReturn(new AiResult.ChatResponse(REQUEST_ID,
				new AiResult.ChatResponse.Message("ASSISTANT", "half an"), null, "LENGTH", List.of(), null, true,
				null));
		mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON).content("{\"messages\":[{\"role\":\"USER\",\"text\":\"x\"}]}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.finishReason").value("LENGTH"))
				.andExpect(jsonPath("$.replayed").value(true)).andExpect(jsonPath("$.language").doesNotExist());
	}

	@Test
	void malformedChatBodiesAre400WithoutEchoingTheText() throws Exception {
		String turn = "{\"role\":\"USER\",\"text\":\"" + SECRET + "\"}";
		for (String body : List.of("{}", "{\"messages\":[]}", "{\"messages\":\"" + SECRET + "\"}",
				"{\"messages\":[\"" + SECRET + "\"]}", "{\"messages\":[{\"role\":5,\"text\":\"" + SECRET + "\"}]}",
				"{\"messages\":[{\"role\":\"USER\"}]}", "{\"messages\":[{\"role\":\"USER\",\"text\":{\"a\":\"" + SECRET + "\"}}]}",
				"{\"messages\":[" + turn + "],\"context\":\"" + SECRET + "\"}",
				"{\"messages\":[" + turn + "],\"context\":{\"fieldText\":[\"" + SECRET + "\"]}}",
				"{\"messages\":[" + turn + "],\"language\":[\"" + SECRET + "\"]}",
				"{\"messages\":[" + turn + "],\"saveToHistory\":\"" + SECRET + "\"}",
				"{\"messages\":[" + String.join(",", java.util.Collections.nCopies(13, turn)) + "]}",
				"[\"" + SECRET + "\"]", "not json " + SECRET)) {
			String response = mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer())
					.header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
					.andReturn().getResponse().getContentAsString();
			assertThat(response).doesNotContain(SECRET);
		}
		verifyNoInteractions(pipeline);
	}

	@Test
	void chatNeedsATokenAndAUuidKeyAndIsRateLimitedOnItsOwn() throws Exception {
		String body = "{\"messages\":[{\"role\":\"USER\",\"text\":\"x\"}]}";
		mvc.perform(post("/api/v1/ai/chat").header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
				.content(body)).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer()).header("Idempotency-Key", "nope")
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
		mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
				.content(body)).andExpect(status().isBadRequest());
		mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer()).header("Idempotency-Key", key())
				.header("X-Client-Surface", "WATCH").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("X-Client-Surface"));
		verifyNoInteractions(pipeline);
		org.mockito.Mockito.doAnswer(i -> new RateLimitDecision(i.getArgument(0), false, 0, Duration.ofSeconds(9),
				Duration.ofSeconds(9))).when(limiter).tryConsume(any(), any());
		mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("RATE_LIMITED"));
		ArgumentCaptor<RateLimitPolicy> policy = ArgumentCaptor.forClass(RateLimitPolicy.class);
		verify(limiter, org.mockito.Mockito.atLeastOnce()).tryConsume(policy.capture(), eq(userId.toString()));
		assertThat(policy.getValue().name()).isEqualTo("ai.chat.user");
		assertThat(AiController.CHAT_PER_USER.capacity()).isEqualTo(20);
		verifyNoInteractions(pipeline);
	}

	@ParameterizedTest(name = "chat {0}")
	@MethodSource("chatProblems")
	void everyChatProblemIsAContractValidProblem(ApiErrorCode code) throws Exception {
		ApiException problem = code == ApiErrorCode.REQUEST_IN_PROGRESS
				? new ApiException(code, code.defaultStatus(), "Busy.", List.of(), Map.of(), Map.of("Retry-After", "2"))
				: new ApiException(code, code.defaultStatus(), "Detail.");
		when(pipeline.execute(any())).thenThrow(problem);
		mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer()).header("Idempotency-Key", key())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"messages\":[{\"role\":\"USER\",\"text\":\"x\"}]}"))
				.andExpect(status().is(code.defaultStatus().value())).andExpect(jsonPath("$.code").value(code.name()));
	}

	static Stream<ApiErrorCode> chatProblems() {
		return Stream.of(ApiErrorCode.VALIDATION_FAILED, ApiErrorCode.INPUT_TOO_LONG,
				ApiErrorCode.LANGUAGE_NOT_SUPPORTED, ApiErrorCode.ACCOUNT_SUSPENDED, ApiErrorCode.DELETION_PENDING,
				ApiErrorCode.FEATURE_NOT_ENTITLED, ApiErrorCode.ON_DEVICE_ONLY_PREFERRED,
				ApiErrorCode.IDEMPOTENCY_KEY_REUSED, ApiErrorCode.REQUEST_IN_PROGRESS,
				ApiErrorCode.OUTPUT_GUARDRAIL_FAILED, ApiErrorCode.CONTENT_REJECTED, ApiErrorCode.PROVIDER_UNAVAILABLE,
				ApiErrorCode.PROVIDER_TIMEOUT, ApiErrorCode.GUEST_SESSION_INVALID);
	}

	@Test
	void aQuotaProblemOnAChatCarriesTheUpgradeOptionsAndNoText() throws Exception {
		when(pipeline.execute(any())).thenThrow(new QuotaExceededException("AI_CHAT",
				Instant.parse("2026-12-01T00:00:00Z"), new BigDecimal("1"),
				List.of(new QuotaExceededException.UpgradeOption("PLAN", "PLAN_PREMIUM"),
						new QuotaExceededException.UpgradeOption("CREDIT_PACK", "CREDITS_100"))));
		String body = mvc.perform(post("/api/v1/ai/chat").header("Authorization", bearer())
				.header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"messages\":[{\"role\":\"USER\",\"text\":\"" + SECRET + "\"}]}"))
				.andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("QUOTA_EXCEEDED"))
				.andExpect(jsonPath("$.featureCode").value("AI_CHAT"))
				.andExpect(jsonPath("$.upgradeOptions.length()").value(2)).andReturn().getResponse()
				.getContentAsString();
		assertThat(body).doesNotContain(SECRET);
	}

	// ============================================================================================= detect

	@Test
	void detectLanguageNeedsNoKeyAndReturnsTheContractResponse() throws Exception {
		when(pipeline.execute(any())).thenReturn(new AiResult.DetectLanguageResponse(
				List.of(new AiResult.DetectLanguageResponse.DetectedLanguage("am", "Ethi", 0.97)), false, null));
		mvc.perform(post("/api/v1/ai/detect-language").header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"text\":\"" + SECRET + "\",\"candidates\":[\"am\",\"ti\"]}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.languages[0].languageCode").value("am"))
				.andExpect(jsonPath("$.mixedLanguage").value(false)).andExpect(jsonPath("$.romanizedNative").doesNotExist());
		ArgumentCaptor<AiCommand> captor = ArgumentCaptor.forClass(AiCommand.class);
		verify(pipeline).execute(captor.capture());
		AiCommand.Detect d = (AiCommand.Detect) captor.getValue();
		assertThat(d.candidates()).containsExactly("am", "ti");
		assertThat(d.caller().idempotencyKey()).isNull();
	}

	// ============================================================================================= errors

	/** Every Problem the pipeline can raise, per operation, is a contract-valid response with its code and status. */
	static Stream<Arguments> problems() {
		return Stream.of(ApiErrorCode.VALIDATION_FAILED, ApiErrorCode.INPUT_TOO_LONG, ApiErrorCode.LANGUAGE_NOT_SUPPORTED,
				ApiErrorCode.UNAUTHENTICATED, ApiErrorCode.GUEST_SESSION_INVALID, ApiErrorCode.ACCOUNT_SUSPENDED,
				ApiErrorCode.DELETION_PENDING, ApiErrorCode.FEATURE_NOT_ENTITLED, ApiErrorCode.CONSENT_REQUIRED,
				ApiErrorCode.ON_DEVICE_ONLY_PREFERRED, ApiErrorCode.IDEMPOTENCY_KEY_REUSED,
				ApiErrorCode.REQUEST_IN_PROGRESS, ApiErrorCode.OUTPUT_GUARDRAIL_FAILED, ApiErrorCode.CONTENT_REJECTED,
				ApiErrorCode.RATE_LIMITED, ApiErrorCode.PROVIDER_UNAVAILABLE, ApiErrorCode.PROVIDER_TIMEOUT,
				ApiErrorCode.LANGUAGE_PAIR_UNAVAILABLE, ApiErrorCode.ZERO_RETENTION_UNAVAILABLE)
				.flatMap(code -> Stream.of("translate", "transform", "detect-language").map(op -> Arguments.of(op, code)));
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("problems")
	void everyPipelineProblemIsAContractValidProblem(String op, ApiErrorCode code) throws Exception {
		boolean detect = op.equals("detect-language");
		if (detect && (code == ApiErrorCode.IDEMPOTENCY_KEY_REUSED || code == ApiErrorCode.REQUEST_IN_PROGRESS
				|| code == ApiErrorCode.OUTPUT_GUARDRAIL_FAILED)) {
			return; // a keyless, unmetered, output-unchecked operation cannot raise these
		}
		ApiException problem = code == ApiErrorCode.REQUEST_IN_PROGRESS
				? new ApiException(code, code.defaultStatus(), "Busy.", List.of(), Map.of(), Map.of("Retry-After", "2"))
				: new ApiException(code, code.defaultStatus(), "Detail.");
		when(pipeline.execute(any())).thenThrow(problem);
		var request = post("/api/v1/ai/" + op).header("Authorization", bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"task\":\"REWRITE\",\"text\":\"abc\",\"destinationLanguage\":\"am\"}");
		if (!detect) {
			request.header("Idempotency-Key", key());
		}
		mvc.perform(request).andExpect(status().is(code.defaultStatus().value()))
				.andExpect(jsonPath("$.code").value(code.name())).andExpect(jsonPath("$.correlationId").exists());
	}

	@Test
	void aQuotaProblemCarriesItsExtensionMembersAndNoText() throws Exception {
		when(pipeline.execute(any())).thenThrow(new QuotaExceededException("TRANSLATE",
				Instant.parse("2026-11-19T21:00:00Z"), BigDecimal.ZERO,
				List.of(new QuotaExceededException.UpgradeOption("PLAN", "PREMIUM"))));
		String body = mvc.perform(post("/api/v1/ai/translate").header("Authorization", bearer())
				.header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"text\":\"" + SECRET + "\",\"destinationLanguage\":\"am\"}"))
				.andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("QUOTA_EXCEEDED"))
				.andExpect(jsonPath("$.featureCode").value("TRANSLATE")).andExpect(jsonPath("$.resetAt").exists())
				.andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContain(SECRET);
	}

	@Test
	void theRateLimitAnswers429BeforeTheKeyIsLookedAtOrThePipelineRuns() throws Exception {
		org.mockito.Mockito.doAnswer(i -> new RateLimitDecision(i.getArgument(0), false, 0, Duration.ofSeconds(20),
				Duration.ofSeconds(20))).when(limiter).tryConsume(any(), any());
		for (String path : List.of("translate", "transform", "detect-language")) {
			mvc.perform(post("/api/v1/ai/" + path).header("Authorization", bearer()).header("Idempotency-Key", key())
					.contentType(MediaType.APPLICATION_JSON).content("{\"task\":\"REWRITE\",\"text\":\"abc\"}"))
					.andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("RATE_LIMITED"))
					.andExpect(header().string("Retry-After", "20")).andExpect(header().string("RateLimit-Remaining", "0"));
		}
		verifyNoInteractions(pipeline);
		ArgumentCaptor<RateLimitPolicy> policies = ArgumentCaptor.forClass(RateLimitPolicy.class);
		verify(limiter, org.mockito.Mockito.times(3)).tryConsume(policies.capture(), eq(userId.toString()));
		assertThat(policies.getAllValues()).extracting(RateLimitPolicy::name)
				.containsExactly("ai.translate.user", "ai.transform.user", "ai.detect.user");
	}

	// ============================================================================================= capabilities

	static ProviderDescriptor provider(String code, ProviderCapability... capabilities) {
		return new ProviderDescriptor(code, code, ProviderType.SELF_HOSTED, ProviderStatus.ACTIVE,
				new DataPolicy(false, false, java.util.Set.of("local"), true), List.of(capabilities));
	}

	static ResolvedEntitlements plan(AccessState access, String... allowed) {
		java.util.LinkedHashMap<String, FeatureEntitlement> features = new java.util.LinkedHashMap<>();
		for (AiFeature f : AiFeature.values()) {
			boolean on = List.of(allowed).contains(f.name());
			features.put(f.name(), new FeatureEntitlement(f.name(), true, on, MeteringUnit.REQUEST, 10L, null,
					BigDecimal.ONE, false, FeatureEntitlement.Origin.PLAN));
		}
		return new ResolvedEntitlements(UUID.randomUUID(), Instant.now(), access, Optional.empty(), "v", features);
	}

	void providers() {
		when(registry.activeDescriptors()).thenReturn(List.of(
				provider("a", new ProviderCapability(AiFeature.TRANSLATE, "en", "am", QualityTier.BETA, true, 3000, "m1"),
						new ProviderCapability(AiFeature.TRANSLATE, "am", "en", QualityTier.EXPERIMENTAL, true, 5000, "m1"),
						new ProviderCapability(AiFeature.SUMMARIZE, "en", null, QualityTier.PRODUCTION, true, 5000, "m1"),
						new ProviderCapability(AiFeature.DETECT_LANGUAGE, null, null, QualityTier.BETA, true, null, "lid")),
				provider("b", new ProviderCapability(AiFeature.TRANSLATE, "en", "am", QualityTier.PRODUCTION, false, 8000,
						"m2"),
						new ProviderCapability(AiFeature.REWRITE, "am", null, QualityTier.BETA, true, 5000, "m2"))));
	}

	@Test
	void capabilitiesForAnAnonymousCallerListEveryExposedServedPair() throws Exception {
		providers();
		mvc.perform(get("/api/v1/ai/capabilities")).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")))
				.andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("private")))
				.andExpect(header().exists("ETag"))
				.andExpect(jsonPath("$.generatedAt").exists()).andExpect(jsonPath("$.items.length()").value(4))
				.andExpect(jsonPath("$.items[0].featureCode").value("DETECT_LANGUAGE"))
				.andExpect(jsonPath("$.items[0].maxInputCharacters").value(1000))
				.andExpect(jsonPath("$.items[0].sourceLanguage").doesNotExist())
				.andExpect(jsonPath("$.items[1].featureCode").value("REWRITE"))
				.andExpect(jsonPath("$.items[2].featureCode").value("SUMMARIZE")) // served since ADR 0027
				.andExpect(jsonPath("$.items[3].featureCode").value("TRANSLATE"))
				.andExpect(jsonPath("$.items[3].qualityTier").value("PRODUCTION")) // the better of the two providers
				.andExpect(jsonPath("$.items[3].maxInputCharacters").value(5000)) // capped by the contract limit
				.andExpect(jsonPath("$.items[3].execution").value("SERVER"))
				.andExpect(jsonPath("$.items[3].supportsStreaming").value(false));
		verifyNoInteractions(entitlements);
	}

	@Test
	void capabilitiesForASignedInCallerFollowThePlan() throws Exception {
		providers();
		when(entitlements.resolve(userId)).thenReturn(plan(AccessState.GRANTED, "TRANSLATE", "DETECT_LANGUAGE"));
		mvc.perform(get("/api/v1/ai/capabilities").header("Authorization", bearer())).andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[0].featureCode").value("DETECT_LANGUAGE"))
				.andExpect(jsonPath("$.items[1].featureCode").value("TRANSLATE"));
	}

	@Test
	void capabilitiesAreEmptyWhenTheAccountCannotUseServerAi() throws Exception {
		providers();
		when(entitlements.resolve(userId)).thenReturn(plan(AccessState.SUSPENDED, "TRANSLATE"));
		mvc.perform(get("/api/v1/ai/capabilities").header("Authorization", bearer())).andExpect(status().isOk())
				.andExpect(jsonPath("$.items").isEmpty());
		// deletion pending: language detection only (D33)
		when(entitlements.resolve(userId)).thenReturn(plan(AccessState.DELETED, "DETECT_LANGUAGE", "TRANSLATE"));
		mvc.perform(get("/api/v1/ai/capabilities").header("Authorization", bearer())).andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].featureCode").value("DETECT_LANGUAGE"));
		// ON_DEVICE_ONLY: the server offers nothing (D33)
		when(users.defaults(userId)).thenReturn(new AiUserContext.Defaults("INFORMAL", "UNKNOWN", "NATURAL", true,
				"GREGORIAN", "INTERNATIONAL", "WESTERN", AiUserContext.Defaults.MARKET_ZONE, "ON_DEVICE_ONLY"));
		when(entitlements.resolve(userId)).thenReturn(plan(AccessState.GRANTED, "TRANSLATE"));
		mvc.perform(get("/api/v1/ai/capabilities").header("Authorization", bearer())).andExpect(status().isOk())
				.andExpect(jsonPath("$.items").isEmpty());
	}

	@Test
	void capabilitiesWithNoActiveProviderAreAnEmptyList() throws Exception {
		when(registry.activeDescriptors()).thenReturn(List.of());
		mvc.perform(get("/api/v1/ai/capabilities")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
	}

	@Test
	void capabilitiesAreRateLimitedPerClient() throws Exception {
		org.mockito.Mockito.doAnswer(i -> new RateLimitDecision(i.getArgument(0), false, 0, Duration.ofSeconds(5),
				Duration.ofSeconds(5))).when(limiter).tryConsume(any(), any());
		mvc.perform(get("/api/v1/ai/capabilities")).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("RATE_LIMITED"));
		verifyNoInteractions(registry);
	}

	// ================================================================================ translation catalogue (ADR 0040)

	static LanguageCatalog.Language lang(String code, String english, String nativeName, String script, boolean rtl,
			boolean typing, int order) {
		return new LanguageCatalog.Language(code, english, LanguageCatalog.script(script), true, nativeName, script, rtl,
				typing, order);
	}

	void catalogue() {
		when(languages.allActive()).thenReturn(List.of(lang("am", "Amharic", "አማርኛ", "Ethi", false, true, 10),
				lang("en", "English", "English", "Latn", false, true, 40),
				lang("ar", "Arabic", "العربية", "Arab", true, true, 45),
				lang("aa", "Afar", "Qafár af", "Latn", false, true, 60),
				lang("fr", "French", "Français", "Latn", false, false, 1000),
				lang("he", "Hebrew", "עברית", "Hebr", true, false, 1000)));
		when(registry.activeDescriptors()).thenReturn(List.of(
				provider("a", new ProviderCapability(AiFeature.TRANSLATE, "en", "am", QualityTier.BETA, true, 5000, "m1"),
						new ProviderCapability(AiFeature.TRANSLATE, null, null, QualityTier.BETA, true, 5000, "m1",
								java.util.Set.of("am", "en", "ar", "fr", "he"), java.util.Set.of("am", "en", "ar", "fr"))),
				provider("b", new ProviderCapability(AiFeature.TRANSLATE, "en", "am", QualityTier.PRODUCTION, false,
						5000, "m2"))));
	}

	@Test
	void capabilitiesListTheTranslationCatalogueInCatalogueOrder() throws Exception {
		catalogue();
		mvc.perform(get("/api/v1/ai/capabilities")).andExpect(status().isOk())
				.andExpect(jsonPath("$.translationLanguages.length()").value(5)) // Afar: no provider lists it
				.andExpect(jsonPath("$.translationLanguages[*].code").value(
						org.hamcrest.Matchers.contains("am", "en", "ar", "fr", "he")))
				.andExpect(jsonPath("$.translationLanguages[0].nativeName").value("አማርኛ"))
				.andExpect(jsonPath("$.translationLanguages[0].qualityTier").value("PRODUCTION"))
				.andExpect(jsonPath("$.translationLanguages[0].isTypingLanguage").value(true))
				.andExpect(jsonPath("$.translationLanguages[2].writingDirection").value("RTL"))
				.andExpect(jsonPath("$.translationLanguages[3].isTypingLanguage").value(false))
				.andExpect(jsonPath("$.translationLanguages[3].asSource").value(true))
				.andExpect(jsonPath("$.translationLanguages[3].supportsAutoDetection").value(true))
				.andExpect(jsonPath("$.translationLanguages[4].code").value("he"))
				.andExpect(jsonPath("$.translationLanguages[4].asSource").value(true))
				.andExpect(jsonPath("$.translationLanguages[4].asDestination").value(false))
				.andExpect(jsonPath("$.translationLanguages[4].scriptCode").value("Hebr"))
				// the any-pair row is one item without languages
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[1].featureCode").value("TRANSLATE"))
				.andExpect(jsonPath("$.items[1].sourceLanguage").doesNotExist())
				.andExpect(jsonPath("$.items[1].destinationLanguage").doesNotExist());
	}

	@Test
	void capabilitiesRevalidateWithTheEtag() throws Exception {
		catalogue();
		String etag = mvc.perform(get("/api/v1/ai/capabilities")).andExpect(status().isOk()).andReturn().getResponse()
				.getHeader("ETag");
		assertThat(etag).matches("\"[0-9a-f]{32}\"");
		mvc.perform(get("/api/v1/ai/capabilities").header("If-None-Match", etag)).andExpect(status().isNotModified())
				.andExpect(header().string("ETag", etag)).andExpect(content().string(""));
		mvc.perform(get("/api/v1/ai/capabilities").header("If-None-Match", "W/" + etag))
				.andExpect(status().isNotModified());
		mvc.perform(get("/api/v1/ai/capabilities").header("If-None-Match", "\"stale\"")).andExpect(status().isOk());
		// a changed catalogue is a new tag
		when(languages.allActive()).thenReturn(List.of(lang("am", "Amharic", "አማርኛ", "Ethi", false, true, 10)));
		mvc.perform(get("/api/v1/ai/capabilities").header("If-None-Match", etag)).andExpect(status().isOk())
				.andExpect(jsonPath("$.translationLanguages.length()").value(1));
	}

	@Test
	void theCatalogueFollowsThePlanLikeTheItems() throws Exception {
		catalogue();
		when(entitlements.resolve(userId)).thenReturn(plan(AccessState.GRANTED, "DETECT_LANGUAGE"));
		mvc.perform(get("/api/v1/ai/capabilities").header("Authorization", bearer())).andExpect(status().isOk())
				.andExpect(jsonPath("$.translationLanguages").isEmpty());
	}
}
