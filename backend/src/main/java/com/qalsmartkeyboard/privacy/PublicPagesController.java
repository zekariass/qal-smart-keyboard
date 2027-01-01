package com.qalsmartkeyboard.privacy;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * The public web pages Google Play asks for, served by the server itself so no separate website is needed:
 a small home page at {@code /} (what the store listing's "Website" field and the OAuth consent screen point at),
 * {@code /privacy}, {@code /terms} and {@code /delete-account}, plus the two files they share
 * ({@code /assets/site.css}, {@code /assets/delete-account.js}). Anonymous and GET only
 * ({@code identity.security.ApiPaths.PUBLIC_PAGES}); nothing else of the server becomes public.
 *
 * <p>The files are in {@code src/main/resources/public-pages/}, read once at start. In the HTML files two placeholders are
 * replaced: <code>{{contact}}</code> by a mail link to {@code qal.public-pages.contact-email} (or a pointer to the store
 * listing when it is blank) and <code>{{deletionWindow}}</code> by the deletion grace period
 * ({@code qal.privacy.deletion.grace-period}, "14 days"). Any other <code>{{...}}</code> stops the start, so a typo
 * cannot reach users. HTML comments (the editing notes at the top of each file) are removed. The delete page signs in with the existing phone and e-mail endpoints and calls the existing
 * deletion-request operation from the same origin, so no CORS and no new endpoint are involved.
 *
 * <p>Every answer carries a strict Content-Security-Policy (only same-origin scripts, styles and calls; no inline code,
 * no framing, no form posts), {@code Referrer-Policy: no-referrer} and a short public cache lifetime. Spring Security
 * adds {@code X-Content-Type-Options}, {@code X-Frame-Options} and HSTS as on every response.
 */
@Controller
@EnableConfigurationProperties(PublicPagesProperties.class)
class PublicPagesController {

	static final String CONTENT_SECURITY_POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; "
			+ "img-src 'self'; connect-src 'self'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'";
	static final MediaType HTML = new MediaType("text", "html", StandardCharsets.UTF_8);
	static final MediaType CSS = new MediaType("text", "css", StandardCharsets.UTF_8);
	static final MediaType JAVASCRIPT = new MediaType("text", "javascript", StandardCharsets.UTF_8);
	private static final String FOLDER = "public-pages/";
	private static final Pattern COMMENT = Pattern.compile("<!--.*?-->\\R?", Pattern.DOTALL);
	private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z]+)\\s*}}");
	private static final CacheControl CACHE = CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic();

	private record Page(byte[] body, MediaType type) {
	}

	private final Page home;
	private final Page privacy;
	private final Page terms;
	private final Page deleteAccount;
	private final Page css;
	private final Page script;

	PublicPagesController(PublicPagesProperties properties, DeletionProperties deletion) {
		Map<String, String> values = Map.of("contact", contact(properties.contactEmail()), "deletionWindow",
				duration(deletion.gracePeriod()));
		this.home = html("index.html", values);
		this.privacy = html("privacy.html", values);
		this.terms = html("terms.html", values);
		this.deleteAccount = html("delete-account.html", values);
		this.css = new Page(read("site.css").getBytes(StandardCharsets.UTF_8), CSS);
		this.script = new Page(read("delete-account.js").getBytes(StandardCharsets.UTF_8), JAVASCRIPT);
	}

	@GetMapping("/")
	ResponseEntity<byte[]> home() {
		return serve(home);
	}

	@GetMapping("/privacy")
	ResponseEntity<byte[]> privacy() {
		return serve(privacy);
	}

	@GetMapping("/terms")
	ResponseEntity<byte[]> terms() {
		return serve(terms);
	}

	@GetMapping("/delete-account")
	ResponseEntity<byte[]> deleteAccount() {
		return serve(deleteAccount);
	}

	@GetMapping("/assets/site.css")
	ResponseEntity<byte[]> css() {
		return serve(css);
	}

	@GetMapping("/assets/delete-account.js")
	ResponseEntity<byte[]> script() {
		return serve(script);
	}

	private static ResponseEntity<byte[]> serve(Page page) {
		return ResponseEntity.ok().contentType(page.type()).cacheControl(CACHE)
				.header("Content-Security-Policy", CONTENT_SECURITY_POLICY).header("Referrer-Policy", "no-referrer")
				.header("Cross-Origin-Opener-Policy", "same-origin")
				.header("Cross-Origin-Resource-Policy", "same-origin")
				.header("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=()")
				.header("X-Content-Type-Options", "nosniff").body(page.body());
	}

	private static Page html(String name, Map<String, String> values) {
		// editing notes in comments are not sent (and their placeholders are not checked)
		String text = COMMENT.matcher(read(name)).replaceAll("");
		Matcher m = PLACEHOLDER.matcher(text);
		StringBuilder out = new StringBuilder(text.length() + 256);
		while (m.find()) {
			String value = values.get(m.group(1));
			if (value == null) {
				throw new IllegalStateException(
						"Unknown placeholder {{" + m.group(1) + "}} in " + FOLDER + name + " (known: contact, deletionWindow)");
			}
			m.appendReplacement(out, Matcher.quoteReplacement(value));
		}
		m.appendTail(out);
		return new Page(out.toString().getBytes(StandardCharsets.UTF_8), HTML);
	}

	private static String read(String name) {
		try (InputStream in = new ClassPathResource(FOLDER + name).getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new UncheckedIOException("Cannot read " + FOLDER + name, e);
		}
	}

	/** The address is validated by {@link PublicPagesProperties} (no characters that need escaping in HTML). */
	static String contact(String email) {
		return email.isEmpty() ? "the contact e-mail address on the Zekey page in Google Play"
				: "<a href=\"mailto:" + email + "\">" + email + "</a>";
	}

	/** "14 days", "1 day", "12 hours": the grace period as the pages say it. */
	static String duration(Duration d) {
		long days = d.toDays();
		if (days >= 1 && d.equals(Duration.ofDays(days))) {
			return days == 1 ? "1 day" : days + " days";
		}
		long hours = Math.max(1, d.toHours());
		return hours == 1 ? "1 hour" : hours + " hours";
	}
}
