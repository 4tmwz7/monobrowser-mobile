package com.voluene.monobrowser.browser

import android.net.Uri
import android.webkit.WebChromeClient

/**
 * Things only an Activity can do. WebViews live on the application context (they outlive the Activity),
 * so the Activity registers itself on the [TabManager] and requests are routed through this interface.
 */
interface ActivityHost {
    /** Shows the system file picker for `<input type=file>`; [onResult] gets null when cancelled. */
    fun pickFiles(params: WebChromeClient.FileChooserParams, onResult: (Array<Uri>?) -> Unit)

    /** Requests Android runtime permissions; [onResult] maps each permission to granted/denied. */
    fun requestPermissions(permissions: List<String>, onResult: (Map<String, Boolean>) -> Unit)

    /** System "open document" picker (Storage Access Framework); [onResult] gets null when cancelled. */
    fun openDocument(mimeTypes: Array<String>, onResult: (Uri?) -> Unit)

    /**
     * System "open document" picker allowing several files at once; [onResult] gets the picked Uris (empty when cancelled).
     * Hosts without a multi-select picker fall back to a single file.
     */
    fun openDocuments(mimeTypes: Array<String>, onResult: (List<Uri>) -> Unit) =
        openDocument(mimeTypes) { uri -> onResult(listOfNotNull(uri)) }

    /** System photo picker (no storage permission needed); [onResult] gets the picked image's Uri or null when cancelled. */
    fun pickImage(onResult: (Uri?) -> Unit)

    /** System "create document" picker; [onResult] gets the new document's Uri or null when cancelled. */
    fun createDocument(suggestedName: String, mimeType: String, onResult: (Uri?) -> Unit)

    /**
     * Copies the window area [source] (window coordinates) into [target] (scaled to its size), asynchronously from the
     * GPU (PixelCopy): nothing is redrawn on the main thread. [onResult] runs on the main thread, false on failure.
     */
    fun copyFromScreen(source: android.graphics.Rect, target: android.graphics.Bitmap, onResult: (Boolean) -> Unit)

    /** Shrinks the app into a floating window showing the playing video; false when not possible. */
    fun enterPictureInPicture(): Boolean = false

    /** Leaves the app (menu Exit, Back out of the last page): runs "Clear data on exit" and closes the window. */
    fun exitApp() {}

    /**
     * Asks for the device's biometrics or screen lock (PIN, pattern, password) to unlock private tabs; [onResult] gets
     * true when the user proved it is them, or when the device has no screen lock at all (nothing to check against).
     */
    fun authenticate(title: String, onResult: (Boolean) -> Unit) = onResult(true)

    /** Opens the system's screen lock (security) settings. */
    fun openScreenLockSettings() {}

    /**
     * A drag with `content:` items (files from another app) was dropped on a page: asks for the read permission the drag
     * carries, which lasts until the Activity is destroyed or the next drop (see [DropIntake.needsPermissions]).
     */
    fun requestDropPermissions(event: android.view.DragEvent) {}
}
