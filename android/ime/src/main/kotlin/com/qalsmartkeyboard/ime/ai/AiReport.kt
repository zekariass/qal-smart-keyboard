package com.qalsmartkeyboard.ime.ai

/** Why the user reports an AI answer (the "Report" action). */
enum class AiReportReason {
    /** Offensive or harmful. */
    OFFENSIVE,

    /** Wrong or misleading. */
    WRONG,

    OTHER,
}

/** Where the open report sheet is. */
enum class AiReportStage { CHOOSING, SENDING, SENT, FAILED }

/** The report sheet of one answer, named by its request. */
data class AiReportSheet(val requestId: String, val stage: AiReportStage)

/**
 * The state of the "Report" action of one AI surface, free of Views. The user opens the sheet on a result, picks a
 * reason and it is sent once through [AiActions.report]: nothing is queued; after a failure the user picks again.
 * Holds request ids only, never text. [isShown] says whether the answer of a request is still on screen: the sheet of an
 * answer that was replaced or dropped is neither drawn nor in the way of Back.
 */
class AiReporter(
    private val actions: AiActions,
    /** Runs a block on the UI thread. */
    private val post: (() -> Unit) -> Unit,
    private val onChanged: () -> Unit,
    private val isShown: (String) -> Boolean,
) {
    private var open: AiReportSheet? = null
    private val sending = HashSet<String>()
    private val reported = HashSet<String>()

    /** The sheet to draw, or null. */
    val sheet: AiReportSheet? get() = open?.takeIf { isShown(it.requestId) }

    /** The server took a report of this answer. */
    fun isReported(requestId: String?): Boolean = requestId != null && requestId in reported

    /** The "Report" tap. An answer already reported stays reported. */
    fun open(requestId: String) {
        if (requestId in reported) return
        open = AiReportSheet(requestId, if (requestId in sending) AiReportStage.SENDING else AiReportStage.CHOOSING)
        onChanged()
    }

    /** A reason was picked: the report is sent, once. */
    fun send(reason: AiReportReason) {
        val s = sheet ?: return
        if (s.stage == AiReportStage.SENDING || s.stage == AiReportStage.SENT) return
        val id = s.requestId
        sending += id
        open = AiReportSheet(id, AiReportStage.SENDING)
        onChanged()
        try {
            actions.report(id, reason) { ok -> post { done(id, ok) } }
        } catch (e: RuntimeException) {
            done(id, false) // an implementation that throws must not leave the sheet sending
        }
    }

    private fun done(id: String, ok: Boolean) {
        if (!sending.remove(id)) return
        if (ok) reported += id
        if (open?.requestId == id) open = AiReportSheet(id, if (ok) AiReportStage.SENT else AiReportStage.FAILED)
        onChanged()
    }

    /** Cancel, Close or Back: true when a shown sheet was closed. A report already on its way is not taken back. */
    fun dismiss(): Boolean {
        if (sheet == null) return false
        open = null
        onChanged()
        return true
    }
}
