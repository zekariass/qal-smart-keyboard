# Agent notes — KEYBOARD_APP

## Build environment (Windows machine)

- **JDK for backend Maven**: `JAVA_HOME` must point to a real JDK 25, e.g. `C:\Program Files\Java\jdk-25.0.5.1`. The machine default `JAVA_HOME` is broken (points to a nonexistent Amazon Corretto path). Verify with `java -version` first.
- Backend test command: `cd backend && JAVA_HOME='/c/Program Files/Java/jdk-25.0.5.1' ./mvnw -q -Dtest=PasswordManagerIT test`
- Android builds: `cd android && ./gradlew.bat :app:assemblePlayDebug` — full builds take 8-13 min on this machine; do not kill them prematurely. Daemon startup alone can show zero log output for several minutes under load.
- Never run heavy Gradle and Maven/Testcontainers builds concurrently here — the machine thrashes and Testcontainers' ryuk container then fails to start (`ContainerFetchException` / ryuk `ContainerLaunchException`), which is environmental, not a code failure.
- Android Gradle runs on Java 25 (`android/gradle/gradle-daemon-jvm.properties`). Any running Java 25 daemon is reused, including VS Code's, which runs on the Red Hat extension's bundled JRE: that JRE has no `jlink`, so `compile*JavaWithJavac` fails in `JdkImageTransform`. Fix once per machine: in VS Code set `java.import.gradle.java.home` to the full JDK 25 (workspace `.vscode/settings.json`). For a one-off command-line build: `./gradlew.bat --no-daemon ... -Dorg.gradle.java.installations.auto-detect=false "-Dorg.gradle.java.installations.paths=C:/Program Files/Java/jdk-25.0.5.1"`.
- If ryuk is flaky, run tests with `TESTCONTAINERS_RYUK_DISABLED=true` (remember to clean containers manually afterwards).

## Android device

- Test device connects over adb TLS as `adb-RFCWA13F9BZ-QyTWak._adb-tls-connect._tcp` — arm64-v8a, API 36.
- Package name (application id): `com.zekeysmartkeyboard.app` (no `.debug` suffix; was `com.qalsmartkeyboard.app` until 2027-01-02). The Kotlin namespace and code packages stay `com.qalsmartkeyboard.*`, so the main activity is `com.zekeysmartkeyboard.app/com.qalsmartkeyboard.app.MainActivity`.
- Install: `adb install -r android/app/build/outputs/apk/play/debug/app-play-arm64-v8a-debug.apk`
- The `Pixel_9` emulator is useful for clean x86_64 fresh-install tests (`app-play-x86_64-debug.apk`); `qal_ux_test` may already contain app state.

## Contract-first API generation

- Edit only `contracts/openapi.yaml` and `docs/Ethiopian_AI_Keyboard_OpenAPI_v2_0.yaml` (keep them aligned); never edit generated files.
- `android/api/build.gradle.kts` has a `normalizeContract` task that strips `const: true` and certain inline `oneOf` blocks the generator mishandles.
- YAML keys for HTTP status codes in responses must be quoted, `format: byte` is unsupported, and generated models use `@Contextual` UUID/date-time serializers.

## Android strings

- aapt2 fails with "Invalid unicode escape sequence" when a string resource contains a raw unescaped apostrophe — escape as `\'` in all `values*/strings.xml` files.
- Dev backend runs on port **8081** (configured in `backend/src/main/resources/application-dev.yaml` as `server.port: ${SERVER_PORT:8081}`); `infra/scripts/run-backend-dev.sh` starts it. Override with `SERVER_PORT` env var.

## Dev database operator activation

Migrations intentionally seed billing/monetisation controls OFF. After any dev-database reset, re-apply for store-billing testing:

```sql
UPDATE billing_market_channel_policies SET approval_status='APPROVED', purchase_ui_allowed=TRUE,
    reviewed_at=NOW(), reviewed_by_user_id='<any-dev-user-id>'
WHERE country_code='ZZ' AND client_platform='ANDROID' AND distribution_channel='GOOGLE_PLAY';
UPDATE payment_providers SET provider_status='ACTIVE', is_active=TRUE WHERE provider_code='REVENUECAT';
UPDATE billing_prices SET is_active=TRUE WHERE market_country_code='ZZ' AND renewal_model='STORE_MANAGED';
UPDATE external_product_mappings SET is_active=TRUE WHERE metadata->>'revenueCatProductId' IS NOT NULL;
```

(the approval check constraint requires reviewed_at + reviewed_by_user_id � four-eyes evidence by design).
Rewarded-ads test config (enable test ad unit profile, placements, switches) is similarly wiped by a reset.
