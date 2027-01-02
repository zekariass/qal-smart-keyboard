import java.net.URI
import java.util.Properties
import java.util.UUID

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Deployment-specific values (A2.2) come from `local.properties` (never committed) or from -P Gradle
// properties; nothing secret is needed: the Google client id is public, but it differs per environment.
//   qal.apiBaseUrl                 API base URL (debug default http://10.0.2.2:8080, the emulator's host loopback)
//   qal.googleWebClientId          OAuth *web* client id the backend lists as an accepted audience (blank: Google sign-in hidden)
//   qal.playIntegrityProjectNumber Google Cloud project number linked to the Play Integrity API (0: real attestation unavailable)
//   qal.entitlementJwksFile        JWK Set (the format of /.well-known/jwks.json) of the entitlement-token public keys pinned in this build
//                                  (ADR 0013). Without it the set is empty: tokens never verify and no offline gate opens (fail closed).
//   qal.mockAttestation            true/false, debug builds only: use MockAttestationProvider (default true for debug)
//   qal.sentryDsn                  Sentry DSN for content-free crash reports (ADR 0024); also env ZEKEY_SENTRY_DSN_ANDROID.
//                                  Blank (the default: local, CI, tests): Sentry is never started and nothing is sent.
//   qal.revenuecatAndroidKey       RevenueCat **public** Android SDK key (`goog_...`, ADR 0047), play flavour only. Blank (the
//                                  default): store billing is hidden. A secret key (`sk_...`) fails the build.
//   qal.admobApplicationId         AdMob application id (default: Google's public test app id, debug builds only)
// Release signing, each from the property or the environment variable; nothing of it belongs in the repository:
//   qal.releaseStoreFile / ZEKEY_RELEASE_STORE_FILE            keystore path (resolved against android/)
//   qal.releaseStorePassword / ZEKEY_RELEASE_STORE_PASSWORD
//   qal.releaseKeyAlias / ZEKEY_RELEASE_KEY_ALIAS
//   qal.releaseKeyPassword / ZEKEY_RELEASE_KEY_PASSWORD
//   qal.unsignedRelease            true: the release artifact is deliberately left unsigned (signed by a later step)
// A release artifact is refused (task checkReleaseConfig) while any deployment value is missing or a placeholder.
// Release builds are shrunk and renamed by R8 (rules: proguard-rules.pro; mapping and Sentry upload: README.md).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
fun deployProp(name: String): String? = providers.gradleProperty(name).orNull ?: localProps.getProperty(name)
// The pinned entitlement keys (ADR 0013 D4.2): compiled in, never fetched. A path is resolved against android/.
val entitlementJwks: String = deployProp("qal.entitlementJwksFile")?.let { rootProject.file(it).readText() } ?: "{\"keys\":[]}"
// A DSN is not a secret (it only allows sending events), but it differs per environment and must stay out of git.
val sentryDsn: String = (deployProp("qal.sentryDsn") ?: providers.environmentVariable("ZEKEY_SENTRY_DSN_ANDROID").orNull).orEmpty().trim()
// ADR 0047: only a public SDK key may ship in the app; a secret API key would let anyone act on the RevenueCat project.
val testAdmobPublisher = "ca-app-pub-3940256099942544" // Google's public test ids
val admobApplicationId: String = deployProp("qal.admobApplicationId") ?: "$testAdmobPublisher~3347511713"
val revenuecatKey: String = deployProp("qal.revenuecatAndroidKey").orEmpty().trim().also { key ->
    if (key.startsWith("sk_") || key.startsWith("atk_")) {
        throw GradleException("qal.revenuecatAndroidKey must be the PUBLIC Android SDK key (goog_...), never a secret key")
    }
}
// Release signing (see the list above): all four values or none.
val releaseSigning: List<String> = listOf(
    "qal.releaseStoreFile" to "ZEKEY_RELEASE_STORE_FILE",
    "qal.releaseStorePassword" to "ZEKEY_RELEASE_STORE_PASSWORD",
    "qal.releaseKeyAlias" to "ZEKEY_RELEASE_KEY_ALIAS",
    "qal.releaseKeyPassword" to "ZEKEY_RELEASE_KEY_PASSWORD",
).map { (property, variable) -> (deployProp(property) ?: providers.environmentVariable(variable).orNull).orEmpty() }

/** Why this configuration must not produce a release artifact; empty when it may. Names settings, never their values. */
val releaseProblems: List<String> = buildList {
    val api = deployProp("qal.apiBaseUrl").orEmpty().trim()
    val host = runCatching { URI(api).host }.getOrNull().orEmpty().lowercase()
    if (!api.startsWith("https://") || host.isEmpty() || host == "localhost" || host == "10.0.2.2" || host == "127.0.0.1" || host.endsWith(".example")) {
        add("qal.apiBaseUrl must be the production https URL")
    }
    val keys = runCatching { (groovy.json.JsonSlurper().parseText(entitlementJwks) as Map<*, *>)["keys"] as List<*> }.getOrNull()
    if (keys.isNullOrEmpty()) add("qal.entitlementJwksFile must name a JWK Set with the entitlement public keys (premium never verifies without them)")
    if (!Regex("ca-app-pub-\\d{16}~\\d{10}").matches(admobApplicationId) || admobApplicationId.startsWith(testAdmobPublisher)) {
        add("qal.admobApplicationId must be the real AdMob application id")
    }
    val signingGiven = releaseSigning.count { it.isNotBlank() }
    when {
        signingGiven == 0 -> if (deployProp("qal.unsignedRelease") != "true") {
            add("release signing is not configured (qal.releaseStoreFile, ...StorePassword, ...KeyAlias, ...KeyPassword), or set qal.unsignedRelease=true")
        }
        signingGiven < releaseSigning.size -> add("release signing is incomplete: all four qal.release* values are needed")
        !rootProject.file(releaseSigning[0]).isFile -> add("qal.releaseStoreFile does not name a file")
    }
    Regex("""<string name="(\w+_url)"[^>]*>\s*https?://[^<]*\.example[/<]""").findAll(file("src/main/res/values/strings.xml").readText())
        .forEach { add("string ${it.groupValues[1]} still points to a placeholder .example address") }
}

abstract class CheckReleaseConfig : DefaultTask() {
    @get:Input abstract val problems: ListProperty<String>

    @TaskAction
    fun check() {
        val found = problems.get()
        if (found.isNotEmpty()) throw GradleException("This release build is misconfigured:\n" + found.joinToString("\n") { " - $it" })
    }
}

// Sentry matches a crash to its R8 mapping.txt by this id: fixed per flavour and versionCode, so raise versionCode
// for every release. It is in the manifest (io.sentry.proguard-uuid); checkReleaseConfig prints the upload command.
fun sentryProguardUuid(flavor: String, versionCode: Int?): String =
    UUID.nameUUIDFromBytes("com.zekeysmartkeyboard.app:$flavor:$versionCode".toByteArray()).toString()

val checkReleaseConfig = tasks.register<CheckReleaseConfig>("checkReleaseConfig") {
    problems.set(releaseProblems)
    val uploads = listOf("play", "direct").map { flavor ->
        "sentry-cli upload-proguard --uuid ${sentryProguardUuid(flavor, android.defaultConfig.versionCode)} " +
            "app/build/outputs/mapping/${flavor}Release/mapping.txt"
    }
    doLast { logger.lifecycle("After building, upload the mapping to Sentry (run in android/):\n " + uploads.joinToString("\n ")) }
}
// Every task that yields a release artifact depends on the check; it runs before the release build starts. Debug builds
// and unit tests are not affected.
tasks.matching { it.name.matches(Regex("(assemble|bundle|package|install)(Play|Direct)?Release(Bundle|UniversalApk)?")) }
    .configureEach { dependsOn(checkReleaseConfig) }
tasks.matching { it.name.matches(Regex("pre(Play|Direct)?ReleaseBuild")) }.configureEach { mustRunAfter(checkReleaseConfig) }

fun quoted(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.qalsmartkeyboard.app"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.zekeysmartkeyboard.app"
        minSdk = providers.gradleProperty("qal.minSdk").get().toInt()
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", quoted(deployProp("qal.googleWebClientId").orEmpty()))
        buildConfigField("String", "ENTITLEMENT_JWKS", quoted(entitlementJwks.replace(Regex("\\s+"), " ")))
        buildConfigField("String", "SENTRY_DSN", quoted(sentryDsn))
        buildConfigField("long", "PLAY_INTEGRITY_PROJECT_NUMBER", (deployProp("qal.playIntegrityProjectNumber")?.toLongOrNull() ?: 0L).toString() + "L")
        manifestPlaceholders["admobApplicationId"] = admobApplicationId
    }

    signingConfigs {
        if (releaseSigning.all { it.isNotBlank() }) {
            create("release") {
                storeFile = rootProject.file(releaseSigning[0])
                storePassword = releaseSigning[1]
                keyAlias = releaseSigning[2]
                keyPassword = releaseSigning[3]
            }
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("play") {
            dimension = "distribution"
            manifestPlaceholders["sentryProguardUuid"] = sentryProguardUuid(name, defaultConfig.versionCode)
            buildConfigField("String", "REVENUECAT_ANDROID_KEY", quoted(revenuecatKey))
        }
        create("direct") {
            dimension = "distribution"
            manifestPlaceholders["sentryProguardUuid"] = sentryProguardUuid(name, defaultConfig.versionCode)
            // No store SDK in the direct APK (the :billing-play module is play-only).
            buildConfigField("String", "REVENUECAT_ANDROID_KEY", quoted(""))
        }
    }

    // ABI splits: one APK per ABI (Play/CI) plus a universal APK for sideloading the `direct`
    // flavour. Keep this list in sync with qal.abis (gradle.properties).
    splits {
        abi {
            isEnable = true
            reset()
            include(*providers.gradleProperty("qal.abis").get().split(",").map { it.trim() }.toTypedArray())
            isUniversalApk = true
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", quoted(deployProp("qal.apiBaseUrl") ?: "http://10.0.2.2:8080"))
            buildConfigField("boolean", "MOCK_ATTESTATION", (deployProp("qal.mockAttestation")?.toBoolean() ?: true).toString())
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            // https only (TransportConfig refuses cleartext outside the local stack). The fallback only lets the variant
            // configure: checkReleaseConfig refuses to build an artifact with it.
            buildConfigField("String", "API_BASE_URL", quoted(deployProp("qal.apiBaseUrl") ?: "https://api.qalsmartkeyboard.example"))
            buildConfigField("boolean", "MOCK_ATTESTATION", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        // D28: java.time (the generated API client's OffsetDateTime) below API 26.
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true // Robolectric Compose test
    }
}

dependencies {
    implementation(project(":core-bindings"))
    implementation(project(":ime"))
    implementation(project(":data"))
    implementation(project(":api"))
    implementation(project(":packs-sync"))
    implementation(project(":sync"))
    implementation(project(":ai-client"))
    implementation(libs.androidx.work.runtime)
    implementation(libs.sentry.android.core) // ADR 0024; started only with a DSN and the user's consent switch on
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.google.id)
    implementation(libs.play.services.ads)
    implementation(libs.user.messaging.platform)
    "playImplementation"(libs.play.integrity)
    "playImplementation"(project(":billing-play"))
    "playImplementation"(libs.revenuecat.purchases.ui)
    "directImplementation"(project(":billing-direct"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.autofill) // InlineSuggestionUi: inline autofill chips in the keyboard (ADR 0051)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.savedstate)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose) // U3.1: one route model and back stack for the companion app
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.okio)
    testImplementation(libs.androidx.datastore.core.okio)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}