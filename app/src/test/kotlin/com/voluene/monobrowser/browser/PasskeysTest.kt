package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class PasskeysTest {
    @Test fun supportedFromAndroid9WithAWebViewThatHasWebAuthn() {
        assertEquals(PasskeySupport.SUPPORTED, Passkeys.support(28, true))
        assertEquals(PasskeySupport.SUPPORTED, Passkeys.support(36, true))
    }

    @Test fun anOldWebViewIsSaidToNeedAnUpdate() {
        assertEquals(PasskeySupport.NEEDS_WEBVIEW_UPDATE, Passkeys.support(34, false))
    }

    @Test fun oldAndroidComesFirst() {
        // Updating the WebView would not help there.
        assertEquals(PasskeySupport.NEEDS_ANDROID_9, Passkeys.support(27, true))
        assertEquals(PasskeySupport.NEEDS_ANDROID_9, Passkeys.support(26, false))
    }
}
