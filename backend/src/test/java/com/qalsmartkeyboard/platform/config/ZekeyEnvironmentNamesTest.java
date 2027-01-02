package com.qalsmartkeyboard.platform.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.UrlResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.util.StringUtils;

/** The server reads its settings from ZEKEY_ variables; an old QAL_ variable stops the start. */
class ZekeyEnvironmentNamesTest {

	/** An environment whose only variables are {@code variables}, with the post-processor applied. */
	private static StandardEnvironment environment(Map<String, Object> variables) {
		StandardEnvironment env = new StandardEnvironment();
		env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
				new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
						new HashMap<>(variables)));
		ZekeyEnvironmentNames.apply(env, variables);
		return env;
	}

	@Test
	void aZekeyVariableReachesASettingBoundByTheRelaxedRule() {
		StandardEnvironment env = environment(Map.of("ZEKEY_JWT_ISSUER", "https://api.example.test",
				"ZEKEY_TOOLS_FX_STALE_AFTER", "PT6H", "ZEKEY_AUTH_PHONE_ALLOWED_PREFIXES", "+251,+291"));
		Binder binder = Binder.get(env);
		assertThat(binder.bind("qal.jwt.issuer", String.class).get()).isEqualTo("https://api.example.test");
		assertThat(binder.bind("qal.tools.fx.stale-after", Duration.class).get()).isEqualTo(Duration.ofHours(6));
		assertThat(binder.bind("qal.auth.phone.allowed-prefixes", String[].class).get())
				.containsExactly("+251", "+291");
	}

	@Test
	void aPlaceholderReadsTheZekeyVariableByName() {
		StandardEnvironment env = environment(Map.of("ZEKEY_OPENAI_MODEL", "some-model"));
		assertThat(env.resolvePlaceholders("${ZEKEY_OPENAI_MODEL:}")).isEqualTo("some-model");
		assertThat(env.resolvePlaceholders("${ZEKEY_OPENAI_API_KEY:}")).isEmpty();
	}

	@Test
	void anOldQalVariableStopsTheStartNamingTheNewName() {
		assertThatThrownBy(() -> environment(Map.of("QAL_OPENAI_API_KEY", "k", "QAL_JWT_ISSUER", "i", "PATH", "/bin")))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("QAL_JWT_ISSUER to ZEKEY_JWT_ISSUER")
				.hasMessageContaining("QAL_OPENAI_API_KEY to ZEKEY_OPENAI_API_KEY");
	}

	@Test
	void withoutZekeyVariablesNothingIsAdded() {
		StandardEnvironment env = environment(Map.of("PATH", "/bin", "HOME", "/home/x"));
		assertThat(env.getPropertySources().contains(ZekeyEnvironmentNames.SOURCE_NAME)).isFalse();
	}

	@Test
	void theAliasesSitRightAfterTheSystemEnvironment() {
		StandardEnvironment env = environment(Map.of("ZEKEY_JWT_ISSUER", "x"));
		List<String> names = env.getPropertySources().stream().map(s -> s.getName()).toList();
		assertThat(names.indexOf(ZekeyEnvironmentNames.SOURCE_NAME))
				.isEqualTo(names.indexOf(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME) + 1);
	}

	@Test
	void itIsRegisteredForSpringBoot() throws Exception {
		// Read the registered names only: building every post-processor needs Spring Boot's own arguments.
		List<String> names = new ArrayList<>();
		for (URL url : Collections.list(getClass().getClassLoader().getResources("META-INF/spring.factories"))) {
			String value = PropertiesLoaderUtils.loadProperties(new UrlResource(url))
					.getProperty("org.springframework.boot.EnvironmentPostProcessor", "");
			names.addAll(StringUtils.commaDelimitedListToSet(value).stream().map(String::strip).toList());
		}
		assertThat(names).contains(ZekeyEnvironmentNames.class.getName());
	}
}
