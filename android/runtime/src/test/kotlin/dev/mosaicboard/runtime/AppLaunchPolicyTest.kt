package dev.mosaicboard.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Pure (Android-free) policy for launching other apps from Wren. */
class AppLaunchPolicyTest {

    @Test
    fun packageNamesAreValidated() {
        assertEquals("com.android.settings", AppLaunchPolicy.validatePackage(" com.android.settings "))
        for (bad in listOf("", "settings", "com", "com.", ".com.example", "com..example", "com.exa mple", "com.example/Activity")) {
            try {
                AppLaunchPolicy.validatePackage(bad)
                fail("expected '$bad' to be rejected")
            } catch (err: MosaicException) {
                assertEquals(ErrorCodes.UI_API_ERROR, err.code)
                assertTrue(err.message.contains("not a valid Android package name"))
            }
        }
    }

    @Test
    fun openPackageBuildsALauncherIntent() {
        val spec = AppLaunchPolicy.openPackage("com.android.chrome")
        assertEquals(IntentSpec.Kind.MAIN, spec.kind)
        assertEquals("com.android.chrome", spec.packageName)
        assertNull(spec.uri)
    }

    @Test
    fun openIntentClassifiesUrisActionsAndIntentStrings() {
        val view = AppLaunchPolicy.openIntent("geo:35.6812,139.7671?q=Tokyo", "com.google.android.apps.maps")
        assertEquals(IntentSpec.Kind.VIEW, view.kind)
        assertEquals("geo:35.6812,139.7671?q=Tokyo", view.uri)
        assertEquals("com.google.android.apps.maps", view.packageName)

        val https = AppLaunchPolicy.openIntent("https://search3958.github.io", null)
        assertEquals(IntentSpec.Kind.VIEW, https.kind)
        assertNull(https.packageName)

        val action = AppLaunchPolicy.openIntent("android.settings.WIFI_SETTINGS", "")
        assertEquals(IntentSpec.Kind.ACTION, action.kind)
        assertEquals("android.settings.WIFI_SETTINGS", action.action)
        assertNull(action.packageName)

        val intentUri = AppLaunchPolicy.openIntent(
            "intent:#Intent;action=android.settings.APPLICATION_DETAILS_SETTINGS;end",
            null,
        )
        assertEquals(IntentSpec.Kind.URI_STRING, intentUri.kind)

        try {
            AppLaunchPolicy.openIntent("not a uri at all", null)
            fail("expected a classification error")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_API_ERROR, err.code)
        }
        try {
            AppLaunchPolicy.openIntent("   ", null)
            fail("expected an empty uri error")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_API_ERROR, err.code)
        }
    }

    @Test
    fun locationOpenHandlesWebAndAppSchemes() {
        val web = AppLaunchPolicy.openUrl("https://example.com")
        assertEquals(IntentSpec.Kind.VIEW, web.kind)
        assertEquals("https://example.com", web.uri)

        val app = AppLaunchPolicy.openUrl("app://com.android.settings")
        assertEquals(IntentSpec.Kind.MAIN, app.kind)
        assertEquals("com.android.settings", app.packageName)

        try {
            AppLaunchPolicy.openUrl("not-a-url")
            fail("expected a relative URL to be rejected")
        } catch (err: MosaicException) {
            assertEquals(ErrorCodes.UI_API_ERROR, err.code)
        }
    }
}
