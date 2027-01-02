package com.vaultx.explorer.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Environment
import android.system.ErrnoException
import android.system.Os
import androidx.core.content.edit
import com.vaultx.explorer.VaultXApp
import com.vaultx.explorer.core.Archive
import com.vaultx.explorer.core.ArchivePlan
import com.vaultx.explorer.core.ArchivedFile
import com.vaultx.explorer.core.DAY_MILLIS
import com.vaultx.explorer.core.FileItem
import com.vaultx.explorer.core.JobKind
import com.vaultx.explorer.core.OperationRunner
import com.vaultx.explorer.core.SOCIAL_APPS
import com.vaultx.explorer.core.keepMark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

data class LastArchiveRun(val at: Long, val count: Int)

/** The user's rules for the archive, and running them once a day. */
class AutoArchive(private val context: Context, private val runner: OperationRunner, volumeRoots: () -> List<File>) {
    private val prefs = context.getSharedPreferences("archive", Context.MODE_PRIVATE)
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    private val previews = File(context.cacheDir, PREVIEW_FOLDER)

    val files = Archive(volumeRoots, arrivedAt = ::arrivedAt)

    private val _plan = MutableStateFlow(readPlan())
    val plan: StateFlow<ArchivePlan> = _plan

    private val _lastRun = MutableStateFlow(readLastRun())
    val lastRun: StateFlow<LastArchiveRun?> = _lastRun

    /** Set when Android, not the user, ends a run early. Then the run still counts as due. */
    @Volatile private var interrupted = false

    fun setPlan(value: ArchivePlan) {
        val turned = value.on != _plan.value.on
        _plan.value = value
        prefs.edit {
            putBoolean("on", value.on)
            putStringSet("folders", value.folders.map { it.path }.toSet())
            putInt("days", value.days)
            putBoolean("compress", value.compress)
            putString("card", value.card?.path)
        }
        if (turned) if (value.on) schedule() else scheduler.cancel(JOB)
    }

    private fun readPlan() = ArchivePlan().let { standard ->
        ArchivePlan(
            prefs.getBoolean("on", standard.on),
            prefs.getStringSet("folders", null).orEmpty().map(::File).toSet(),
            prefs.getInt("days", standard.days),
            prefs.getBoolean("compress", standard.compress),
            prefs.getString("card", null)?.let(::File),
        )
    }

    private fun readLastRun() = prefs.getLong("ran_at", 0).takeIf { it > 0 }?.let { LastArchiveRun(it, prefs.getInt("ran_count", 0)) }

    private fun kept(): Set<String> = prefs.getStringSet("kept", null).orEmpty()

    /** Without the files the user took back out of the archive. */
    fun findOld(folder: File, days: Int, onVisit: () -> Unit): List<FileItem> = files.findOld(folder, days, kept(), onVisit)

    /** Folders on the phone where old files tend to pile up, if they exist. */
    fun suggestions(phone: File): List<File> =
        (COMMON_FOLDERS + SOCIAL_APPS.filter { it.id in CHAT_APPS }.flatMap { it.folders })
            .map { File(phone, it) }
            // Chat apps keep each kind of file in a folder of its own, next to folders they need to work.
            .flatMap { if (isChatFolder(it)) it.listFiles { f -> f.isDirectory && isChatFolder(File(f.name)) }.orEmpty().sorted() else listOf(it) }
            .filter { it.isDirectory && files.canArchive(it) }

    fun runNow(quiet: Boolean = false): Boolean {
        interrupted = false
        return runner.archive(files, _plan.value, kept(), quiet) { run ->
            if (!interrupted) {
                val last = LastArchiveRun(System.currentTimeMillis(), run.stored.size)
                _lastRun.value = last
                prefs.edit { putLong("ran_at", last.at).putInt("ran_count", last.count) }
            }
        }
    }

    /**
     * For each time the app opens. Some phones never run the daily job of an app they put to sleep, so this catches up.
     */
    fun catchUp() {
        if (!_plan.value.on) return
        if (scheduler.getPendingJob(JOB) == null) schedule()
        if (isDue(DAY_MILLIS)) runNow(quiet = true)
    }

    private fun isDue(after: Long): Boolean {
        val since = System.currentTimeMillis() - (_lastRun.value?.at ?: 0)
        return since >= after || since < 0
    }

    /** False if another file job is in the way and this should be tried again later. */
    internal fun runDaily(): Boolean =
        !_plan.value.on || !Environment.isExternalStorageManager() || !isDue(DAY_MILLIS / 2) || runNow(quiet = true)

    internal fun interrupt() {
        // Not a copy the user has started in the meantime.
        if (runner.running.value?.kind != JobKind.ARCHIVE) return
        interrupted = true
        runner.cancel()
    }

    internal suspend fun awaitEnd() { runner.running.first { it == null } }

    /** What the user takes back stays out of the archive from then on, or the next run would move it again. */
    fun restore(entries: List<ArchivedFile>): Boolean = runner.restoreArchived(files, entries) { back ->
        prefs.edit { putStringSet("kept", kept().filter(::isCurrent).toSet() + back.map(::keepMark)) }
    }

    /** Marks of files that have changed or gone since are of no use. A memory card that is out keeps its marks. */
    private fun isCurrent(mark: String): Boolean {
        val file = File(mark.substringAfter('|'))
        return if (file.exists()) keepMark(file) == mark else file.parentFile?.exists() != true
    }

    /** A readable copy of a compressed file, for another app to show. */
    fun preview(entry: ArchivedFile): File {
        previews.deleteRecursively()
        previews.mkdirs()
        return File(previews, entry.original.name).also { files.unpack(entry, it) }
    }

    private fun schedule() {
        scheduler.schedule(
            JobInfo.Builder(JOB, ComponentName(context, ArchiveJob::class.java))
                .setPeriodic(DAY_MILLIS)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build(),
        )
    }

    private companion object {
        val COMMON_FOLDERS = listOf(
            "Download", "Documents", "DCIM/Camera", "DCIM/Screenshots", "Pictures/Screenshots", "Movies", "Recordings",
        )
        val CHAT_APPS = setOf("whatsapp", "whatsapp_business", "telegram")
        const val JOB = 1
        /** Also named in res/xml/file_paths.xml. */
        const val PREVIEW_FOLDER = "archive"

        /** Copying or moving a file sets this time, even when the file keeps an old date. */
        fun arrivedAt(file: File): Long = try {
            Os.stat(file.path).st_ctim.tv_sec * 1000
        } catch (_: ErrnoException) {
            Long.MAX_VALUE
        }
    }
}

/** Chats show their files from here, and can't while a file is somewhere else. */
fun isChatFolder(folder: File) = folder.path.contains("WhatsApp") || folder.path.contains("Telegram")

/** The daily run. Android stops it after about ten minutes. Finished files stay archived, and the rest follow in the next run. */
class ArchiveJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val archive get() = (application as VaultXApp).container.archive

    override fun onStartJob(params: JobParameters): Boolean {
        (application as VaultXApp).container.openStorage()
        val started = archive.runDaily()
        if (!started) {
            jobFinished(params, true)
            return true
        }
        scope.launch {
            archive.awaitEnd()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        archive.interrupt()
        return true
    }
}
