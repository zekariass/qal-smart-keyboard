package com.qalsmartkeyboard.notifications.email;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code qal.notifications.email.*} (ADR 0033).
 *
 * @param provider which {@link EmailSender} delivers e-mail: {@code none} (default: no e-mail can be sent; flows that
 *                 need one answer 503 {@code EMAIL_NOT_CONFIGURED}), {@code zeptomail} (the real vendor), or
 *                 {@code log} / {@code capture} (development and tests only, refused under prod/production/staging)
 * @param log      settings of the {@code log} provider
 * @param zeptomail settings of the {@code zeptomail} provider ({@code qal.notifications.email.zeptomail.*})
 */
@ConfigurationProperties("qal.notifications.email")
record EmailProperties(@DefaultValue("none") String provider, @DefaultValue Log log,
		@DefaultValue ZeptoMail zeptomail) {

	/** @param includeMessage DEV ONLY: log the message body including the code */
	record Log(@DefaultValue("false") boolean includeMessage) {
	}

	/**
	 * @param token          ZeptoMail "Send Mail token" of the Mail Agent (env {@code ZEKEY_ZEPTOMAIL_TOKEN}); required
	 *                       when selected; redacted in toString. The part after {@code Zoho-enczapikey}; a pasted
	 *                       {@code Zoho-enczapikey } prefix is tolerated.
	 * @param fromAddress    sender address on a domain verified in ZeptoMail (env {@code ZEKEY_EMAIL_FROM_ADDRESS});
	 *                       required when selected
	 * @param fromName       sender display name
	 * @param baseUrl        regional API origin (env {@code ZEKEY_ZEPTOMAIL_BASE_URL}): {@code https://api.zeptomail.com}
	 *                       (US), {@code .eu}, {@code .in}, {@code .com.au}, {@code .jp}, {@code .sa}, {@code .ca},
	 *                       {@code .com.cn}; must match the data center of the Mail Agent. https under
	 *                       production-like profiles.
	 * @param connectTimeout connect timeout
	 * @param readTimeout    response timeout
	 */
	record ZeptoMail(String token, String fromAddress, @DefaultValue("Zekey") String fromName,
			@DefaultValue("https://api.zeptomail.com") URI baseUrl, @DefaultValue("2s") Duration connectTimeout,
			@DefaultValue("10s") Duration readTimeout) {

		@Override
		public String toString() {
			return "ZeptoMail[token=" + (token == null || token.isBlank() ? "<unset>" : "<redacted>")
					+ ", fromAddress=" + EmailMask.mask(fromAddress) + ", fromName=" + fromName + ", baseUrl="
					+ baseUrl + ", connectTimeout=" + connectTimeout + ", readTimeout=" + readTimeout + "]";
		}
	}
}
