package com.qalsmartkeyboard.monetization;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/** The admin console's "new theme" template is accepted as it is: creating a theme from it needs no manifest edit. */
class AdminThemeTemplateTest {

	@Test
	void theAdminConsoleTemplatePassesManifestValidation() throws Exception {
		String template = Files.readString(Path.of("..", "admin-web", "app", "empty-theme-manifest.json"));
		assertThatCode(() -> ThemeManifests.validate(JsonMapper.shared().readTree(template))).doesNotThrowAnyException();
	}
}
