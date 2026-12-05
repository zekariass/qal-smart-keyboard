package com.qalsmartkeyboard.app

import android.content.ComponentName
import android.util.TypedValue
import android.view.ContextThemeWrapper
import com.qalsmartkeyboard.app.autofill.AutofillUnlockActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The activities that show a biometric prompt need an AppCompat theme (androidx.biometric's dialog below Android 9). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class ActivityThemeTest {
    @Test fun biometricActivitiesUseAnAppCompatTheme() {
        val app = RuntimeEnvironment.getApplication()
        for (activity in listOf(MainActivity::class.java, AutofillUnlockActivity::class.java)) {
            val info = app.packageManager.getActivityInfo(ComponentName(app, activity), 0)
            val themed = ContextThemeWrapper(app, info.themeResource)
            val attribute = themed.resources.getIdentifier("windowActionBar", "attr", app.packageName)
            assertTrue("$activity: no AppCompat attributes", attribute != 0 && themed.theme.resolveAttribute(attribute, TypedValue(), true))
        }
    }
}
