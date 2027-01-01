package com.qalsmartkeyboard.privacy;

import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The public web pages ({@link PublicPagesController}).
 *
 * @param contactEmail the address the pages give for privacy questions and deletion help; put in place of
 *                     {@code {{contact}}}. Blank: the pages point to the contact address of the app's store listing
 *                     instead (a launch should set it).
 */
@ConfigurationProperties("qal.public-pages")
record PublicPagesProperties(@DefaultValue("") String contactEmail) {

	/** A plain address: no spaces, quotes or angle brackets (it is written into HTML and a mailto link). */
	private static final Pattern ADDRESS = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

	PublicPagesProperties {
		contactEmail = contactEmail == null ? "" : contactEmail.strip();
		if (!contactEmail.isEmpty() && !ADDRESS.matcher(contactEmail).matches()) {
			throw new IllegalArgumentException("qal.public-pages.contact-email must be a plain e-mail address");
		}
	}
}
