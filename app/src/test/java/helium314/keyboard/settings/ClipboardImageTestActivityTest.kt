// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
class ClipboardImageTestActivityTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)

    @Before
    fun setUp() {
        clipboard.setPrimaryClip(ClipData.newPlainText("before", "keep"))
    }

    @After
    fun tearDown() {
        File(context.filesDir, "clipboard").deleteRecursively()
    }

    private fun launchWithCopyFile(name: String) {
        val intent = Intent(context, ClipboardImageTestActivity::class.java)
            .putExtra(ClipboardImageTestActivity.EXTRA_COPY_FILE, name)
        Robolectric.buildActivity(ClipboardImageTestActivity::class.java, intent).setup()
    }

    @Test
    fun copyFileExtraRejectsTraversalIntoClipboardHistoryFiles() {
        val secret = File(context.filesDir, "clipboard/secret.png").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val before = clipboard.primaryClip
        launchWithCopyFile("../files/${secret.relativeTo(context.filesDir).path}")
        assertSame(before, clipboard.primaryClip)
    }

    @Test
    fun copyFileExtraWithParentDirectoryDoesNotCrashOrChangeClipboard() {
        val before = clipboard.primaryClip
        launchWithCopyFile("..")
        assertSame(before, clipboard.primaryClip)
    }
}
