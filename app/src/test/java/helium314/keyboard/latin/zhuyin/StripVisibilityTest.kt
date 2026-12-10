// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.keyboard.KeyboardSwitcher.KeyboardSwitchState
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class StripVisibilityTest {
    private companion object {
        const val SITE = "setMainKeyboardFrame"
        const val PACKAGE = "com.example.notes"
    }

    private val context: Context = ApplicationProvider.getApplicationContext()

    private lateinit var container: View
    private lateinit var strip: View

    @Before fun setUp() {
        ShadowLog.setupLogging()
        ShadowLog.clear()
        StripVisibility.reset()
        StripVisibility.debugBuildForTesting = true
        container = View(context).apply { visibility = View.VISIBLE }
        strip = View(context).apply { visibility = View.VISIBLE }
    }

    @After fun tearDown() {
        StripVisibility.reset()
    }

    private fun lines() = ShadowLog.getLogsForTag(StripVisibility.TAG)

    @Test fun theFirstStateAndEveryChangeLogOneLine() {
        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, container, strip, PACKAGE)
        assertEquals(1, lines().size)

        container.visibility = View.GONE
        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, container, strip, PACKAGE)

        assertEquals(2, lines().size)
        val line = lines().last().msg
        assertTrue(line.startsWith("$SITE: "), line)
        assertTrue(line.contains("container=gone"), line)
        assertTrue(line.contains("strip=visible"), line)
        assertTrue(line.contains("keyboard=OTHER"), line)
        assertTrue(line.contains("toolbar="), line)
        assertTrue(line.contains("locked="), line)
        assertTrue(line.contains("settingsLocked="), line)
        assertTrue(line.contains("package=$PACKAGE"), line)
        assertFalse(line.contains("SECRET"), line)
        assertFalse(line.contains("ㄋㄧˇ"), line)
        assertFalse(line.contains("你"), line)
    }

    @Test fun anUnchangedStateDoesNotLogAgain() {
        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, container, strip, PACKAGE)
        assertEquals(1, lines().size)

        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, container, strip, PACKAGE)
        StripVisibility.log("setEmojiKeyboard", KeyboardSwitchState.OTHER, container, strip, PACKAGE)

        assertEquals(1, lines().size)
    }

    @Test fun aBuildWithoutDebugLogsNothing() {
        // The release build has BuildConfig.DEBUG false; the hook stands in for
        // the CI's runTests build, where the same flag is false.
        StripVisibility.debugBuildForTesting = false
        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, container, strip, PACKAGE)

        assertTrue(lines().isEmpty())
    }

    @Test fun showingTheStripAgainLogsAgain() {
        container.visibility = View.GONE
        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, container, strip, PACKAGE)

        container.visibility = View.VISIBLE
        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, container, strip, PACKAGE)

        assertEquals(2, lines().size)
        assertTrue(lines().last().msg.contains("container=visible"), lines().last().msg)
    }

    @Test fun aNewStripViewLogsItsInitialState() {
        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, container, strip, PACKAGE)
        assertEquals(1, lines().size)

        // A recreation (e.g. a theme change) makes a new strip, whose state the
        // next keyboard load must log even if it matches the old view's.
        val newContainer = View(context).apply { visibility = View.VISIBLE }
        val newStrip = View(context).apply { visibility = View.VISIBLE }
        StripVisibility.log(SITE, KeyboardSwitchState.OTHER, newContainer, newStrip, PACKAGE)

        assertEquals(2, lines().size)
    }
}
