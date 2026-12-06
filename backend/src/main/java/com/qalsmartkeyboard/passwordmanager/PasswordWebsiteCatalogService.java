package com.qalsmartkeyboard.passwordmanager;

import java.net.IDN;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsite;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteCategories;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteCatalogVersion;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteCategoryCount;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteChange;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteChangePage;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsitePage;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteStatusUpdate;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordWebsiteUpsert;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;

/** Backend-managed global website catalogue. Administrators mutate it; every mutation advances a catalogue version. */
@Component
class PasswordWebsiteCatalogService {

	private static final Pattern SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{0,79}$");
	private static final Pattern PACKAGE_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");
	private static final Set<String> CATEGORIES = Set.of("SOCIAL_MEDIA", "EMAIL_AND_ACCOUNTS", "SHOPPING",
			"ENTERTAINMENT", "WORK_AND_DEVELOPMENT", "OTHER");
	private static final String COLUMNS = """
			id, slug, name, canonical_url, domains, category, icon_url, android_package_names, signing_certificates,
			description, is_verified, is_active, sort_order, catalog_version, created_at, updated_at, deleted_at
			""";

	private final JdbcClient jdbc;
	private final TransactionTemplate transactions;
	private final Clock clock;

	PasswordWebsiteCatalogService(JdbcClient jdbc, TransactionTemplate transactions, ObjectProvider<Clock> clock) {
		this.jdbc = jdbc;
		this.transactions = transactions;
		this.clock = clock.getIfAvailable(Clock::systemUTC);
	}

	// -------------------------------------------------------------------------------------------- public reads

	PasswordWebsitePage listPublic(String query, String category, String cursor, Integer requestedLimit) {
		Category.validate(category, true);
		int limit = limit(requestedLimit);
		int offset = cursor(cursor);
		String pattern = query == null || query.isBlank() ? null : "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
		List<PasswordWebsite> rows = jdbc.sql("SELECT " + COLUMNS + " FROM password_website_catalog "
				+ "WHERE is_active AND deleted_at IS NULL "
				+ "AND (CAST(:category AS text) IS NULL OR category = :category) "
				+ "AND (CAST(:pattern AS text) IS NULL OR lower(name) LIKE :pattern OR EXISTS ("
				+ "SELECT 1 FROM unnest(domains) d WHERE lower(d) LIKE :pattern)) "
				+ "ORDER BY category, sort_order, name, id LIMIT :limit OFFSET :offset")
				.param("category", category).param("pattern", pattern).param("limit", limit + 1)
				.param("offset", offset).query(this::website).list();
		return page(rows, limit, offset);
	}

	PasswordWebsitePage recentlyUpdated(Integer requestedLimit) {
		int limit = Math.min(limit(requestedLimit), 50);
		List<PasswordWebsite> rows = jdbc.sql("SELECT " + COLUMNS + " FROM password_website_catalog "
				+ "WHERE is_active AND deleted_at IS NULL ORDER BY updated_at DESC, id LIMIT " + limit)
				.query(this::website).list();
		return new PasswordWebsitePage(rows, null, catalogVersion().catalogVersion());
	}

	PasswordWebsiteCategories categories() {
		List<PasswordWebsiteCategoryCount> rows = jdbc.sql("""
				SELECT category, COUNT(*)::INT AS website_count FROM password_website_catalog
				WHERE is_active AND deleted_at IS NULL GROUP BY category ORDER BY category
				""").query((rs, n) -> new PasswordWebsiteCategoryCount(rs.getString("category"), rs.getInt("website_count")))
				.list();
		return new PasswordWebsiteCategories(rows, catalogVersion().catalogVersion());
	}

	PasswordWebsite publicWebsite(UUID id) {
		PasswordWebsite website = row(id);
		if (website == null || !website.isActive() || deleted(id)) {
			throw notFound();
		}
		return website;
	}

	PasswordWebsiteCatalogVersion catalogVersion() {
		return jdbc.sql("SELECT version, updated_at FROM password_website_catalog_state WHERE singleton")
				.query((rs, n) -> new PasswordWebsiteCatalogVersion(rs.getLong("version"), rs.getTimestamp("updated_at").toInstant()))
				.single();
	}

	PasswordWebsiteChangePage changes(long sinceVersion, Integer requestedLimit) {
		if (sinceVersion < 0) {
			throw PasswordVaultService.invalid("sinceVersion", "MIN", "sinceVersion must be zero or greater.");
		}
		int limit = limit(requestedLimit);
		List<PasswordWebsite> rows = jdbc.sql("SELECT " + COLUMNS + " FROM password_website_catalog "
				+ "WHERE catalog_version > :since ORDER BY catalog_version LIMIT " + (limit + 1))
				.param("since", sinceVersion).query(this::website).list();
		boolean hasMore = rows.size() > limit;
		if (hasMore) {
			rows = rows.subList(0, limit);
		}
		List<PasswordWebsiteChange> changes = new ArrayList<>();
		for (PasswordWebsite row : rows) {
			changes.add(new PasswordWebsiteChange(row, isDeleted(row.id())));
		}
		return new PasswordWebsiteChangePage(List.copyOf(changes), catalogVersion().catalogVersion(), hasMore);
	}

	// -------------------------------------------------------------------------------------------- administration

	PasswordWebsitePage listAdmin(String query, String category, Boolean active, String cursor, Integer requestedLimit) {
		Category.validate(category, true);
		int limit = limit(requestedLimit);
		int offset = cursor(cursor);
		String pattern = query == null || query.isBlank() ? null : "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
		List<PasswordWebsite> rows = jdbc.sql("SELECT " + COLUMNS + " FROM password_website_catalog "
				+ "WHERE (CAST(:category AS text) IS NULL OR category = :category) "
				+ "AND (CAST(:active AS boolean) IS NULL OR is_active = :active) "
				+ "AND (CAST(:pattern AS text) IS NULL OR lower(name) LIKE :pattern OR lower(slug) LIKE :pattern OR EXISTS ("
				+ "SELECT 1 FROM unnest(domains) d WHERE lower(d) LIKE :pattern)) "
				+ "ORDER BY sort_order, name, id LIMIT :limit OFFSET :offset")
				.param("category", category).param("active", active).param("pattern", pattern)
				.param("limit", limit + 1).param("offset", offset).query(this::website).list();
		return page(rows, limit, offset);
	}

	PasswordWebsite adminWebsite(UUID id) {
		PasswordWebsite website = row(id);
		if (website == null) {
			throw notFound();
		}
		return website;
	}

	PasswordWebsite create(PasswordWebsiteUpsert in) {
		ValidatedWebsite valid = validate(in);
		return transactions.execute(status -> {
			long version = bumpCatalogVersion();
			Instant now = now();
			try {
				UUID id = UUID.randomUUID();
				jdbc.sql("""
						INSERT INTO password_website_catalog (id, slug, name, canonical_url, domains, category, icon_url,
						    android_package_names, signing_certificates, description, is_verified, is_active, sort_order,
						    catalog_version, created_at, updated_at)
						VALUES (:id, :slug, :name, :url, :domains, :category, :icon, :packages, :certs, :description,
						    :verified, :active, :sort, :version, :now, :now)
						""").param("id", id).param("slug", valid.slug()).param("name", valid.name())
						.param("url", valid.canonicalUrl()).param("domains", valid.domains()).param("category", valid.category())
						.param("icon", valid.iconUrl()).param("packages", valid.packages()).param("certs", valid.certificates())
						.param("description", valid.description()).param("verified", valid.verified())
						.param("active", valid.active()).param("sort", valid.sortOrder()).param("version", version)
						.param("now", ts(now)).update();
				return row(id);
			}
			catch (DuplicateKeyException e) {
				throw conflictSlug();
			}
		});
	}

	PasswordWebsite update(UUID id, PasswordWebsiteUpsert in) {
		ValidatedWebsite valid = validate(in);
		return transactions.execute(status -> {
			if (row(id) == null || isDeleted(id)) {
				throw notFound();
			}
			long version = bumpCatalogVersion();
			try {
				jdbc.sql("""
						UPDATE password_website_catalog SET slug = :slug, name = :name, canonical_url = :url,
						       domains = :domains, category = :category, icon_url = :icon, android_package_names = :packages,
						       signing_certificates = :certs, description = :description, is_verified = :verified,
						       is_active = :active, sort_order = :sort, catalog_version = :version, updated_at = :now
						WHERE id = :id
						""").param("slug", valid.slug()).param("name", valid.name()).param("url", valid.canonicalUrl())
						.param("domains", valid.domains()).param("category", valid.category()).param("icon", valid.iconUrl())
						.param("packages", valid.packages()).param("certs", valid.certificates())
						.param("description", valid.description()).param("verified", valid.verified())
						.param("active", valid.active()).param("sort", valid.sortOrder()).param("version", version)
						.param("now", ts(now())).param("id", id).update();
				return row(id);
			}
			catch (DuplicateKeyException e) {
				throw conflictSlug();
			}
		});
	}

	PasswordWebsite updateStatus(UUID id, PasswordWebsiteStatusUpdate in) {
		if (in.active() == null) {
			throw PasswordVaultService.invalid("active", "REQUIRED", "active is required.");
		}
		return transactions.execute(status -> {
			if (row(id) == null || isDeleted(id)) {
				throw notFound();
			}
			long version = bumpCatalogVersion();
			jdbc.sql("""
					UPDATE password_website_catalog SET is_active = :active, catalog_version = :version, updated_at = :now
					WHERE id = :id
					""").param("active", in.active()).param("version", version).param("now", ts(now())).param("id", id)
					.update();
			return row(id);
		});
	}

	void delete(UUID id) {
		transactions.executeWithoutResult(status -> {
			if (row(id) == null || isDeleted(id)) {
				throw notFound();
			}
			long version = bumpCatalogVersion();
			jdbc.sql("""
					UPDATE password_website_catalog SET deleted_at = :now, is_active = FALSE,
					       catalog_version = :version, updated_at = :now
					WHERE id = :id
					""").param("now", ts(now())).param("version", version).param("id", id).update();
		});
	}

	// -------------------------------------------------------------------------------------------- validation and mapping

	private record ValidatedWebsite(String slug, String name, String canonicalUrl, String[] domains, String category,
			String iconUrl, String[] packages, String[] certificates, String description, boolean verified, boolean active,
			int sortOrder) {
	}

	private ValidatedWebsite validate(PasswordWebsiteUpsert in) {
		if (in == null || in.slug() == null || !SLUG.matcher(in.slug()).matches()) {
			throw invalidField("slug", "slug must be lowercase alphanumeric with hyphens.");
		}
		if (in.name() == null || in.name().isBlank() || in.name().length() > 100) {
			throw invalidField("name", "name must contain 1-100 characters.");
		}
		String canonical = normalizeHttpsUrl(in.canonicalUrl(), "canonicalUrl");
		String icon = in.iconUrl() == null || in.iconUrl().isBlank() ? null : normalizeHttpsUrl(in.iconUrl(), "iconUrl");
		String category = Category.validate(in.category(), false);
		String[] domains = validateDomains(in.domains());
		String canonicalHost = host(canonical);
		boolean canonicalCovered = false;
		for (String domain : domains) {
			if (canonicalHost.equals(domain) || canonicalHost.endsWith("." + domain)) {
				canonicalCovered = true;
				break;
			}
		}
		if (!canonicalCovered) {
			throw invalidField("domains", "the canonical URL host must be one of the validated domains or its subdomain.");
		}
		String[] packages = validatePackages(in.androidPackageNames());
		String[] certs = validateCertificates(in.signingCertificates());
		boolean verified = Boolean.TRUE.equals(in.isVerified());
		if (verified && packages.length > 0 && certs.length == 0) {
			throw invalidField("signingCertificates",
					"verified Android application associations require signing certificate fingerprints.");
		}
		if (in.description() != null && in.description().length() > 500) {
			throw invalidField("description", "description must be at most 500 characters.");
		}
		return new ValidatedWebsite(in.slug(), in.name().trim(), canonical, domains, category, icon, packages, certs,
				in.description() == null || in.description().isBlank() ? null : in.description().trim(), verified,
				in.isActive() == null || in.isActive(), in.sortOrder() == null ? 1000 : in.sortOrder());
	}

	private static String normalizeHttpsUrl(String value, String field) {
		if (value == null || value.isBlank() || value.length() > 500) {
			throw invalidField(field, field + " must be an HTTPS URL of at most 500 characters.");
		}
		URI uri;
		try {
			uri = new URI(value.trim());
		}
		catch (Exception e) {
			throw invalidField(field, field + " is not a valid URL.");
		}
		if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
				|| uri.getFragment() != null) {
			throw invalidField(field, field + " must be a plain HTTPS URL without credentials or fragments.");
		}
		String host = normalizeDomain(uri.getHost());
		String path = uri.getRawPath() == null || uri.getRawPath().isBlank() ? "" : uri.getRawPath();
		String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
		String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
		return "https://" + host + port + path + query;
	}

	private static String host(String url) {
		try {
			return new URI(url).getHost().toLowerCase(Locale.ROOT);
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static String[] validateDomains(List<String> input) {
		if (input == null || input.isEmpty() || input.size() > 20) {
			throw invalidField("domains", "between 1 and 20 validated domains are required.");
		}
		Set<String> out = new LinkedHashSet<>();
		for (String domain : input) {
			out.add(normalizeDomain(domain));
		}
		return out.toArray(String[]::new);
	}

	private static String normalizeDomain(String input) {
		if (input == null || input.isBlank()) {
			throw invalidField("domains", "domain values must not be blank.");
		}
		String value = input.trim().toLowerCase(Locale.ROOT);
		if (value.endsWith(".")) {
			value = value.substring(0, value.length() - 1);
		}
		try {
			value = IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
		}
		catch (IllegalArgumentException e) {
			throw invalidField("domains", "domain values must be valid DNS names.");
		}
		if (value.length() > 253 || value.contains("..") || value.startsWith(".") || value.endsWith(".")
				|| value.startsWith("-") || value.endsWith("-") || value.contains("*") || value.contains(":")) {
			throw invalidField("domains", "domain values must be valid DNS names.");
		}
		for (String label : value.split("\\.")) {
			if (label.isEmpty() || label.length() > 63 || !label.matches("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?")) {
				throw invalidField("domains", "domain values must be valid DNS names.");
			}
		}
		if (!value.contains(".")) {
			throw invalidField("domains", "domain values must contain a public DNS suffix.");
		}
		return value;
	}

	private static String[] validatePackages(List<String> input) {
		if (input == null) {
			return new String[0];
		}
		if (input.size() > 10) {
			throw invalidField("androidPackageNames", "at most 10 Android package names are supported.");
		}
		Set<String> out = new LinkedHashSet<>();
		for (String value : input) {
			if (value == null || !PACKAGE_NAME.matcher(value).matches() || value.length() > 200) {
				throw invalidField("androidPackageNames", "Android package names must use valid reverse-domain syntax.");
			}
			out.add(value);
		}
		return out.toArray(String[]::new);
	}

	private static String[] validateCertificates(List<String> input) {
		if (input == null) {
			return new String[0];
		}
		if (input.size() > 20) {
			throw invalidField("signingCertificates", "at most 20 certificate fingerprints are supported.");
		}
		Set<String> out = new LinkedHashSet<>();
		for (String value : input) {
			String normalized = value == null ? "" : value.trim().replace(":", "").toUpperCase(Locale.ROOT);
			if (!normalized.matches("(?:[0-9A-F]{2}){32}") && !normalized.matches("(?:[0-9A-F]{2}){64}")) {
				throw invalidField("signingCertificates",
						"certificate fingerprints must be SHA-256 or SHA-512 hexadecimal digests.");
			}
			out.add(normalized);
		}
		return out.toArray(String[]::new);
	}

	private static final class Category {
		static String validate(String category, boolean nullable) {
			if (category == null) {
				if (nullable) {
					return null;
				}
				throw invalidField("category", "category is required.");
			}
			if (!CATEGORIES.contains(category)) {
				throw invalidField("category", "category is not supported.");
			}
			return category;
		}
	}

	private long bumpCatalogVersion() {
		return jdbc.sql("""
				UPDATE password_website_catalog_state SET version = version + 1, updated_at = :now
				WHERE singleton RETURNING version
				""").param("now", ts(now())).query(Long.class).single();
	}

	private PasswordWebsitePage page(List<PasswordWebsite> rows, int limit, int offset) {
		boolean more = rows.size() > limit;
		if (more) {
			rows = rows.subList(0, limit);
		}
		String next = more ? Base64.getUrlEncoder().withoutPadding()
				.encodeToString(("p:" + (offset + limit)).getBytes(StandardCharsets.US_ASCII)) : null;
		return new PasswordWebsitePage(List.copyOf(rows), next, catalogVersion().catalogVersion());
	}

	private static int cursor(String encoded) {
		if (encoded == null || encoded.isBlank()) {
			return 0;
		}
		try {
			String decoded = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.US_ASCII);
			if (!decoded.startsWith("p:")) {
				throw new IllegalArgumentException();
			}
			int offset = Integer.parseInt(decoded.substring(2));
			if (offset < 0 || offset > 1_000_000) {
				throw new IllegalArgumentException();
			}
			return offset;
		}
		catch (Exception e) {
			throw PasswordVaultService.invalid("cursor", "INVALID", "cursor is not a valid opaque pagination cursor.");
		}
	}

	private static int limit(Integer requested) {
		int limit = requested == null ? 50 : requested;
		if (limit < 1 || limit > 100) {
			throw PasswordVaultService.invalid("limit", "RANGE", "limit must be between 1 and 100.");
		}
		return limit;
	}

	private PasswordWebsite row(UUID id) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM password_website_catalog WHERE id = :id").param("id", id)
				.query(this::website).optional().orElse(null);
	}

	private boolean isDeleted(UUID id) {
		return jdbc.sql("SELECT deleted_at IS NOT NULL FROM password_website_catalog WHERE id = :id").param("id", id)
				.query(Boolean.class).optional().orElse(true);
	}

	private boolean deleted(UUID id) {
		return isDeleted(id);
	}

	private PasswordWebsite website(ResultSet rs, int n) throws SQLException {
		return new PasswordWebsite(rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name"),
				rs.getString("canonical_url"), List.of((String[]) rs.getArray("domains").getArray()), rs.getString("category"),
				rs.getString("icon_url"), List.of((String[]) rs.getArray("android_package_names").getArray()),
				List.of((String[]) rs.getArray("signing_certificates").getArray()), rs.getString("description"),
				rs.getBoolean("is_verified"), rs.getBoolean("is_active"), rs.getInt("sort_order"),
				rs.getLong("catalog_version"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
	}

	private static Timestamp ts(Instant instant) {
		return Timestamp.from(instant);
	}

	private Instant now() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private static ApiException invalidField(String field, String detail) {
		return PasswordVaultService.invalid(field, "INVALID", detail);
	}

	private static ApiException notFound() {
		return PasswordVaultService.notFound();
	}

	private static ApiException conflictSlug() {
		return new ApiException(ApiErrorCode.REVISION_CONFLICT, HttpStatus.CONFLICT,
				"A catalogue website with this slug already exists.");
	}
}
