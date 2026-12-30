package com.qalsmartkeyboard.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.platform.web.ServletProblemResponseWriter;

/** A5-03: the admin console may call /admin/v1 cross-origin from configured exact origins only; nothing else gets CORS. */
@WebMvcTest(controllers = AdminCorsTest.Endpoints.class,
		properties = "qal.identity.admin-cors.allowed-origins=https://admin.example.test")
@Import({ ApiSecurityConfiguration.class, ServletProblemResponseWriter.class, AdminCorsTest.Endpoints.class })
class AdminCorsTest {

	static final String CONSOLE = "https://admin.example.test";

	@RestController
	static class Endpoints {

		@GetMapping("/admin/v1/cors-probe")
		String admin() {
			return "ok";
		}

		@GetMapping("/api/v1/cors-probe")
		String app() {
			return "ok";
		}
	}

	@Autowired
	MockMvc mvc;
	@Autowired
	AccessTokenService tokens;

	@Test
	void aPreflightFromTheConsoleOriginIsAnsweredWithoutAuthenticationAndWithoutCredentials() throws Exception {
		mvc.perform(options("/admin/v1/cors-probe").header("Origin", CONSOLE)
				.header("Access-Control-Request-Method", "PUT")
				.header("Access-Control-Request-Headers", "authorization,content-type"))
				.andExpect(status().isOk())
				.andExpect(header().string("Access-Control-Allow-Origin", CONSOLE))
				.andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
	}

	@Test
	void anAuthenticatedAdminCallFromTheConsoleCarriesTheAllowOriginHeader() throws Exception {
		String bearer = "Bearer " + tokens.issue(UUID.randomUUID(), UUID.randomUUID(), null, "REGISTERED").value();
		mvc.perform(get("/admin/v1/cors-probe").header("Origin", CONSOLE).header("Authorization", bearer))
				.andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin", CONSOLE));
	}

	/** ADR 0019 amendment: the console renews and ends its session through the app's refresh and logout. */
	@Test
	void theConsoleMayAlsoRefreshAndLogOutCrossOrigin() throws Exception {
		for (String path : List.of("/api/v1/auth/refresh", "/api/v1/auth/logout", "/admin/v1/auth/google",
				"/admin/v1/auth/verify")) {
			mvc.perform(options(path).header("Origin", CONSOLE).header("Access-Control-Request-Method", "POST")
					.header("Access-Control-Request-Headers", "authorization,content-type"))
					.andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin", CONSOLE))
					.andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
		}
		mvc.perform(options("/api/v1/auth/oauth/GOOGLE").header("Origin", CONSOLE)
				.header("Access-Control-Request-Method", "POST"))
				.andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
	}

	@Test
	void otherOriginsAndNonAdminPathsGetNoCors() throws Exception {
		mvc.perform(options("/admin/v1/cors-probe").header("Origin", "https://evil.example.test")
				.header("Access-Control-Request-Method", "GET"))
				.andExpect(status().isForbidden()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
		mvc.perform(options("/api/v1/cors-probe").header("Origin", CONSOLE)
				.header("Access-Control-Request-Method", "GET"))
				.andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
	}

	@Test
	void noOriginsMeansNoCorsAndWildcardsOrPathsAreRefusedAtStartup() {
		MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/admin/v1/cors-probe");
		assertThat(ApiSecurityConfiguration.adminCors(new AdminCorsProperties(null)).getCorsConfiguration(request))
				.isNull();
		assertThat(ApiSecurityConfiguration.adminCors(new AdminCorsProperties(List.of(" ", ""))).getCorsConfiguration(
				request)).isNull();
		assertThatThrownBy(() -> new AdminCorsProperties(List.of("*"))).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new AdminCorsProperties(List.of("https://*.example.test")))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new AdminCorsProperties(List.of("https://admin.example.test/console")))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new AdminCorsProperties(List.of("ftp://admin.example.test")))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
