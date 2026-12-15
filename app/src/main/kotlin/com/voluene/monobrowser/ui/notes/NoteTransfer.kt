package com.voluene.monobrowser.ui.notes

import android.content.Context
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.OpenableColumns
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.ActivityHost
import com.voluene.monobrowser.notes.ImportedNote
import com.voluene.monobrowser.notes.NoteExport
import com.voluene.monobrowser.notes.NoteFormat
import com.voluene.monobrowser.notes.NotesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android side of note export / import: the file picker (SAF), writing the file, the PDF print job, and the toasts. */
internal object NoteTransfer {
    private fun toast(context: Context, res: Int, vararg args: Any) =
        Toast.makeText(context, context.getString(res, *args), Toast.LENGTH_SHORT).show()

    /** The WebView being loaded for printing: nothing else refers to it until the print job has its adapter. */
    private var printing: WebView? = null

    /** Saves one note in [format] to a file the user picks (PDF: the system print dialog, "Save as PDF"). */
    fun exportNote(context: Context, host: ActivityHost?, scope: CoroutineScope, title: String, text: String, format: NoteFormat) {
        if (format == NoteFormat.PDF) {
            if (!printPdf(context, title, text)) toast(context, R.string.notes_pdf_unavailable)
            return
        }
        if (host == null) { toast(context, R.string.notes_export_failed); return }
        val name = NoteExport.baseName(title) + "." + format.extension
        host.createDocument(name, format.mime) { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    val content = when (format) {
                        NoteFormat.MARKDOWN -> text
                        NoteFormat.TEXT -> NoteExport.toPlainText(text)
                        else -> NoteExport.toHtml(text, title)
                    }
                    write(context, uri) { it.write(content.toByteArray(Charsets.UTF_8)) }
                }
                toast(context, if (ok) R.string.notes_export_done else R.string.notes_export_failed)
            }
        }
    }

    /** Every note as a `.md` file in one ZIP the user picks the place of. */
    fun exportAll(context: Context, host: ActivityHost?, scope: CoroutineScope, repository: NotesRepository) {
        if (host == null) { toast(context, R.string.notes_export_failed); return }
        host.createDocument("monobrowser-notes.zip", "application/zip") { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                var count = 0
                val ok = withContext(Dispatchers.IO) {
                    val notes = repository.exportable()
                    write(context, uri) { out -> count = NoteExport.writeZip(out, notes) }
                }
                when {
                    !ok -> toast(context, R.string.notes_export_failed)
                    count == 0 -> toast(context, R.string.notes_export_all_empty)
                    else -> toast(context, R.string.notes_export_all_done, count)
                }
            }
        }
    }

    /** Imports `.md` / `.txt` files and `.zip` archives of them (several at once) as new notes; identical notes are skipped. */
    fun import(context: Context, host: ActivityHost?, scope: CoroutineScope, repository: NotesRepository) {
        if (host == null) { toast(context, R.string.notes_import_failed); return }
        host.openDocuments(arrayOf("text/markdown", "text/plain", "application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")) { uris ->
            if (uris.isEmpty()) return@openDocuments
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    val imported = ArrayList<ImportedNote>()
                    for (uri in uris) imported.addAll(readNotes(context, uri))
                    val plan = NoteExport.planImport(imported, repository.allTexts())
                    repository.importTexts(plan.texts)
                    plan
                }
                if (result.texts.isEmpty() && result.skippedDuplicate == 0) toast(context, R.string.notes_import_failed)
                else toast(context, R.string.notes_import_done, result.texts.size, result.skippedDuplicate + result.skippedBlank)
            }
        }
    }

    private fun readNotes(context: Context, uri: Uri): List<ImportedNote> = runCatching {
        val name = displayName(context, uri)
        val mime = context.contentResolver.getType(uri).orEmpty()
        val isZip = name.endsWith(".zip", true) || mime.contains("zip", true)
        context.contentResolver.openInputStream(uri)?.use { input ->
            if (isZip) NoteExport.readZip(input) else listOfNotNull(NoteExport.readSingle(name.ifEmpty { "note" }, input))
        }.orEmpty()
    }.getOrDefault(emptyList())

    private fun displayName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun write(context: Context, uri: Uri, block: (java.io.OutputStream) -> Unit): Boolean = runCatching {
        context.contentResolver.openOutputStream(uri, "wt")?.use(block) ?: error("no stream")
    }.isSuccess

    /**
     * The note as a print job of a throw-away WebView showing the exported HTML (same route as the browser's "Print"):
     * the system print dialog offers "Save as PDF". False when printing is unavailable.
     */
    private fun printPdf(context: Context, title: String, markdown: String): Boolean {
        val printManager = context.getSystemService(PrintManager::class.java) ?: return false
        val html = NoteExport.toHtml(markdown, title)
        val jobName = title.ifBlank { context.getString(R.string.notes_untitled) }
        return runCatching {
            val web = WebView(context)
            web.settings.javaScriptEnabled = false
            web.settings.blockNetworkLoads = true
            web.settings.allowFileAccess = false
            var printed = false
            printing = web
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    if (printed) return
                    printed = true
                    // The print adapter keeps the WebView alive until the job is done.
                    printManager.print(jobName, view.createPrintDocumentAdapter(jobName), PrintAttributes.Builder().build())
                    if (printing === view) printing = null
                }
            }
            web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        }.isSuccess
    }
}
