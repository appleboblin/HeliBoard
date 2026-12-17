// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Looper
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
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.database.Database
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.typinglog.RecordingTypingLog
import helium314.keyboard.latin.typinglog.TypingLogs
import helium314.keyboard.latin.utils.BackgroundGatheringCache
import helium314.keyboard.latin.utils.GestureDataGatheringSettings
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.useBackgroundGathering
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
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowHandler::class,
    ShadowFacilitator2::class,
])
class ClipboardSensitiveClipTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)
    private var service: LatinIME? = null

    @Before
    fun setUp() {
        reset()
        ShadowFacilitator2.lastAddedWord = ""
        useBackgroundGathering = false
        BackgroundGatheringCache.clear()
        context.prefs().edit { clear() }
        clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
    }

    @After
    fun tearDown() {
        Settings.getInstance().clearSensitiveClipPasted()
        service = null
        reset()
        ShadowFacilitator2.lastAddedWord = ""
        useBackgroundGathering = false
        BackgroundGatheringCache.clear()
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

    private fun startService(): LatinIME =
        Robolectric.setupService(LatinIME::class.java).also { service = it }

    private fun startServiceWithInputView(): LatinIME {
        val latinIME = startService()
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        latinIME.setInputView(inputView)
        idle()
        return latinIME
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun editorInfo(
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        fieldPackage: String? = null,
        fieldId: Int = 0
    ) = EditorInfo().apply {
        this.inputType = inputType
        this.packageName = fieldPackage
        this.fieldId = fieldId
    }

    private fun startField(
        latinIME: LatinIME,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        typingLogEnabled: Boolean = false,
        fieldPackage: String? = null,
        fieldId: Int = 0
    ) {
        context.prefs().edit { putBoolean(Settings.PREF_TYPING_LOG_ENABLED, typingLogEnabled) }
        ShadowInputMethodService.reset()
        ShadowInputMethodService.currentInputType = inputType
        val editorInfo = editorInfo(inputType, fieldPackage, fieldId)
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        idle()
    }

    private fun restartField(latinIME: LatinIME, editorInfo: EditorInfo) {
        latinIME.mHandler.onStartInput(editorInfo, true)
        latinIME.mHandler.onStartInputView(editorInfo, true)
        idle()
    }

    private fun input(latinIME: LatinIME, letters: String) {
        letters.forEach { char ->
            val keyboard = requireNotNull(KeyboardSwitcher.getInstance().keyboard) { "no keyboard" }
            val key = requireNotNull(
                keyboard.getKey(char.code)
                    ?: keyboard.getKey(char.lowercaseChar().code)
                    ?: keyboard.getKey(char.uppercaseChar().code)
            ) { "no key for $char" }
            val x = key.x + key.width / 4
            val y = key.y + key.height / 4
            latinIME.onEvent(Event.createSoftwareKeypressEvent(char.code, 0, x, y, false))
            idle()
        }
    }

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
        return chipForEditor(latinIME, inputType, contentMimeTypes)
    }

    private fun chipForEditor(
        latinIME: LatinIME,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        contentMimeTypes: Array<String>? = null
    ): View? = latinIME.clipboardHistoryManager.getClipboardSuggestionView(
        EditorInfo().apply {
            this.inputType = inputType
            this.contentMimeTypes = contentMimeTypes
        },
        FrameLayout(latinIME)
    )

    private fun clickTextChip(latinIME: LatinIME, inputType: Int = InputType.TYPE_CLASS_TEXT) {
        val chip = chipForEditor(latinIME, inputType)
        assertNotNull(chip)
        chip.findViewById<View>(R.id.clipboard_suggestion_text).performClick()
    }

    private fun assertPasswordCopyIsSensitiveAndNotSaved(inputType: Int, secret: String) {
        val latinIME = startServiceWithInputView()
        startField(latinIME, inputType)
        ShadowInputMethodService.text = secret
        ShadowInputMethodService.selectionStart = 0
        ShadowInputMethodService.selectionEnd = secret.length
        latinIME.mInputLogic.mConnection.setSelection(0, secret.length)
        latinIME.onEvent(Event.createSoftwareKeypressEvent(Event.NOT_A_CODE_POINT, KeyCode.CLIPBOARD_COPY, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        // Robolectric's clipboard does not notify listeners; do what Android does.
        latinIME.clipboardHistoryManager.onPrimaryClipChanged()
        idle()

        val clip = clipboard.primaryClip
        assertEquals(secret, clip?.getItemAt(0)?.coerceToText(context)?.toString())
        assertTrue(clip?.description?.extras?.getBoolean(KEY_IS_SENSITIVE) == true,
            "copying from a password field must mark the clip sensitive")
        assertEquals(0, latinIME.clipboardHistoryManager.getHistorySize(),
            "copying from a password field must not save it in clipboard history")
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
    fun chipMasksTextClipInAVisiblePasswordField() {
        val content = "visible-password-field-clip-105"
        val latinIME = startService()
        copyClip(latinIME, textClip(content))

        val chip = chipForEditor(
            latinIME,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        )
        assertNotNull(chip)
        val text = chip.findViewById<TextView>(R.id.clipboard_suggestion_text)
        assertEquals("*".repeat(content.length), text.text.toString())
        assertFalse(text.text.contains(content))
    }

    @Test
    fun tappingSensitiveTextChipPastesTheTextWithoutTypingLog() {
        val secret = "sensitive-paste-clip-105"
        val typingLog = RecordingTypingLog()
        TypingLogs.instanceForTesting = typingLog
        val latinIME = startServiceWithInputView()
        startField(latinIME, InputType.TYPE_CLASS_TEXT, typingLogEnabled = true)
        copyClip(latinIME, textClip(secret, sensitive = true))

        clickTextChip(latinIME)
        assertEquals(secret, ShadowInputMethodService.text)

        input(latinIME, "hi ")
        assertTrue(typingLog.isEmpty,
            "typing after a sensitive chip paste must not be recorded in the typing log")

        // Starting input in a different field ends the incognito field session.
        startField(latinIME, InputType.TYPE_CLASS_TEXT, typingLogEnabled = true,
            fieldPackage = "com.example.other", fieldId = 1)
        input(latinIME, "ok ")
        assertFalse(typingLog.isEmpty,
            "a new field session must be recorded in the typing log again")
    }

    @Test
    fun sensitiveChipPasteStaysIncognitoWhenSameFieldRestarts() {
        val secret = "sensitive-restart-clip-105"
        val typingLog = RecordingTypingLog()
        TypingLogs.instanceForTesting = typingLog
        val latinIME = startServiceWithInputView()
        startField(latinIME, InputType.TYPE_CLASS_TEXT, typingLogEnabled = true,
            fieldPackage = "com.example.app", fieldId = 7)
        copyClip(latinIME, textClip(secret, sensitive = true))

        clickTextChip(latinIME)
        assertEquals(secret, ShadowInputMethodService.text)
        // The app restarts input in the same field, for example after reformatting text.
        restartField(latinIME, editorInfo(InputType.TYPE_CLASS_TEXT, "com.example.app", 7))
        input(latinIME, "hi ")
        assertTrue(typingLog.isEmpty,
            "restarting input in the same field must keep a sensitive paste session incognito")
    }

    @Test
    fun sensitiveChipPasteStaysIncognitoWhenReturningToTheSameField() {
        val secret = "sensitive-return-clip-105"
        val typingLog = RecordingTypingLog()
        TypingLogs.instanceForTesting = typingLog
        val latinIME = startServiceWithInputView()
        startField(latinIME, InputType.TYPE_CLASS_TEXT, typingLogEnabled = true,
            fieldPackage = "com.example.app", fieldId = 7)
        copyClip(latinIME, textClip(secret, sensitive = true))

        clickTextChip(latinIME)
        assertEquals(secret, ShadowInputMethodService.text)
        // The keyboard was hidden and the owner came back to the same field.
        val sameField = editorInfo(InputType.TYPE_CLASS_TEXT, "com.example.app", 7)
        latinIME.mHandler.onStartInput(sameField, false)
        latinIME.mHandler.onStartInputView(sameField, false)
        idle()
        input(latinIME, "hi ")
        assertTrue(typingLog.isEmpty,
            "returning to the same field must keep a sensitive paste session incognito")
    }

    @Test
    fun sensitiveChipPasteEndsIncognitoWhenInputStartsInADifferentField() {
        val typingLog = RecordingTypingLog()
        TypingLogs.instanceForTesting = typingLog
        val latinIME = startServiceWithInputView()
        startField(latinIME, InputType.TYPE_CLASS_TEXT, typingLogEnabled = true,
            fieldPackage = "com.example.app", fieldId = 7)
        copyClip(latinIME, textClip("sensitive-field-change-clip-105", sensitive = true))

        clickTextChip(latinIME)
        restartField(latinIME, editorInfo(InputType.TYPE_CLASS_TEXT, "com.example.app", 7))
        input(latinIME, "hi ")
        assertTrue(typingLog.isEmpty,
            "a same-field restart must keep a sensitive paste session incognito")

        startField(latinIME, InputType.TYPE_CLASS_TEXT, typingLogEnabled = true,
            fieldPackage = "com.example.other", fieldId = 7)
        input(latinIME, "ok ")
        assertFalse(typingLog.isEmpty,
            "starting a different field must record in the typing log again")
    }

    @Test
    fun sensitiveChipPasteEndsIncognitoWhenFieldIdOrInputTypeChanges() {
        val variations = listOf(
            editorInfo(InputType.TYPE_CLASS_TEXT, "com.example.app", 8),
            editorInfo(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, "com.example.app", 7)
        )
        val latinIME = startServiceWithInputView()
        variations.forEach { differentField ->
            val typingLog = RecordingTypingLog()
            TypingLogs.instanceForTesting = typingLog
            startField(latinIME, InputType.TYPE_CLASS_TEXT, typingLogEnabled = true,
                fieldPackage = "com.example.app", fieldId = 7)
            copyClip(latinIME, textClip("sensitive-identity-clip-105", sensitive = true))
            clickTextChip(latinIME)
            restartField(latinIME, editorInfo(InputType.TYPE_CLASS_TEXT, "com.example.app", 7))
            input(latinIME, "hi ")
            assertTrue(typingLog.isEmpty,
                "a same-field restart must keep a sensitive paste session incognito")
            typingLog.clear()

            startField(latinIME, differentField.inputType, typingLogEnabled = true,
                fieldPackage = differentField.packageName, fieldId = differentField.fieldId)
            input(latinIME, "ok ")
            assertFalse(typingLog.isEmpty,
                "a different fieldId or inputType must end the sensitive paste session")
        }
    }

    @Test
    fun sensitiveChipPasteStopsLearningForTheRestOfTheField() {
        val latinIME = startServiceWithInputView()
        startField(latinIME, InputType.TYPE_CLASS_TEXT)
        copyClip(latinIME, textClip("sensitive-learn-clip-105", sensitive = true))

        clickTextChip(latinIME)
        input(latinIME, "hello ")
        assertEquals("", ShadowFacilitator2.lastAddedWord,
            "a sensitive chip paste must stop learning for the rest of the field session")

        startField(latinIME, InputType.TYPE_CLASS_TEXT,
            fieldPackage = "com.example.other", fieldId = 1)
        input(latinIME, "again ")
        assertTrue(ShadowFacilitator2.lastAddedWord.equals("again", ignoreCase = true),
            "a new field session must learn again")
    }

    @Test
    fun sensitiveChipPasteStopsBackgroundGatheringForTheRestOfTheField() {
        val hadGestureLib = JniUtils.sHaveGestureLib
        JniUtils.sHaveGestureLib = true
        try {
            GestureDataGatheringSettings.setBackgroundGatheringEnabled(context.prefs(), true)
            GestureDataGatheringSettings.setAppIncludeByDefault(context, true)
            GestureDataGatheringSettings.setAppExclusions(context, emptyList())
            val latinIME = startServiceWithInputView()
            startField(latinIME, InputType.TYPE_CLASS_TEXT)
            assertTrue(useBackgroundGathering,
                "background gathering should be active before the paste")
            copyClip(latinIME, textClip("sensitive-gather-clip-105", sensitive = true))

            clickTextChip(latinIME)
            assertFalse(useBackgroundGathering,
                "a sensitive chip paste must stop background gesture gathering for the field session")
            assertTrue(BackgroundGatheringCache.isEmpty)
            assertTrue(Settings.getValues().mIncognitoModeEnabled)
        } finally {
            JniUtils.sHaveGestureLib = hadGestureLib
        }
    }

    @Test
    fun copyInPasswordFieldMarksClipSensitiveAndDoesNotSaveIt() {
        assertPasswordCopyIsSensitiveAndNotSaved(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            "password-copy-clip-105"
        )
    }

    @Test
    fun copyInVisiblePasswordFieldMarksClipSensitiveAndDoesNotSaveIt() {
        assertPasswordCopyIsSensitiveAndNotSaved(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            "visible-password-copy-clip-105"
        )
    }

    @Test
    fun cutInPasswordFieldMarksClipSensitiveAndDoesNotSaveIt() {
        val secret = "password-cut-clip-105"
        val latinIME = startServiceWithInputView()
        startField(latinIME, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        ShadowInputMethodService.text = secret
        ShadowInputMethodService.selectionStart = 0
        ShadowInputMethodService.selectionEnd = secret.length
        latinIME.mInputLogic.mConnection.setSelection(0, secret.length)
        latinIME.onEvent(Event.createSoftwareKeypressEvent(Event.NOT_A_CODE_POINT, KeyCode.CLIPBOARD_CUT, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        latinIME.clipboardHistoryManager.onPrimaryClipChanged()
        idle()

        val clip = clipboard.primaryClip
        assertEquals(secret, clip?.getItemAt(0)?.coerceToText(context)?.toString())
        assertTrue(clip?.description?.extras?.getBoolean(KEY_IS_SENSITIVE) == true,
            "cutting from a password field must mark the clip sensitive")
        assertEquals(0, latinIME.clipboardHistoryManager.getHistorySize(),
            "cutting from a password field must not save it in clipboard history")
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
