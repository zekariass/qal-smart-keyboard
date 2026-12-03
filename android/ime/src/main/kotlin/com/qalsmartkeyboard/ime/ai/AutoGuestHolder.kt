package com.qalsmartkeyboard.ime.ai

/**
 * Automatic guest-session creation for first-time AI use (ADR 0041). When a signed-out user opens
 * the AI tools grid, the keyboard silently creates a guest session so they can start immediately —
 * no "Try now" tap, no switching to the companion app. The `:ime` module has no network code, so
 * the companion app registers a factory in `Application.onCreate`; the service calls [create] on a
 * background thread. Without a registered factory (direct flavour, tests) the disabled provider
 * returns [isAvailable] = false and nothing is attempted.
 */
interface AutoGuestProvider {
    /** True when Play Integrity attestation is supported on this device/flavour. */
    val isAvailable: Boolean

    /**
     * Create a guest session. Returns true when a session is successfully established; false when
     * attestation, the network, or the server prevented it. Never throws.
     */
    suspend fun tryStart(): Boolean
}

/** Fallback: attestation unavailable or the app registered no factory. */
object DisabledAutoGuestProvider : AutoGuestProvider {
    override val isAvailable = false
    override suspend fun tryStart() = false
}

/**
 * Process-wide injection point (same pattern as [AiActionsHolder]). The companion app registers a
 * factory in `Application.onCreate`; the service calls [create] on a background thread. Without
 * one, [create] returns [DisabledAutoGuestProvider].
 */
object AutoGuestHolder {
    @Volatile var factory: (() -> AutoGuestProvider?)? = null

    @Volatile private var instance: AutoGuestProvider? = null

    /** The provider, built once; [DisabledAutoGuestProvider] when none was registered. Call off the main thread. */
    fun create(): AutoGuestProvider = instance ?: synchronized(this) {
        instance ?: (factory?.invoke() ?: DisabledAutoGuestProvider).also { instance = it }
    }

    internal fun resetForTest() {
        factory = null
        instance = null
    }
}
