package com.qalsmartkeyboard.app.monetization

import android.app.Activity
import android.content.Context
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform

/** What the app needs from Google's consent SDK (UMP); a port so the rules and the screens run on the JVM. */
interface ConsentPort {
    fun requestUpdate(onDone: (updated: Boolean) -> Unit)
    fun showFormIfRequired(onDone: () -> Unit)
    fun canRequestAds(): Boolean
    fun privacyOptionsRequired(): Boolean
    fun showPrivacyOptionsForm(onDone: (shown: Boolean) -> Unit)
}

class UmpConsentPort(private val activity: Activity) : ConsentPort {
    private val info get() = UserMessagingPlatform.getConsentInformation(activity)

    override fun requestUpdate(onDone: (Boolean) -> Unit) =
        info.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), { onDone(true) }, { onDone(false) })

    override fun showFormIfRequired(onDone: () -> Unit) = UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { onDone() }

    override fun canRequestAds() = info.canRequestAds()

    override fun privacyOptionsRequired() =
        info.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    override fun showPrivacyOptionsForm(onDone: (Boolean) -> Unit) =
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { error -> onDone(error == null) }
}

/** Whether this install ever asked the consent SDK. Until then there is no choice to change and it is not contacted. */
object AdConsentMarker {
    private const val PREFS = "ad_consent"
    private const val ASKED = "asked"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isMarked(context: Context): Boolean = prefs(context).getBoolean(ASKED, false)

    fun mark(context: Context) = prefs(context).edit().putBoolean(ASKED, true).apply()
}

object AdConsent {
    /**
     * Before an ad: refreshes the consent state and shows the form when one is required. When the refresh fails, what
     * the SDK kept from an earlier session still decides.
     */
    fun gather(port: ConsentPort, onAsked: () -> Unit, done: (canRequestAds: Boolean) -> Unit) {
        onAsked()
        port.requestUpdate { updated ->
            if (updated) port.showFormIfRequired { done(port.canRequestAds()) } else done(port.canRequestAds())
        }
    }

    /** Whether the privacy screens must offer a way to change or withdraw the choice (Google's UMP policy). */
    fun privacyOptions(port: ConsentPort, asked: Boolean, done: (required: Boolean) -> Unit) {
        if (!asked) done(false) else port.requestUpdate { done(port.privacyOptionsRequired()) }
    }
}
