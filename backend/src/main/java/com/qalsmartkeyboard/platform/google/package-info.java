/**
 * OAuth 2.0 access tokens for the server's own calls to Google APIs (Play Integrity in {@code identity}, Cloud KMS in
 * {@code platform.crypto}): {@link com.qalsmartkeyboard.platform.google.GoogleServiceAccountTokens} (a service-account
 * JSON key file, JWT-bearer grant) and {@link com.qalsmartkeyboard.platform.google.GoogleMetadataServerTokens} (the
 * Compute Engine / Cloud Run metadata server). Both cache the token with one refresh at a time and never log a key,
 * an assertion or a token.
 */
@NamedInterface("google")
package com.qalsmartkeyboard.platform.google;

import org.springframework.modulith.NamedInterface;
