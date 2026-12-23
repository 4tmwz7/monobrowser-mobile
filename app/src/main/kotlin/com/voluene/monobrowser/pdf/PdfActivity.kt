package com.voluene.monobrowser.pdf

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.voluene.monobrowser.R
import com.voluene.monobrowser.download.DownloadRepository
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.ui.theme.MonoTheme
import com.voluene.monobrowser.util.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shows a downloaded PDF, on top of the browser. Not exported: only this app opens it, by the id of a download. The file is
 * drawn by [PdfService].
 */
class PdfActivity : ComponentActivity() {
    private lateinit var downloads: DownloadRepository
    private val client by lazy { PdfClient(applicationContext, onLost = { state = PdfState.Broken }) }
    private var state by mutableStateOf<PdfState>(PdfState.Loading)
    private var title by mutableStateOf("")
    private var opening: Job? = null
    private val id: Long get() = intent.getLongExtra(EXTRA_ID, 0L)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(LocaleHelper.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Until the list is read: like a private one.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        downloads = DownloadRepository(this)
        lifecycleScope.launch {
            val (item, private) = withContext(Dispatchers.IO) { downloads.item(id) to (id in downloads.privateIds()) }
            if (!private) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            title = item?.title.orEmpty()
        }
        // The browser below has read the settings long ago; this small file is read again rather than shared.
        val settings = runCatching { SettingsCodec.decode(File(filesDir, "settings.json").readText()) }.getOrNull() ?: AppSettings()
        setContent {
            MonoTheme(
                settings.themeId, settings.themeMode, settings.customTheme, settings.cornerRounding, settings.uiStyle, settings.appPalette, settings.blurStrength,
            ) {
                PdfScreen(
                    title, state, onPassword = ::open, onShare = ::share, onOpenElsewhere = ::openElsewhere, onClose = ::finish,
                )
            }
        }
        open(null)
    }

    private fun open(password: String?) {
        opening?.cancel()
        opening = lifecycleScope.launch {
            state = PdfState.Loading
            val result = client.open(password) { downloads.finishedFile(id)?.first?.let { contentResolver.openFileDescriptor(it, "r") } }
            state = when (result) {
                is PdfOpen.Ready -> PdfState.Ready(result.pages)
                PdfOpen.Locked -> PdfState.Locked(wrong = password != null)
                PdfOpen.Broken -> PdfState.Broken
            }
        }
    }

    private fun share() = send(R.string.download_open_failed) { downloads.shareIntent(id, getString(R.string.download_share)) }

    private fun openElsewhere() = send(R.string.download_open_failed) { downloads.openIntent(id) }

    private fun send(@StringRes failed: Int, intent: () -> Intent?) {
        lifecycleScope.launch {
            val made = withContext(Dispatchers.IO) { runCatching(intent).getOrNull() }
            if (made == null || runCatching { startActivity(made) }.isFailure) Toast.makeText(this@PdfActivity, failed, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        client.close()
    }

    companion object {
        private const val EXTRA_ID = "download_id"

        fun intent(context: Context, id: Long): Intent =
            Intent(context, PdfActivity::class.java).putExtra(EXTRA_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
