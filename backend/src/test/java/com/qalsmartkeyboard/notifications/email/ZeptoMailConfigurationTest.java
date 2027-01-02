package com.qalsmartkeyboard.notifications.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;

import com.qalsmartkeyboard.notifications.EmailCodeSender;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

/** ADR 0033: {@code provider=zeptomail} is selectable (also under production profiles) and fails closed. */
class ZeptoMailConfigurationTest {

	static final String TOKEN = "zepto-config-token-do-not-log-4Rt2";

	final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(EmailConfiguration.class)
			.withBean(HttpSecurity.class,
					() -> org.mockito.Mockito.mock(HttpSecurity.class, org.mockito.Mockito.RETURNS_SELF))
			.withPropertyValues("qal.notifications.email.provider=zeptomail");

	@Test
	void startupFailsClearlyWithoutTokenOrFromAddress() {
		runner.withPropertyValues("qal.notifications.email.zeptomail.from-address=noreply@mail.example.org")
				.run(c -> assertThat(c.getStartupFailure()).rootCause().isInstanceOf(IllegalStateException.class)
						.hasMessageContaining("ZEKEY_ZEPTOMAIL_TOKEN"));
		runner.withPropertyValues("qal.notifications.email.zeptomail.token=   ",
				"qal.notifications.email.zeptomail.from-address=noreply@mail.example.org")
				.run(c -> assertThat(c.getStartupFailure()).rootCause().hasMessageContaining("ZEKEY_ZEPTOMAIL_TOKEN"));
		runner.withPropertyValues("qal.notifications.email.zeptomail.token=" + TOKEN)
				.run(c -> assertThat(c.getStartupFailure()).rootCause().isInstanceOf(IllegalStateException.class)
						.hasMessageContaining("ZEKEY_EMAIL_FROM_ADDRESS").message().doesNotContain(TOKEN));
		runner.run(c -> assertThat(c).hasFailed());
	}

	@Test
	void aMalformedFromAddressOrBaseUrlStopsStartup() {
		runner.withPropertyValues("qal.notifications.email.zeptomail.token=" + TOKEN,
				"qal.notifications.email.zeptomail.from-address=not-an-address")
				.run(c -> assertThat(c.getStartupFailure()).rootCause().hasMessageContaining("ZEKEY_EMAIL_FROM_ADDRESS"));
		runner.withPropertyValues("qal.notifications.email.zeptomail.token=" + TOKEN,
				"qal.notifications.email.zeptomail.from-address=noreply@mail.example.org",
				"qal.notifications.email.zeptomail.base-url=ftp://api.zeptomail.com")
				.run(c -> assertThat(c.getStartupFailure()).rootCause().hasMessageContaining("ZEKEY_ZEPTOMAIL_BASE_URL"));
	}

	@Test
	void startsUnderProductionProfilesWithDefaultsAndNeverLeaksTheToken() {
		for (String profile : new String[] { "prod", "production", "staging" }) {
			try (CapturedLogs logs = new CapturedLogs()) {
				runner.withPropertyValues("qal.notifications.email.zeptomail.token=" + TOKEN,
						"qal.notifications.email.zeptomail.from-address=noreply@mail.example.org")
						.withInitializer(c -> c.getEnvironment().setActiveProfiles(profile)).run(context -> {
							assertThat(context).as(profile).hasNotFailed();
							EmailCodeSender sender = context.getBean(EmailCodeSender.class);
							assertThat(sender.available()).isTrue();
							EmailSender provider = ((TemplatedEmailCodeSender) sender).provider();
							assertThat(provider).isInstanceOf(ZeptoMailEmailSender.class);
							assertThat(provider.id()).isEqualTo("zeptomail");
							assertThat(provider.toString()).doesNotContain(TOKEN)
									.contains("baseUrl=https://api.zeptomail.com").contains("fromName=Zekey")
									.contains("connectTimeout=PT2S").contains("readTimeout=PT10S");
							assertThat(context.getBean(EmailProperties.class).toString()).doesNotContain(TOKEN);
						});
				assertThat(logs.texts()).noneMatch(t -> t.contains(TOKEN));
			}
		}
	}

	@Test
	void regionNameAndTimeoutsAreConfigurable() {
		runner.withPropertyValues("qal.notifications.email.zeptomail.token=" + TOKEN,
				"qal.notifications.email.zeptomail.from-address=noreply@mail.example.org",
				"qal.notifications.email.zeptomail.from-name=Other",
				"qal.notifications.email.zeptomail.base-url=https://api.zeptomail.eu",
				"qal.notifications.email.zeptomail.connect-timeout=1s",
				"qal.notifications.email.zeptomail.read-timeout=3s").run(c -> {
					assertThat(c).hasNotFailed();
					assertThat(c.getBean(EmailProperties.class).zeptomail().readTimeout())
							.isEqualTo(Duration.ofSeconds(3));
					assertThat(((TemplatedEmailCodeSender) c.getBean(EmailCodeSender.class)).provider().toString())
							.contains("https://api.zeptomail.eu").contains("fromName=Other")
							.contains("connectTimeout=PT1S");
				});
	}

	@Test
	void plainHttpIsRefusedUnderProductionProfilesButAllowedInDevelopment() {
		String[] props = { "qal.notifications.email.zeptomail.token=" + TOKEN,
				"qal.notifications.email.zeptomail.from-address=noreply@mail.example.org",
				"qal.notifications.email.zeptomail.base-url=http://localhost:8089" };
		runner.withPropertyValues(props).withInitializer(c -> c.getEnvironment().setActiveProfiles("prod"))
				.run(c -> assertThat(c.getStartupFailure()).rootCause().hasMessageContaining("https"));
		runner.withPropertyValues(props).run(c -> assertThat(c).hasNotFailed());
	}

	@Test
	void theMocksAreStillRefusedUnderProductionProfiles() {
		for (String mock : new String[] { "log", "capture" }) {
			new ApplicationContextRunner().withUserConfiguration(EmailConfiguration.class)
					.withPropertyValues("qal.notifications.email.provider=" + mock)
					.withInitializer(c -> c.getEnvironment().setActiveProfiles("prod"))
					.run(c -> assertThat(c).as(mock).hasFailed());
		}
	}
}
