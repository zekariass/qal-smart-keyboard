package com.qalsmartkeyboard.app.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.SaveInfo
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import androidx.annotation.RequiresApi
import com.qalsmartkeyboard.app.R
import java.util.concurrent.atomic.AtomicInteger

/** Which part of a save the current screen of a form is (P2). */
internal enum class SaveStep {
    /** Offer no save: not a login form, not an acceptable requester, or the platform cannot finish a save. */
    NONE,

    /** A login, sign-up or change-password form: the save prompt follows its submit. */
    LOGIN,

    /** The first screen of a username-first login: the prompt is postponed to the password screen. */
    USERNAME_FIRST,
}

/** The SaveInfo of a response and the client state that goes with it (ids only, never a value). */
@RequiresApi(Build.VERSION_CODES.O)
internal class SaveOffer(val saveInfo: SaveInfo, val clientState: Bundle)

/**
 * Decides when Zekey offers to save a login typed in another app or site (P2, D3, D4), and builds the framework pieces.
 *
 * A save is offered only on Android 9 and later (`SaveCallback.onSuccess(IntentSender)` does not exist before), only for
 * a requester that "Search Zekey" would also accept ([RequestOrigin.searchable]: an app whose certificate was read or an
 * https page of a verified browser, never Zekey itself, never an unverified browser), and only when the form is a login
 * the classifier recognised: a password or new-password field, or (Android 10 and later, where the prompt can be
 * postponed) the username screen of a username-first login. A lone
 * e-mail box, an OTP field or a search box never gets a prompt.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal object AutofillSaving {
    const val ACTION_SAVE = "com.qalsmartkeyboard.app.autofill.SAVE"
    const val ACTION_GENERATE = "com.qalsmartkeyboard.app.autofill.GENERATE"
    const val EXTRA_TOKEN = "com.qalsmartkeyboard.app.autofill.SAVE_TOKEN"
    const val STATE_STEP = "zekey.step"
    const val STATE_USERNAME_ID = "zekey.username"
    private const val STEP_USERNAME = "username"

    fun decide(form: AutofillForm, origin: RequestOrigin, ownPackage: String, sdk: Int = Build.VERSION.SDK_INT): SaveStep = when {
        sdk < Build.VERSION_CODES.P -> SaveStep.NONE
        !origin.searchable(ownPackage) || origin.linkTarget(ownPackage) == null -> SaveStep.NONE
        form.hasPasswordField -> SaveStep.LOGIN
        // FLAG_DELAY_SAVE exists from Android 10; on 9 the username page alone would prompt a save without a password.
        form.isUsernameOnly -> if (sdk >= Build.VERSION_CODES.Q) SaveStep.USERNAME_FIRST else SaveStep.NONE
        else -> SaveStep.NONE
    }

    /**
     * The SaveInfo for [form], or null for no prompt. [previousState] is the client state of the request, which on the
     * password screen of a username-first login names the username field of the earlier screen.
     */
    @android.annotation.SuppressLint("InlinedApi") // FLAG_DELAY_SAVE is only used when decide() says USERNAME_FIRST (API 29+)
    fun offer(context: Context, form: AutofillForm, origin: RequestOrigin, previousState: Bundle?): SaveOffer? {
        val state = Bundle()
        val info = when (decide(form, origin, context.packageName)) {
            SaveStep.NONE -> return null
            SaveStep.LOGIN -> {
                val required = (form.passwordIds + form.newPasswordIds).distinct()
                val builder = SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD or SaveInfo.SAVE_DATA_TYPE_USERNAME, required.toTypedArray())
                if (form.usernameIds.isNotEmpty()) builder.setOptionalIds(form.usernameIds.toTypedArray())
                // Carried on, so the next screen can still find the username typed on this one.
                usernameIdOf(previousState)?.let { state.putParcelable(STATE_USERNAME_ID, it) }
                builder.setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
                    .setDescription(context.getString(R.string.pm_save_prompt_description))
                    .build()
            }
            SaveStep.USERNAME_FIRST -> {
                state.putString(STATE_STEP, STEP_USERNAME)
                state.putParcelable(STATE_USERNAME_ID, form.usernameIds.first())
                SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_USERNAME, form.usernameIds.toTypedArray())
                    .setFlags(SaveInfo.FLAG_DELAY_SAVE)
                    .setDescription(context.getString(R.string.pm_save_prompt_description))
                    .build()
            }
        }
        return SaveOffer(info, state)
    }

    /** The earlier screen's username field named by a request's client state, or null. */
    @Suppress("DEPRECATION")
    fun usernameIdOf(state: Bundle?): AutofillId? = runCatching { state?.getParcelable<AutofillId>(STATE_USERNAME_ID) }.getOrNull()

    private val codes = AtomicInteger(0)

    /**
     * The intent the system starts once the person confirmed the system's save prompt. It carries one opaque token and no
     * value ([PendingSecretHandoff]). Its own request code, and CANCEL_CURRENT, so the token that is delivered is always
     * this one: a PendingIntent that matched an earlier one would keep the earlier extras.
     */
    fun saveIntent(context: Context, token: String): PendingIntent {
        val intent = Intent(context, AutofillSaveActivity::class.java).setAction(ACTION_SAVE).putExtra(EXTRA_TOKEN, token)
        return PendingIntent.getActivity(
            context, codes.incrementAndGet(), intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** "Suggest strong password" opens [AutofillSaveActivity] (dataset authentication); the platform adds the structure. */
    fun generatorIntent(context: Context, requestId: Int): PendingIntent =
        PendingIntent.getActivity(context, requestId, Intent(context, AutofillSaveActivity::class.java).setAction(ACTION_GENERATE),
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)

    /**
     * The dataset that asks for a generated password; it holds no value, the generator screen returns the real one.
     * [decorate] adds what the caller needs on top (an inline chip, ADR 0051).
     */
    @Suppress("DEPRECATION")
    fun generatorDataset(
        context: Context,
        form: AutofillForm,
        requester: String,
        requestId: Int,
        decorate: (Dataset.Builder) -> Unit = {},
    ): Dataset {
        val dataset = Dataset.Builder(
            AutofillResponses.presentation(context, context.getString(R.string.pm_suggest_password), context.getString(R.string.pm_suggest_password_subtitle, requester)),
        )
        form.newPasswordIds.forEach { dataset.setValue(it, null) }
        dataset.setAuthentication(generatorIntent(context, requestId).intentSender)
        decorate(dataset)
        return dataset.build()
    }

    /** The dataset that writes the generated [password] into every new-password field (the new and its confirmation). */
    @Suppress("DEPRECATION")
    fun generatedDataset(context: Context, form: AutofillForm, title: String, password: String): Dataset? {
        if (password.isEmpty() || form.newPasswordIds.isEmpty()) return null
        val dataset = Dataset.Builder(AutofillResponses.presentation(context, title, context.getString(R.string.pm_suggest_password)))
        form.newPasswordIds.forEach { dataset.setValue(it, AutofillValue.forText(password)) }
        return dataset.build()
    }
}
