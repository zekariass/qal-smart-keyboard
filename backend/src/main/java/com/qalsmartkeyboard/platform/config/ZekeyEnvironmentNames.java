package com.qalsmartkeyboard.platform.config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * Server settings are set through environment variables named {@code ZEKEY_...} (the old prefix {@code QAL_} was the
 * project's first name). The settings themselves keep their {@code qal.} names inside the server.
 *
 * <p>Most settings read their variable by name in {@code application.yaml} (<code>${ZEKEY_OPENAI_API_KEY:}</code>). The
 * others are bound by Spring's relaxed rule, which derives the variable's name from the setting's:
 * {@code qal.jwt.issuer} is read from {@code QAL_JWT_ISSUER}. So every {@code ZEKEY_X} variable is also shown under its
 * old name {@code QAL_X}, in a property source of its own right after the system environment; that keeps the relaxed
 * rule working without renaming the settings.
 *
 * <p>A variable still named {@code QAL_...} stops the start with the new name to use: an old name is never silently
 * ignored, and the two spellings never mix.
 *
 * <p>Registered in {@code META-INF/spring.factories}; runs before the configuration files are read.
 */
public final class ZekeyEnvironmentNames implements EnvironmentPostProcessor, Ordered {

	static final String PREFIX = "ZEKEY_";
	static final String OLD_PREFIX = "QAL_";

	/** Ends with {@code -systemEnvironment}, so Spring applies the relaxed environment-variable rule to it. */
	static final String SOURCE_NAME = "zekeyNames-" + StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;

	/** Before the configuration files are processed (that processor runs at HIGHEST_PRECEDENCE + 10). */
	private static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 5;

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		apply(environment, environment.getSystemEnvironment());
	}

	@Override
	public int getOrder() {
		return ORDER;
	}

	static void apply(ConfigurableEnvironment environment, Map<String, Object> variables) {
		List<String> old = variables.keySet().stream().filter(name -> name.startsWith(OLD_PREFIX)).sorted().toList();
		if (!old.isEmpty()) {
			throw new IllegalStateException("Server settings are now named " + PREFIX + "...; rename "
					+ old.stream().map(name -> name + " to " + PREFIX + name.substring(OLD_PREFIX.length()))
							.collect(Collectors.joining(", "))
					+ " in the environment (the env file on the server, or infra/scripts/.dev-secrets.env)");
		}
		Map<String, Object> aliases = new LinkedHashMap<>();
		variables.forEach((name, value) -> {
			if (name.startsWith(PREFIX)) {
				aliases.put(OLD_PREFIX + name.substring(PREFIX.length()), value);
			}
		});
		if (aliases.isEmpty()) {
			return;
		}
		SystemEnvironmentPropertySource source = new SystemEnvironmentPropertySource(SOURCE_NAME, aliases);
		MutablePropertySources sources = environment.getPropertySources();
		String system = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
		if (sources.contains(system)) {
			sources.addAfter(system, source);
		} else {
			sources.addLast(source);
		}
	}
}
