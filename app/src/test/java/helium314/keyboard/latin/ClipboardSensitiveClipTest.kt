// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.PersistableBundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.database.Database
import helium314.keyboard.latin.typinglog.RecordingTypingLog
import helium314.keyboard.latin.typinglog.TypingLogs
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.fakes.RoboCursor
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class, ShadowInputMethodService::class])
class ClipboardSensitiveClipTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)

    @Before
    fun setUp() {
        reset()
        context.prefs().edit { clear() }
        clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
    }

    @After
    fun tearDown() {
        reset()
        TypingLogs.resetForTesting()
        ShadowInputMethodService.reset()
        context.prefs().edit { clear() }
    }

    private fun reset() {
        ClipboardDao.resetForTesting()
        Database.resetForTesting()
        context.deleteDatabase(Database.NAME)
        File(context.filesDir, "clipboard").deleteRecursively()
        File(context.filesDir, "temp_clip").delete()
    }

    private fun textClip(text: String, sensitive: Boolean? = null): ClipData =
        ClipData.newPlainText("clip", text).apply {
            if (sensitive != null) setSensitive(sensitive)
        }

    private fun ClipData.setSensitive(sensitive: Boolean): ClipData = apply {
        description.extras = PersistableBundle().apply {
            putBoolean(KEY_IS_SENSITIVE, sensitive)
        }
    }

    private fun ClipData.setRecentTimestamp() {
        ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType)
            .invoke(description, System.currentTimeMillis())
    }

    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
    }

    private fun imageClip(uri: Uri): ClipData =
        ClipData(ClipDescription("image", arrayOf("image/png")), ClipData.Item(uri))

    private fun registerImage(uri: Uri, bytes: ByteArray): AtomicInteger {
        val opens = AtomicInteger()
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            opens.incrementAndGet()
            ByteArrayInputStream(bytes)
        }
        val cursor = RoboCursor().apply {
            setColumnNames(listOf(OpenableColumns.SIZE))
            setResults(arrayOf(arrayOf(bytes.size.toLong())))
        }
        shadowOf(context.contentResolver).setCursor(uri, cursor)
        return opens
    }

    private fun startService(): LatinIME = Robolectric.setupService(LatinIME::class.java)

    private fun copyClip(latinIME: LatinIME, clip: ClipData) {
        val clipboard = latinIME.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(clip)
        // Robolectric's clipboard gives the clip an uptime timestamp; make it wall-clock time
        // as Android does on a device.
        clip.setRecentTimestamp()
        latinIME.clipboardHistoryManager.onPrimaryClipChanged()
    }

    private fun chipFor(
        latinIME: LatinIME,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        contentMimeTypes: Array<String>? = null
    ): View? {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.contentMimeTypes = contentMimeTypes
        return latinIME.clipboardHistoryManager.getClipboardSuggestionView(
            EditorInfo().apply {
                this.inputType = inputType
                this.contentMimeTypes = contentMimeTypes
            },
            FrameLayout(latinIME)
        )
    }

    @Test
    fun sensitiveTextClipIsNotSavedOrLogged() {
        val secret = "sensitive-text-clip-105"
        val latinIME = startService()
        copyClip(latinIME, textClip(secret, sensitive = true))

        assertEquals(0, latinIME.clipboardHistoryManager.getHistorySize())
        assertTrue(Log.getLog().none { it.message.contains(secret) }, "clip text must not be logged")
        assertTrue(ShadowLog.getLogs().none { it.msg.contains(secret) }, "clip text must not be logged")
    }

    @Test
    fun sensitiveImageClipIsNotSaved() {
        val latinIME = startService()
        val uri = Uri.parse("content://test/sensitive-image-105.png")
        val png = pngBytes()
        registerImage(uri, png)
        val clip = imageClip(uri).apply { setSensitive(true) }
        copyClip(latinIME, clip)

        assertEquals(0, latinIME.clipboardHistoryManager.getHistorySize())
        assertTrue(File(context.filesDir, "clipboard").listFiles().isNullOrEmpty(),
            "no image file may be stored for a sensitive clip")
        assertFalse(File(context.filesDir, "temp_clip").exists())
    }

    @Test
    fun unmarkedClipIsSavedAsBefore() {
        val latinIME = startService()
        copyClip(latinIME, textClip("unmarked clipboard clip"))

        assertEquals(1, latinIME.clipboardHistoryManager.getHistorySize())
        assertEquals("unmarked clipboard clip", latinIME.clipboardHistoryManager.getHistoryEntry(0)?.text)
    }

    @Test
    fun clipWithSensitiveFlagFalseIsSaved() {
        val latinIME = startService()
        copyClip(latinIME, textClip("not sensitive clipboard clip", sensitive = false))

        assertEquals(1, latinIME.clipboardHistoryManager.getHistorySize())
        assertEquals("not sensitive clipboard clip", latinIME.clipboardHistoryManager.getHistoryEntry(0)?.text)
    }

    @Test
    fun chipMasksSensitiveTextClipInANormalTextField() {
        val secret = "sensitive-chip-clip-105"
        val latinIME = startService()
        val clip = textClip(secret, sensitive = true)
        copyClip(latinIME, clip)

        val chip = chipFor(latinIME)
        assertNotNull(chip)
        val text = chip.findViewById<TextView>(R.id.clipboard_suggestion_text)
        assertEquals("*".repeat(secret.length), text.text.toString())
        assertFalse(text.text.contains(secret))
        assertTrue(Log.getLog().none { it.message.contains(secret) }, "clip text must not be logged")
        assertTrue(ShadowLog.getLogs().none { it.msg.contains(secret) }, "clip text must not be logged")
    }

    @Test
    fun tappingSensitiveTextChipPastesTheTextWithoutTypingLog() {
        val secret = "sensitive-paste-clip-105"
        val typingLog = RecordingTypingLog()
        TypingLogs.instanceForTesting = typingLog
        val latinIME = startService()
        copyClip(latinIME, textClip(secret, sensitive = true))

        val chip = chipFor(latinIME)
        assertNotNull(chip)
        chip.findViewById<View>(R.id.clipboard_suggestion_text).performClick()

        assertEquals(secret, ShadowInputMethodService.text)
        assertTrue(typingLog.isEmpty, "a sensitive clip must not be recorded in the typing log")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun sensitiveImageChipHasNoThumbnailAndIsNotSaved() {
        val latinIME = startService()
        val uri = Uri.parse("content://test/sensitive-chip-image-105.png")
        val opens = registerImage(uri, pngBytes())
        val clip = imageClip(uri).apply { setSensitive(true) }
        copyClip(latinIME, clip)

        val chip = chipFor(latinIME, contentMimeTypes = arrayOf("image/*"))
        assertNotNull(chip)
        val image = chip.findViewById<ImageView>(R.id.clipboard_suggestion_image)
        assertEquals(View.VISIBLE, image.visibility)
        assertNotNull(image.drawable, "the sensitive image chip must show a placeholder icon")
        assertFalse(image.drawable is BitmapDrawable, "the sensitive image chip must not show a thumbnail")
        assertEquals(0, opens.get(), "the sensitive image must not be decoded for the chip")
        assertEquals(0, latinIME.clipboardHistoryManager.getHistorySize())
        assertTrue(File(context.filesDir, "clipboard").listFiles().isNullOrEmpty())

        image.performClick()
        assertEquals(uri, ShadowInputMethodService.lastCommittedContentUri)
        assertEquals("image/png", ShadowInputMethodService.lastCommittedContentMimeType)
    }

    private companion object {
        const val KEY_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
