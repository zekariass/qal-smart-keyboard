package com.qalsmartkeyboard.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/** The values {@link PublicPagesController} writes into the pages, and the contact address check. */
class PublicPagesControllerTest {

	@Test
	void theGracePeriodIsWrittenInDaysOrHours() {
		assertThat(PublicPagesController.duration(Duration.ofDays(14))).isEqualTo("14 days");
		assertThat(PublicPagesController.duration(Duration.ofDays(1))).isEqualTo("1 day");
		assertThat(PublicPagesController.duration(Duration.ofHours(36))).isEqualTo("36 hours");
		assertThat(PublicPagesController.duration(Duration.ofHours(1))).isEqualTo("1 hour");
		assertThat(PublicPagesController.duration(Duration.ZERO)).isEqualTo("1 hour");
	}

	@Test
	void theContactIsAMailLinkOrAPointerToTheStoreListing() {
		assertThat(PublicPagesController.contact("privacy@example.com"))
				.isEqualTo("<a href=\"mailto:privacy@example.com\">privacy@example.com</a>");
		assertThat(PublicPagesController.contact("")).contains("Google Play").doesNotContain("<");
	}

	@Test
	void onlyAPlainAddressIsAccepted() {
		assertThat(new PublicPagesProperties("  help@example.org ").contactEmail()).isEqualTo("help@example.org");
		assertThat(new PublicPagesProperties(null).contactEmail()).isEmpty();
		for (String bad : new String[] { "CHANGE_ME", "a@b", "x\"@example.com", "<x@example.com>", "a b@example.com",
				"x@example.com?subject=hi" }) {
			assertThatThrownBy(() -> new PublicPagesProperties(bad)).as(bad)
					.isInstanceOf(IllegalArgumentException.class);
		}
	}

	@Test
	void theShippedPagesLoadWithTheirPlaceholdersFilled() {
		// the constructor reads every file and refuses unknown placeholders
		new PublicPagesController(new PublicPagesProperties("privacy@example.com"),
				new DeletionProperties(Duration.ofDays(14), false, Duration.ofMinutes(5), 20, Duration.ofMinutes(1),
						Duration.ofHours(1)));
	}
}
