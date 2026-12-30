package com.qalsmartkeyboard.platform.google;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Access tokens of the instance's own service account from the Compute Engine / Cloud Run / GKE metadata server:
 * {@code GET <base>/computeMetadata/v1/instance/service-accounts/default/token} with {@code Metadata-Flavor: Google}.
 * An answer without the {@code Metadata-Flavor: Google} response header is refused (it is not the metadata server).
 * The token carries the scopes of the instance (Cloud Run: {@code cloud-platform}; on Compute Engine the VM's access
 * scopes must include it). Caching, single flight and failures as in {@link GoogleAccessTokens}.
 *
 * <p>The metadata server is plain http on a link-local address by Google's design; this class only receives a token
 * from it and never sends one.
 */
public final class GoogleMetadataServerTokens extends GoogleAccessTokens {

	public static final URI DEFAULT_BASE_URL = URI.create("http://metadata.google.internal");
	public static final String TOKEN_PATH = "/computeMetadata/v1/instance/service-accounts/default/token";
	public static final String FLAVOR_HEADER = "Metadata-Flavor";
	public static final String FLAVOR = "Google";

	private static final Logger log = LoggerFactory.getLogger(GoogleMetadataServerTokens.class);

	private final URI tokenUri;
	private final String hint;
	private final RestClient client;

	/**
	 * @param baseUrl the metadata server origin, normally {@link #DEFAULT_BASE_URL}
	 * @param hint    what to check when it refuses, in log lines (setting names, never values)
	 */
	public GoogleMetadataServerTokens(URI baseUrl, String purpose, String hint, RestClient client, Clock clock) {
		super(clock, purpose);
		String base = Objects.requireNonNull(baseUrl, "baseUrl").toString();
		while (base.endsWith("/")) {
			base = base.substring(0, base.length() - 1);
		}
		this.tokenUri = URI.create(base + TOKEN_PATH);
		this.hint = Objects.requireNonNull(hint, "hint");
		this.client = Objects.requireNonNull(client, "client");
	}

	@Override
	public String toString() {
		return "GoogleMetadataServerTokens[tokenUri=" + tokenUri + "]";
	}

	@Override
	protected Token fetch(Instant now) {
		try {
			return client.get().uri(tokenUri).header(FLAVOR_HEADER, FLAVOR).accept(MediaType.APPLICATION_JSON)
					.exchange((req, res) -> {
						if (!FLAVOR.equals(res.getHeaders().getFirst(FLAVOR_HEADER))) {
							log.warn("The metadata server answer has no {}: {} header (HTTP {}): {} calls fail; {}",
									FLAVOR_HEADER, FLAVOR, res.getStatusCode().value(), purpose(), hint);
							throw new Unavailable("token_not_metadata_server");
						}
						return parse(res, now, "The metadata server", hint);
					});
		}
		catch (Unavailable e) {
			throw e;
		}
		catch (RuntimeException e) {
			throw unreachable("The metadata server", e);
		}
	}
}
