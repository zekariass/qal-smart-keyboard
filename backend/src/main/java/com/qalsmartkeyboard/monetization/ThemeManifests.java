package com.qalsmartkeyboard.monetization;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/** Validation of the non-executable remote theme format (schemaVersion 1). */
final class ThemeManifests {

	private static final Set<String> COLORS = Set.of("bgTop", "bgBottom", "key", "special", "pressed", "accent",
			"onAccent", "accentText", "keyText", "specialText", "hintText", "border", "shadow", "stripBg", "stripText",
			"stripDivider", "warn", "popupBg", "popupText", "popupBorder");
	private static final Set<String> NUMBERS = Set.of("borderWidthDp", "shadowDyDp", "cornerRadiusDp");

	private ThemeManifests() {
	}

	static void validate(JsonNode manifest) {
		if (manifest == null || !manifest.isObject()) {
			throw MonetizationErrors.invalid("manifest", "invalid", "Theme manifest must be an object");
		}
		if (manifest.path("schemaVersion").asInt(0) != 1) {
			throw MonetizationErrors.invalid("manifest.schemaVersion", "unsupported", "Only theme manifest schemaVersion 1 is supported");
		}
		JsonNode tokens = manifest.path("tokens");
		if (!tokens.isObject()) {
			throw MonetizationErrors.invalid("manifest.tokens", "required", "Theme tokens are required");
		}
		if (!tokens.path("isLight").isBoolean()) {
			throw MonetizationErrors.invalid("manifest.tokens.isLight", "required", "isLight must be boolean");
		}
		for (String key : COLORS) {
			String value = tokens.path(key).asText(null);
			if (value == null || !value.matches("[0-9A-Fa-f]{8}")) {
				throw MonetizationErrors.invalid("manifest.tokens." + key, "invalidColor", "Expected an ARGB hex string");
			}
		}
		for (String key : NUMBERS) {
			double value = tokens.path(key).asDouble(-1);
			if (value < 0 || value > 24) {
				throw MonetizationErrors.invalid("manifest.tokens." + key, "outOfRange", "Expected a dimension between 0 and 24dp");
			}
		}
		String bgTop = tokens.path("bgTop").asText();
		String stripBg = tokens.path("stripBg").asText();
		if (!bgTop.equalsIgnoreCase(stripBg)) {
			throw MonetizationErrors.invalid("manifest.tokens.stripBg", "mismatch", "stripBg must match bgTop");
		}
		// Critical text contrast. This is deliberately conservative and mirrors the keyboard's WCAG checks.
		contrast(tokens, "keyText", "key", 4.5, "key text");
		contrast(tokens, "specialText", "special", 4.5, "special-key text");
		contrast(tokens, "onAccent", "accent", 4.5, "accent text");
		contrast(tokens, "stripText", "stripBg", 4.5, "candidate text");
		contrast(tokens, "popupText", "popupBg", 4.5, "popup text");
		contrast(tokens, "hintText", "key", 3.0, "hint text");
	}

	private static void contrast(JsonNode t, String fg, String bg, double minimum, String label) {
		double ratio = contrast(parse(t.path(fg).asText()), parse(t.path(bg).asText()));
		if (ratio < minimum) {
			throw MonetizationErrors.invalid("manifest.tokens." + fg, "lowContrast",
					label + " contrast is below " + minimum + ":1");
		}
	}

	private static long parse(String argb) {
		return Long.parseLong(argb.toUpperCase(Locale.ROOT), 16);
	}

	private static double contrast(long fg, long bg) {
		double a = luminance(fg);
		double b = luminance(bg);
		return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
	}

	private static double luminance(long argb) {
		double r = channel((argb >> 16) & 0xff);
		double g = channel((argb >> 8) & 0xff);
		double b = channel(argb & 0xff);
		return 0.2126 * r + 0.7152 * g + 0.0722 * b;
	}

	private static double channel(long v) {
		double c = v / 255.0;
		return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
	}

	static Map<String, Object> safeMetadata(String action) {
		return Map.of("action", action);
	}
}
