package com.voluene.monobrowser.ui.notes

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.ActivityHost
import com.voluene.monobrowser.notes.ImportLimitException
import com.voluene.monobrowser.notes.ImportReader
import com.voluene.monobrowser.notes.NoteExport
import com.voluene.monobrowser.notes.NoteFormat
import com.voluene.monobrowser.notes.NotesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android side of note export / import: the file picker (SAF), writing the file, the toasts (PDF: [NotePrinter]). */
internal object NoteTransfer {
    private fun toast(context: Context, res: Int, vararg args: Any) =
        Toast.makeText(context, context.getString(res, *args), Toast.LENGTH_SHORT).show()

    /**
     * Exports and imports belong to the app, not to the screen that started them: leaving the notes must not leave an
     * empty file behind or swallow the result.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Saves one note in [format] to a file the user picks (PDF: the system print dialog, "Save as PDF"). */
    fun exportNote(context: Context, host: ActivityHost?, title: String, text: String, format: NoteFormat) {
        if (format == NoteFormat.PDF) {
            val app = context.applicationContext
            val jobName = title.ifBlank { context.getString(R.string.notes_untitled) }
            NotePrinter.print(context, jobName, NoteExport.toHtml(text, title)) { toast(app, R.string.notes_pdf_unavailable) }
            return
        }
        if (host == null) { toast(context, R.string.notes_export_failed); return }
        val name = NoteExport.baseName(title) + "." + format.extension
        val app = context.applicationContext
        host.createDocument(name, format.mime) { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    val content = when (format) {
                        NoteFormat.MARKDOWN -> text
                        NoteFormat.TEXT -> NoteExport.toPlainText(text)
                        else -> NoteExport.toHtml(text, title)
                    }
                    write(app, uri) { it.write(content.toByteArray(Charsets.UTF_8)) }
                }
                toast(app, if (ok) R.string.notes_export_done else R.string.notes_export_failed)
            }
        }
    }

    /** Every note as a `.md` file in one ZIP the user picks the place of. */
    fun exportAll(context: Context, host: ActivityHost?, repository: NotesRepository) {
        if (host == null) { toast(context, R.string.notes_export_failed); return }
        val app = context.applicationContext
        host.createDocument("monobrowser-notes.zip", "application/zip") { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                var count = 0
                val ok = withContext(Dispatchers.IO) {
                    val notes = repository.exportable()
                    write(app, uri) { out -> count = NoteExport.writeZip(out, notes) }
                }
                when {
                    !ok -> toast(app, R.string.notes_export_failed)
                    count == 0 -> toast(app, R.string.notes_export_all_empty)
                    else -> toast(app, R.string.notes_export_all_done, count)
                }
            }
        }
    }

    /**
     * Imports `.md` / `.txt` files and `.zip` archives of them (several at once) as new notes; identical notes are skipped.
     * Over the size limits of [ImportReader] nothing is imported.
     */
    fun import(context: Context, host: ActivityHost?, repository: NotesRepository) {
        if (host == null) { toast(context, R.string.notes_import_failed); return }
        val app = context.applicationContext
        host.openDocuments(arrayOf("text/markdown", "text/plain", "application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")) { uris ->
            if (uris.isEmpty()) return@openDocuments
            scope.launch {
                var unreadable = 0
                val plan = try {
                    withContext(Dispatchers.IO) {
                        val reader = ImportReader()
                        for (uri in uris) if (!readNotes(app, uri, reader)) unreadable++
                        val plan = NoteExport.planImport(reader.notes, repository.allTexts())
                        repository.importTexts(plan.texts)
                        unreadable += reader.skipped
                        plan
                    }
                } catch (_: ImportLimitException) {
                    toast(app, R.string.notes_import_too_big)
                    return@launch
                }
                val skipped = plan.skippedDuplicate + plan.skippedBlank + plan.skippedTooLong + unreadable
                if (plan.texts.isEmpty() && skipped == 0) { toast(app, R.string.notes_import_failed); return@launch }
                var message = app.getString(R.string.notes_import_done, plan.texts.size, skipped)
                if (plan.lossy > 0) message += "\n" + app.getString(R.string.notes_import_lossy, plan.lossy)
                Toast.makeText(app, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** False when the file could not be read (it then adds nothing). Going over a limit is thrown on. */
    private fun readNotes(context: Context, uri: Uri, reader: ImportReader): Boolean = try {
        val name = displayName(context, uri)
        val mime = context.contentResolver.getType(uri).orEmpty()
        val isZip = name.endsWith(".zip", true) || mime.contains("zip", true)
        context.contentResolver.openInputStream(uri)?.use { input ->
            if (isZip) reader.addZip(input) else reader.addFile(name.ifEmpty { "note" }, input)
        } != null
    } catch (e: ImportLimitException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private fun displayName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun write(context: Context, uri: Uri, block: (java.io.OutputStream) -> Unit): Boolean = runCatching {
        context.contentResolver.openOutputStream(uri, "wt")?.use(block) ?: error("no stream")
    }.isSuccess
}
