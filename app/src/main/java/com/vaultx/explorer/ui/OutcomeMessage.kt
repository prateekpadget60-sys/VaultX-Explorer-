package com.vaultx.explorer.ui

import android.content.Context
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FailureReason
import com.vaultx.explorer.core.Outcome

/** One or two sentences about how a job ended. Failures are always mentioned. */
fun outcomeMessage(context: Context, outcome: Outcome): String {
    fun plural(id: Int, count: Int) = context.resources.getQuantityString(id, count, count)
    fun message(doneId: Int, done: Int, failedId: Int, failed: Int, why: Int? = null) = listOfNotNull(
        if (done > 0) plural(doneId, done) + if (failed > 0) "." else "" else null,
        if (failed > 0) plural(failedId, failed) else null,
        if (failed > 0 && why != null) context.getString(why) else null,
    ).joinToString(" ").ifEmpty { context.getString(R.string.nothing_changed) }

    return when (outcome) {
        Outcome.Cancelled -> context.getString(R.string.cancelled)
        is Outcome.Transferred -> {
            val r = outcome.result
            val why = when (r.failed.firstOrNull()?.reason) {
                FailureReason.NO_SPACE -> R.string.why_space
                FailureReason.INTO_ITSELF -> R.string.why_itself
                FailureReason.MISSING -> R.string.why_missing
                FailureReason.NOT_REMOVED -> R.string.why_not_removed
                FailureReason.OTHER, null -> null
            }
            if (outcome.move) {
                message(R.plurals.done_move, r.done.size, R.plurals.failed_move, r.failed.size, why)
            } else {
                message(R.plurals.done_copy, r.done.size, R.plurals.failed_copy, r.failed.size, why)
            }
        }
        is Outcome.Trashed -> message(R.plurals.done_trash, outcome.entries.size, R.plurals.failed_trash, outcome.failed)
        is Outcome.Restored -> message(R.plurals.done_restore, outcome.files.size, R.plurals.failed_restore, outcome.failed)
        is Outcome.DeletedForever -> message(R.plurals.done_forever, outcome.count, R.plurals.failed_trash, outcome.failed)
    }
}
