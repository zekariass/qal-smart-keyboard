package com.qalsmartkeyboard.identity.security;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.identity.account.UserAccountStore;
import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.identity.token.TokenConfiguration;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.ProblemResponseWriter;

import jakarta.servlet.DispatcherType;

/**
 * The application's only {@link SecurityFilterChain} (OI-P11): a stateless resource server for access tokens.
 *
 * <ul>
 * <li>No HTTP session, no CSRF (no cookies; every call carries a bearer token), no form/basic login, no request
 * cache.</li>
 * <li>Anonymous access exactly where the contract's operation {@code security} allows it ({@link ApiPaths}), plus the
 * public web pages ({@link ApiPaths#PUBLIC_PAGES}); every other request (including unknown paths) needs a valid ES256
 * access token.</li>
 * <li>401 and 403 are contract Problems with correlation id ({@link ApiAuthenticationEntryPoint}, access-denied
 * handler) written by the platform's {@link ProblemResponseWriter}.</li>
 * <li>CORS only for the Admin API (plus session refresh and logout) and only for the configured admin-console origins
 * ({@link AdminCorsProperties});
 * none by default.</li>
 * </ul>
 * The access token is verified statelessly (signature, claims, expiry); see {@code AuthenticatedUser} for the
 * revocation window this implies. Guest tokens are the exception: see {@link #authenticate}. The app-version gate
 * (B1.6) is an MVC interceptor and therefore runs after authentication.
 */
@Configuration(proxyBeanMethods = false)
@Import(TokenConfiguration.class)
@EnableConfigurationProperties(AdminCorsProperties.class)
public class ApiSecurityConfiguration {

	/** The admin API paths that may be called cross-origin by the admin console. */
	static final String ADMIN_PATHS = "/admin/v1/**";

	/**
	 * The two app session operations the console also calls (ADR 0019 amendment 2026-12-30): its session comes from
	 * the admin sign-in and is renewed and ended like an app session.
	 */
	static final List<String> CONSOLE_SESSION_PATHS = List.of("/api/v1/auth/refresh", "/api/v1/auth/logout");

	@Bean
	SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, JwtDecoder accessTokenDecoder,
			ProblemResponseWriter problems, ObjectProvider<UserAccountStore> accounts, AdminCorsProperties cors)
			throws Exception {
		ApiAuthenticationEntryPoint entryPoint = new ApiAuthenticationEntryPoint(problems);
		AccessDeniedHandler accessDenied = accessDeniedHandler(problems);
		return http.cors(c -> c.configurationSource(adminCors(cors)))
				.csrf(csrf -> csrf.disable())
				.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.httpBasic(b -> b.disable()).formLogin(f -> f.disable()).logout(l -> l.disable())
				.requestCache(c -> c.disable())
				.authorizeHttpRequests(a -> a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
						.requestMatchers(ApiPaths.PARTNER).denyAll()
						.requestMatchers(ApiPaths.OPTIONAL_BEARER, ApiPaths.NO_BEARER, ApiPaths.PUBLIC_PAGES).permitAll()
						.anyRequest().authenticated())
				.oauth2ResourceServer(o -> o.bearerTokenResolver(bearerTokenResolver())
						.jwt(j -> j.decoder(accessTokenDecoder)
								.jwtAuthenticationConverter(jwt -> authenticate(jwt, accounts.getIfAvailable())))
						.authenticationEntryPoint(entryPoint).accessDeniedHandler(accessDenied))
				.exceptionHandling(e -> e.authenticationEntryPoint(entryPoint).accessDeniedHandler(accessDenied))
				.build();
	}

	/**
	 * The authentication of a verified access token, with one primary-key lookup of the account:
	 * <ul>
	 * <li>A <b>guest</b> token is honoured only while its account is an active guest, or a guest whose deletion is
	 * pending (B2.6/ADR 0010, ADR 0015): once the guest is merged into or upgraded to a registered account (or suspended
	 * or deleted), its remaining access tokens are refused at once rather than at expiry
	 * ({@code GUEST_SESSION_INVALID}), so they can neither act on the merged guest nor trigger a second merge.</li>
	 * <li>A <b>registered</b> token is refused ({@code UNAUTHENTICATED}, {@code invalid_token}) once its account is
	 * deleted (from the moment the deletion executor starts, B6.2/ADR 0015) or merged, so nothing can write rows for a
	 * deleted account after its data was purged. Otherwise registered tokens are stateless (a revoked session's access
	 * token lives out its 15 minutes, see {@code AuthenticatedUser}); a token whose account row does not exist is left
	 * to the endpoint (it never resolves to any data).</li>
	 * </ul>
	 * Without the account store (MVC slice tests only) guest tokens are refused (fail closed) and registered tokens pass.
	 */
	static AccessTokenAuthentication authenticate(Jwt jwt, UserAccountStore accounts) {
		AuthenticatedUser principal = AccessTokenService.principal(jwt);
		UserAccountStore.AccountState state = accounts == null ? null
				: accounts.state(principal.userId()).orElse(null);
		if (principal.isGuest()) {
			if (state == null || !state.acceptsGuestToken()) {
				throw new GuestSessionInvalidException();
			}
		}
		else if (state != null && state.isClosed()) {
			throw new InvalidBearerTokenException("The account is closed");
		}
		return new AccessTokenAuthentication(principal);
	}

	/**
	 * CORS for the admin console (A5-03): exact configured origins only, on {@link #ADMIN_PATHS} and
	 * {@link #CONSOLE_SESSION_PATHS} only, bearer header
	 * (no credentials). With no origins nothing is registered, so no request gets CORS headers and a cross-origin
	 * preflight is refused, as before. Spring Security answers a matching preflight itself, before authentication.
	 */
	static CorsConfigurationSource adminCors(AdminCorsProperties properties) {
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		if (!properties.allowedOrigins().isEmpty()) {
			CorsConfiguration admin = new CorsConfiguration();
			admin.setAllowedOrigins(properties.allowedOrigins());
			admin.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
			admin.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "X-Correlation-Id"));
			admin.setExposedHeaders(List.of("X-Correlation-Id", "Retry-After"));
			admin.setAllowCredentials(false);
			admin.setMaxAge(600L);
			source.registerCorsConfiguration(ADMIN_PATHS, admin);
			CONSOLE_SESSION_PATHS.forEach(path -> source.registerCorsConfiguration(path, admin));
		}
		return source;
	}

	/** 403 {@code FORBIDDEN} Problem for an authenticated caller that the chain does not allow. */
	static AccessDeniedHandler accessDeniedHandler(ProblemResponseWriter problems) {
		return (request, response, denied) -> problems.write(request, response,
				new ApiException(ApiErrorCode.FORBIDDEN, HttpStatus.FORBIDDEN, null, List.of(), Map.of()));
	}

	/**
	 * Bearer tokens from the {@code Authorization} header only, and never on the no-bearer, public-page and partner
	 * paths.
	 */
	static BearerTokenResolver bearerTokenResolver() {
		DefaultBearerTokenResolver header = new DefaultBearerTokenResolver();
		return request -> ApiPaths.NO_BEARER.matches(request) || ApiPaths.PUBLIC_PAGES.matches(request)
				|| ApiPaths.PARTNER.matches(request) ? null : header.resolve(request);
	}
}
