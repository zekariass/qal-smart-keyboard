package com.qalsmartkeyboard.identity.security;

import java.net.URI;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code qal.identity.admin-cors.*}: browser access to the Admin API ({@code /admin/v1/**}) from the admin console
 * (admin-web), which is served from another origin than the API (audit A5-03).
 *
 * <p>Off by default: with no origins configured the API sends no CORS headers at all and a browser on another origin
 * cannot call it. Each entry is an exact origin ({@code scheme://host[:port]}, no path, no wildcard); the console sends
 * its bearer token in the {@code Authorization} header, so credentials (cookies) are never allowed. Only the admin
 * paths and the console's session refresh and logout ({@code /api/v1/auth/refresh}, {@code /api/v1/auth/logout}) get
 * CORS; the rest of the app API stays same-origin/native only.
 *
 * @param allowedOrigins exact origins of the admin console, e.g. {@code https://admin.example.com} (env
 *                       {@code ZEKEY_ADMIN_CORS_ALLOWED_ORIGINS}, comma separated)
 */
@ConfigurationProperties("qal.identity.admin-cors")
record AdminCorsProperties(List<String> allowedOrigins) {

	AdminCorsProperties {
		allowedOrigins = allowedOrigins == null ? List.of()
				: allowedOrigins.stream().map(String::trim).filter(o -> !o.isEmpty()).toList();
		for (String origin : allowedOrigins) {
			requireExactOrigin(origin);
		}
	}

	private static void requireExactOrigin(String origin) {
		String problem = null;
		if (origin.contains("*")) {
			problem = "wildcards are not allowed";
		}
		else {
			try {
				URI uri = URI.create(origin);
				String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
				if (!(scheme.equals("https") || scheme.equals("http")) || uri.getHost() == null
						|| uri.getRawUserInfo() != null || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
						|| uri.getRawQuery() != null || uri.getRawFragment() != null) {
					problem = "must be scheme://host[:port] without path";
				}
			}
			catch (IllegalArgumentException e) {
				problem = "is not a valid origin";
			}
		}
		if (problem != null) {
			throw new IllegalArgumentException("qal.identity.admin-cors.allowed-origins entry '" + origin + "' " + problem);
		}
	}
}
