package com.vaultx.explorer.ui

import android.content.Context
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FailureReason
import com.vaultx.explorer.core.Outcome
import com.vaultx.explorer.core.ZipProblem
import com.vaultx.explorer.core.remote.RemoteProblem
import com.vaultx.explorer.ui.remote.message

/** One or two sentences about how a job ended. Failures are always mentioned. */
fun outcomeMessage(context: Context, outcome: Outcome): String {
    fun plural(id: Int, count: Int) = context.resources.getQuantityString(id, count, count)
    fun message(doneId: Int, done: Int, failedId: Int, failed: Int, why: Int? = null) = listOfNotNull(
        if (done > 0) plural(doneId, done) + if (failed > 0) "." else "" else null,
        if (failed > 0) plural(failedId, failed) else null,
        if (failed > 0 && why != null) context.getString(why) else null,
    ).joinToString(" ").ifEmpty { context.getString(R.string.nothing_changed) }

    fun remoteMessage(doneId: Int, done: Int, failedId: Int, failed: Int, problem: RemoteProblem?) =
        message(doneId, done, failedId, failed, problem?.takeIf { it != RemoteProblem.OTHER }?.message)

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
        is Outcome.Compressed -> context.getString(R.string.done_compress, outcome.zip.name)
        is Outcome.Extracted -> context.getString(R.string.done_extract, outcome.result.name)
        is Outcome.ZipFailed -> context.getString(
            when (outcome.problem) {
                ZipProblem.WRONG_PASSWORD -> R.string.zip_wrong_password
                ZipProblem.NO_SPACE -> R.string.why_space
                ZipProblem.OTHER -> if (outcome.extracting) R.string.failed_extract else R.string.failed_compress
            },
        )
        is Outcome.AddedToVault -> message(
            R.plurals.done_vault_add, outcome.count, R.plurals.failed_move, outcome.failed, R.string.why_space.takeIf { outcome.noSpace },
        )
        is Outcome.TakenOutOfVault -> {
            // Says where the files are, because the vault does not show it.
            val place = outcome.files.map { it.parentFile?.name }.distinct().singleOrNull()
            message(R.plurals.done_move, outcome.files.size, R.plurals.failed_move, outcome.failed, R.string.why_space.takeIf { outcome.noSpace }) +
                if (place != null && outcome.failed == 0) ". " + context.getString(R.string.vault_back_in, place) else ""
        }
        is Outcome.Downloaded -> remoteMessage(R.plurals.done_copy, outcome.files.size, R.plurals.failed_copy, outcome.failed, outcome.problem)
        is Outcome.Uploaded -> remoteMessage(
            if (outcome.move) R.plurals.done_move else R.plurals.done_copy, outcome.count,
            if (outcome.move) R.plurals.failed_move else R.plurals.failed_copy, outcome.failed, outcome.problem,
        ) + if (outcome.kept > 0) " " + context.getString(R.string.why_not_removed) else ""
        is Outcome.RemoteDeleted -> remoteMessage(
            if (outcome.toBin) R.plurals.done_cloud_bin else R.plurals.done_forever, outcome.count,
            R.plurals.failed_trash, outcome.failed, outcome.problem,
        )
        is Outcome.ReadyToOpen -> ""
        is Outcome.Archived -> {
            val run = outcome.run
            when {
                run.stored.isEmpty() && run.failed == 0 -> context.getString(if (run.stopped) R.string.cancelled else R.string.archive_none_old)
                else -> message(R.plurals.done_archive, run.stored.size, R.plurals.failed_archive, run.failed, R.string.why_space.takeIf { run.noSpace })
            }
        }
        is Outcome.DeletedForever -> message(R.plurals.done_forever, outcome.count, R.plurals.failed_trash, outcome.failed)
    }
}
