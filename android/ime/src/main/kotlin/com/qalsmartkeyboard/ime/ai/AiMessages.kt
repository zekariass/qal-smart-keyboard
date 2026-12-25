package com.qalsmartkeyboard.ime.ai

import android.content.Context
import com.qalsmartkeyboard.ime.R
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

/** The user-facing wording of the AI tools, the result panel and the AI panels (UI language resources), in one place. */
object AiMessages {
    fun failure(c: Context, f: AiFailure): String = when (f) {
        AiFailure.Offline -> c.getString(R.string.ai_err_offline)
        AiFailure.Timeout -> c.getString(R.string.ai_err_timeout)
        AiFailure.Unreachable -> c.getString(R.string.ai_err_unreachable)
        is AiFailure.Busy -> f.waitSeconds().let { w -> if (w > 0) c.getString(R.string.ai_err_busy_wait, w) else c.getString(R.string.ai_err_busy) }
        is AiFailure.QuotaExceeded -> {
            val reset = f.resetAtMs?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) }
            val base = if (reset != null) c.getString(R.string.ai_err_quota_reset, reset) else c.getString(R.string.ai_err_quota)
            when {
                f.canUpgrade && f.canBuyCredits -> base + " " + c.getString(R.string.ai_err_quota_upgrade_or_credits)
                f.canUpgrade -> base + " " + c.getString(R.string.ai_err_quota_upgrade)
                f.canBuyCredits -> base + " " + c.getString(R.string.ai_err_quota_credits)
                else -> base
            }
        }
        is AiFailure.RateLimited -> f.waitSeconds().let { w -> if (w > 0) c.getString(R.string.ai_err_rate_limited_wait, w) else c.getString(R.string.ai_err_rate_limited) }
        AiFailure.NotEntitled -> c.getString(R.string.ai_err_not_entitled)
        AiFailure.OnDeviceOnly -> c.getString(R.string.ai_err_on_device_only)
        is AiFailure.ConsentRequired -> c.getString(R.string.ai_err_consent)
        AiFailure.GuardrailFailed -> c.getString(R.string.ai_err_guardrail)
        AiFailure.ContentRejected -> c.getString(R.string.ai_err_content_rejected)
        AiFailure.LanguageUnsupported -> c.getString(R.string.ai_err_language)
        AiFailure.SignInRequired -> c.getString(R.string.ai_err_sign_in)
        AiFailure.AccountBlocked -> c.getString(R.string.ai_err_account)
        AiFailure.UpdateRequired -> c.getString(R.string.ai_err_update)
        AiFailure.ServiceUnavailable -> c.getString(R.string.ai_err_unavailable)
        AiFailure.Other -> c.getString(R.string.ai_err_other)
        AiFailure.NothingToProcess -> c.getString(R.string.ai_err_nothing)
        AiFailure.TooLong -> c.getString(R.string.ai_err_too_long, NumberFormat.getIntegerInstance().format(AiTextTarget.MAX_CHARS))
        AiFailure.SameLanguage -> c.getString(R.string.ai_err_same_language)
        AiFailure.DestinationGone -> c.getString(R.string.ai_err_destination_gone)
        AiFailure.ResultExpired -> c.getString(R.string.ai_err_result_expired)
        is AiFailure.InputTooLong -> c.getString(R.string.ai_err_input_too_long, fieldName(c, f.field))
        is AiFailure.Invalid -> when {
            f.field == "outputLanguage" -> c.getString(R.string.ai_err_invalid_output)
            f.field in NAMED_FIELDS -> c.getString(R.string.ai_err_invalid_field, fieldName(c, f.field))
            else -> c.getString(R.string.ai_err_invalid)
        }
    }

    /** Request fields a validation error can name in the user's words (the rest read "Check the inputs"). */
    private val NAMED_FIELDS = setOf("instructions", "originalEmail", "draft", "senderName", "recipient.name", "recipient", "text", "sourceLanguage", "destinationLanguage")

    /** The name of a request field the server named in an error ("The e-mail you received"). */
    fun fieldName(c: Context, field: String?): String = c.getString(
        when (field) {
            "instructions" -> R.string.ai_field_name_instructions
            "originalEmail" -> R.string.ai_field_name_original
            "draft" -> R.string.ai_field_name_draft
            "senderName", "recipient.name", "recipient" -> R.string.ai_field_name_name
            "sourceLanguage", "destinationLanguage" -> R.string.ai_field_name_language
            else -> R.string.ai_field_name_text
        },
    )

    fun link(c: Context, l: AiLink): String = c.getString(
        when (l) {
            AiLink.SIGN_IN -> R.string.ai_link_sign_in
            AiLink.AI_SETTINGS, AiLink.SETTINGS, AiLink.LANGUAGES, AiLink.THEMES, AiLink.TRANSLATION, AiLink.PASSWORD_MANAGER -> R.string.ai_link_settings
            AiLink.UPGRADE -> R.string.ai_link_upgrade
            AiLink.BUY_CREDITS -> R.string.ai_link_buy_credits
            AiLink.EARN_CREDITS -> R.string.ai_link_earn_credits
            AiLink.UPDATE_APP -> R.string.ai_link_update
            AiLink.EMAIL_WRITER -> R.string.ai_email_open_full
        },
    )

    /** A language's name, or "Same as text" for null. */
    fun language(c: Context, code: String?): String = if (code == null) c.getString(R.string.ai_same_as_text) else AiLanguages.name(code)

    fun action(c: Context, a: AiAssistAction): String = c.getString(
        when (a) {
            AiAssistAction.TRANSLATE -> R.string.ai_action_translate
            AiAssistAction.EXPLAIN -> R.string.ai_action_explain
            AiAssistAction.GRAMMAR -> R.string.ai_action_grammar
            AiAssistAction.REWRITE -> R.string.ai_action_rewrite
            AiAssistAction.PROFESSIONAL -> R.string.ai_action_professional
            AiAssistAction.SIMPLIFY -> R.string.ai_action_simplify
            AiAssistAction.REPLY -> R.string.ai_action_reply
            AiAssistAction.SUMMARIZE -> R.string.ai_action_summarize
            AiAssistAction.FORMAT -> R.string.ai_action_format
        },
    )

    /** The Run button: the action and where its result goes ("Translate to English", "Explain in Amharic"). */
    fun run(c: Context, a: AiAssistAction, output: String?): String {
        val lang = output?.let(AiLanguages::name)
        val fallback = AiLanguages.name("en") // never reached for these actions (their output defaults to a language), but never a literal
        return when (a) {
            AiAssistAction.TRANSLATE -> c.getString(R.string.ai_run_translate, lang ?: fallback)
            AiAssistAction.EXPLAIN -> c.getString(R.string.ai_run_explain, lang ?: fallback)
            AiAssistAction.GRAMMAR -> c.getString(R.string.ai_run_grammar)
            AiAssistAction.REWRITE -> if (lang == null) c.getString(R.string.ai_run_rewrite) else c.getString(R.string.ai_run_rewrite_in, lang)
            AiAssistAction.PROFESSIONAL -> if (lang == null) c.getString(R.string.ai_run_professional) else c.getString(R.string.ai_run_professional_in, lang)
            AiAssistAction.SIMPLIFY -> if (lang == null) c.getString(R.string.ai_run_simplify) else c.getString(R.string.ai_run_simplify_in, lang)
            AiAssistAction.REPLY -> c.getString(R.string.ai_run_reply, lang ?: fallback)
            AiAssistAction.SUMMARIZE -> c.getString(R.string.ai_run_summarize, lang ?: fallback)
            AiAssistAction.FORMAT -> if (lang == null) c.getString(R.string.ai_run_format) else c.getString(R.string.ai_run_format_in, lang)
        }
    }

    /** The working line ("Translating to English…"). */
    fun working(c: Context, a: AiAssistAction, output: String?): String {
        val lang = output?.let(AiLanguages::name)
        return when (a) {
            AiAssistAction.TRANSLATE -> c.getString(R.string.ai_working_translate, lang ?: AiLanguages.name("en"))
            AiAssistAction.EXPLAIN -> c.getString(R.string.ai_working_explain)
            AiAssistAction.GRAMMAR -> c.getString(R.string.ai_working_grammar)
            AiAssistAction.REWRITE, AiAssistAction.PROFESSIONAL, AiAssistAction.SIMPLIFY -> c.getString(R.string.ai_working_rewrite)
            AiAssistAction.REPLY -> c.getString(R.string.ai_working_reply)
            AiAssistAction.SUMMARIZE -> c.getString(R.string.ai_working_summarize)
            AiAssistAction.FORMAT -> c.getString(R.string.ai_working_format)
        }
    }

    /** Long-form actions get longer server budgets (ADR 0027 §6): say so while waiting. */
    fun waitHint(c: Context, kind: AiTaskKind): String? = when (kind) {
        AiTaskKind.EXPLAIN, AiTaskKind.SUMMARIZE, AiTaskKind.REPLY -> c.getString(R.string.ai_wait_long, 20)
        AiTaskKind.EMAIL -> c.getString(R.string.ai_wait_long, 30)
        else -> null
    }

    fun tone(c: Context, t: AiEmailTone): String = c.getString(
        when (t) {
            AiEmailTone.PROFESSIONAL -> R.string.ai_email_tone_professional
            AiEmailTone.FORMAL -> R.string.ai_email_tone_formal
            AiEmailTone.FRIENDLY -> R.string.ai_email_tone_friendly
            AiEmailTone.CASUAL -> R.string.ai_email_tone_casual
            AiEmailTone.POLITE -> R.string.ai_email_tone_polite
            AiEmailTone.PERSUASIVE -> R.string.ai_email_tone_persuasive
            AiEmailTone.APOLOGETIC -> R.string.ai_email_tone_apologetic
            AiEmailTone.CONCISE -> R.string.ai_email_tone_concise
        },
    )

    /** The short explanation of a tone (the tooltip under the tone chips). */
    fun toneHint(c: Context, t: AiEmailTone): String = c.getString(
        when (t) {
            AiEmailTone.PROFESSIONAL -> R.string.ai_email_tone_professional_hint
            AiEmailTone.FORMAL -> R.string.ai_email_tone_formal_hint
            AiEmailTone.FRIENDLY -> R.string.ai_email_tone_friendly_hint
            AiEmailTone.CASUAL -> R.string.ai_email_tone_casual_hint
            AiEmailTone.POLITE -> R.string.ai_email_tone_polite_hint
            AiEmailTone.PERSUASIVE -> R.string.ai_email_tone_persuasive_hint
            AiEmailTone.APOLOGETIC -> R.string.ai_email_tone_apologetic_hint
            AiEmailTone.CONCISE -> R.string.ai_email_tone_concise_hint
        },
    )

    fun length(c: Context, l: AiLength): String = c.getString(
        when (l) {
            AiLength.SHORT -> R.string.ai_length_short
            AiLength.MEDIUM -> R.string.ai_length_medium
            AiLength.LONG -> R.string.ai_length_long
        },
    )

    fun mode(c: Context, m: AiEmailMode): String = c.getString(
        when (m) {
            AiEmailMode.NEW -> R.string.ai_email_mode_new
            AiEmailMode.REPLY -> R.string.ai_email_mode_reply
            AiEmailMode.IMPROVE -> R.string.ai_email_mode_improve
        },
    )

    /** The document kind the Write panel produces (ADR 0048). */
    fun documentType(c: Context, t: AiDocumentType): String = c.getString(
        when (t) {
            AiDocumentType.EMAIL -> R.string.ai_doctype_email
            AiDocumentType.JOB_APPLICATION -> R.string.ai_doctype_job_application
            AiDocumentType.CV -> R.string.ai_doctype_cv
            AiDocumentType.COVER_LETTER -> R.string.ai_doctype_cover_letter
            AiDocumentType.BUSINESS_MESSAGE -> R.string.ai_doctype_business
        },
    )

    /** The shape FORMAT restructures the text into. */
    fun format(c: Context, f: AiFormat): String = c.getString(
        when (f) {
            AiFormat.BULLETS -> R.string.ai_format_bullets
            AiFormat.NUMBERED_LIST -> R.string.ai_format_numbered
            AiFormat.PARAGRAPHS -> R.string.ai_format_paragraphs
            AiFormat.REPORT -> R.string.ai_format_report
            AiFormat.MEETING_NOTES -> R.string.ai_format_meeting_notes
        },
    )

    /** The preset stance of the suggested replies (null is "varied" and has no chip). */
    fun intent(c: Context, i: AiReplyIntent): String = c.getString(
        when (i) {
            AiReplyIntent.AGREE -> R.string.ai_intent_agree
            AiReplyIntent.DISAGREE_POLITELY -> R.string.ai_intent_disagree
            AiReplyIntent.ASK_CLARIFICATION -> R.string.ai_intent_clarify
            AiReplyIntent.ACCEPT_INVITATION -> R.string.ai_intent_accept
            AiReplyIntent.DECLINE_POLITELY -> R.string.ai_intent_decline
            AiReplyIntent.THANK_SENDER -> R.string.ai_intent_thank
        },
    )

    fun problem(c: Context, p: AiEmailProblem): String = c.getString(
        when (p) {
            AiEmailProblem.MISSING_INSTRUCTIONS -> R.string.ai_email_problem_instructions
            AiEmailProblem.MISSING_ORIGINAL -> R.string.ai_email_problem_original
            AiEmailProblem.MISSING_DRAFT -> R.string.ai_email_problem_draft
            AiEmailProblem.INSTRUCTIONS_TOO_LONG -> R.string.ai_email_problem_instructions_long
            AiEmailProblem.ORIGINAL_TOO_LONG -> R.string.ai_email_problem_original_long
            AiEmailProblem.DRAFT_TOO_LONG -> R.string.ai_email_problem_draft_long
            AiEmailProblem.NAME_TOO_LONG -> R.string.ai_email_problem_name_long
        },
    )

    fun notice(c: Context, n: AiNotice): String? = when (n) {
        AiNotice.NONE -> null
        AiNotice.COPIED -> c.getString(R.string.ai_copied)
        AiNotice.COPY_FAILED -> c.getString(R.string.ai_copy_failed)
        AiNotice.CLIPBOARD_EMPTY -> c.getString(R.string.ai_clipboard_empty)
        AiNotice.INSERT_FAILED -> c.getString(R.string.ai_apply_failed)
        AiNotice.REPLACE_REFUSED -> c.getString(R.string.ai_replace_refused)
        AiNotice.FIELD_EMPTY -> c.getString(R.string.chat_field_empty)
    }

    /** A tile's short label in the AI tools grid (ADR 0041): at most two lines in every UI language. */
    fun tool(c: Context, t: AiTool): String = when (t) {
        AiTool.TRANSLATE -> c.getString(R.string.ai_translate)
        AiTool.GRAMMAR -> action(c, AiAssistAction.GRAMMAR)
        AiTool.REWRITE -> action(c, AiAssistAction.REWRITE)
        AiTool.SIMPLIFY -> action(c, AiAssistAction.SIMPLIFY)
        AiTool.REPLY -> action(c, AiAssistAction.REPLY)
        AiTool.EXPLAIN -> action(c, AiAssistAction.EXPLAIN)
        AiTool.SUMMARIZE -> action(c, AiAssistAction.SUMMARIZE)
        AiTool.FORMAT -> action(c, AiAssistAction.FORMAT)
        AiTool.SHORTEN -> c.getString(R.string.ai_tool_shorten)
        AiTool.EXPAND -> c.getString(R.string.ai_tool_expand)
        AiTool.CLARIFY -> c.getString(R.string.ai_tool_clarify)
        AiTool.EMAIL -> c.getString(R.string.tool_email)
        AiTool.CHAT -> c.getString(R.string.tool_ask_ai)
        else -> tone(c, t.tone!!)
    }

    /** A tile's TalkBack name: the label; a tone says it rewrites ("Rewrite, tone: Friendly"). */
    fun toolDescription(c: Context, t: AiTool): String = when {
        t.tone != null -> c.getString(R.string.ai_tile_tone_description, tool(c, t))
        else -> tool(c, t)
    }

    /** The name of a rewrite tone ("Friendly"). */
    fun tone(c: Context, t: AiTone): String = c.getString(
        when (t) {
            AiTone.FRIENDLY -> R.string.ai_tone_friendly
            AiTone.POLITE -> R.string.ai_tone_polite
            AiTone.PROFESSIONAL -> R.string.ai_tone_professional
            AiTone.CONCISE -> R.string.ai_tone_concise
            AiTone.APOLOGETIC -> R.string.ai_tone_apologetic
            AiTone.HONORIFIC -> R.string.ai_tone_honorific
            AiTone.ROMANTIC -> R.string.ai_tone_romantic
            AiTone.CONFIDENT -> R.string.ai_tone_confident
            AiTone.FUNNY -> R.string.ai_tone_funny
            AiTone.PERSUASIVE -> R.string.ai_tone_persuasive
        },
    )

    /** The remaining allowance ("3 of 10 left this month"), or "" when the plan state does not say. */
    /** The tools grid's allowance line: "Translate: 12 left today", with "AI credits: 120" after it when the balance is known and above 0. */
    fun gridNotice(c: Context, a: AiAvailability): String? {
        val allowance = quota(c, a.quota[AiTaskKind.TRANSLATE]).takeIf { it.isNotEmpty() }
            ?.let { c.getString(R.string.ai_grid_quota, c.getString(R.string.ai_translate), it) }
        val credits = a.creditBalance?.takeIf { it > 0 }?.let { c.getString(R.string.ai_grid_credits, it) }
        return listOfNotNull(allowance, credits).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** The chat panel's allowance line: "12 left today", with "AI credits: 120" after it when the balance is known and above 0. */
    fun chatNotice(c: Context, a: AiAvailability): String? {
        val allowance = quota(c, a.quota[AiTaskKind.CHAT]).takeIf { it.isNotEmpty() }
        val credits = a.creditBalance?.takeIf { it > 0 }?.let { c.getString(R.string.ai_grid_credits, it) }
        return listOfNotNull(allowance, credits).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** The chat's reply language: a name, or "Same as I write" for null. */
    fun chatLanguage(c: Context, code: String?): String = if (code == null) c.getString(R.string.chat_language_same) else AiLanguages.name(code)

    /** A quick starter's chip label. */
    fun starter(c: Context, s: ChatStarter): String = c.getString(
        when (s) {
            ChatStarter.WRITE -> R.string.chat_starter_write
            ChatStarter.EXPLAIN_WORD -> R.string.chat_starter_explain
            ChatStarter.IMPROVE -> R.string.chat_starter_improve
            ChatStarter.BRAINSTORM -> R.string.chat_starter_brainstorm
        },
    )

    /** What a quick starter puts in the input (the user finishes it). */
    fun starterPrefill(c: Context, s: ChatStarter): String = c.getString(
        when (s) {
            ChatStarter.WRITE -> R.string.chat_prefill_write
            ChatStarter.EXPLAIN_WORD -> R.string.chat_prefill_explain
            ChatStarter.IMPROVE -> R.string.chat_prefill_improve
            ChatStarter.BRAINSTORM -> R.string.chat_prefill_brainstorm
        },
    )

    fun quota(c: Context, q: AiQuotaHint?): String {
        val left = q?.remaining ?: return ""
        val limit = q.limit
        // a zero limit is a plan that grants nothing (credit-only guests, pay-per-use features): "0 of 0 left"
        // reads as unusable when the credits beside it are the real quota — say nothing, the credits line carries it
        if (limit == 0) return ""
        val period = when (q.period) {
            AiPeriod.DAILY -> R.string.ai_period_daily
            AiPeriod.WEEKLY -> R.string.ai_period_weekly
            AiPeriod.MONTHLY -> R.string.ai_period_monthly
            AiPeriod.YEARLY -> R.string.ai_period_yearly
            AiPeriod.NONE -> null
        }?.let { c.getString(it) }
        val base = if (limit != null) c.getString(R.string.ai_quota_of, left, limit) else c.getString(R.string.ai_quota_left, left)
        return if (period != null) "$base $period" else base
    }

    /**
     * The Write panel's usage pill (U2.1: "18 left today"): the main daily allowance ([AiUsage.daily]), else the largest
     * allowance of another period; the credit balance after it when known and above 0. Null when nothing is known.
     */
    fun usage(c: Context, a: AiAvailability?): String? {
        val hint = AiUsage.daily(a) ?: a?.quota.orEmpty().values
            .filter { it.remaining != null && (it.limit ?: 0) > 0 }
            .maxByOrNull { it.limit!! }
        val allowance = hint?.let { q ->
            val left = c.getString(R.string.ai_quota_left, q.remaining!!.coerceAtLeast(0))
            periodName(c, q.period)?.let { "$left $it" } ?: left
        }
        val credits = a?.creditBalance?.takeIf { it > 0 }?.let { c.getString(R.string.ai_grid_credits, it) }
        return listOfNotNull(allowance, credits).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun periodName(c: Context, p: AiPeriod): String? = when (p) {
        AiPeriod.DAILY -> R.string.ai_period_daily
        AiPeriod.WEEKLY -> R.string.ai_period_weekly
        AiPeriod.MONTHLY -> R.string.ai_period_monthly
        AiPeriod.YEARLY -> R.string.ai_period_yearly
        AiPeriod.NONE -> null
    }?.let { c.getString(it) }

    /** The quick actions' working line, per action (U2.1 B: "Making it clearer…"). */
    fun workingQuick(c: Context, task: AiTask?): String = when (task) {
        is AiTask.Grammar -> c.getString(R.string.ai_working_grammar)
        is AiTask.Simplify -> c.getString(R.string.ai_working_simpler)
        is AiTask.Rewrite -> when {
            task.tone != null -> c.getString(R.string.ai_working_tone, tone(c, task.tone))
            task.mode == AiRewriteMode.SHORTEN -> c.getString(R.string.ai_working_shorter)
            task.mode == AiRewriteMode.EXPAND -> c.getString(R.string.ai_working_longer)
            task.mode == AiRewriteMode.CLARIFY -> c.getString(R.string.ai_working_clearer)
            task.mode == AiRewriteMode.SIMPLIFY -> c.getString(R.string.ai_working_simpler)
            else -> c.getString(R.string.ai_working_rewrite)
        }
        else -> c.getString(R.string.ai_working)
    }

    /** "1,234 / 5,000". */
    fun count(length: Int, limit: Int): String {
        val f = NumberFormat.getIntegerInstance()
        return "${f.format(length)} / ${f.format(limit)}"
    }
}
