// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.latin.utils.prefs
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodManager2::class, ShadowInputMethodService::class])
class ClipboardImageCardTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun reset() {
        ShadowInputMethodService.reset()
        context.prefs().edit { clear() }
    }

    private fun setImageClip(latinIME: LatinIME, uri: Uri, width: Int, height: Int): ClipData {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream().also {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        shadowOf(latinIME.contentResolver).registerInputStreamSupplier(uri) {
            ByteArrayInputStream(png)
        }
        val clip = ClipData(ClipDescription("image", arrayOf("image/png")), ClipData.Item(uri))
        val clipboard = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(clip)
        // Robolectric's clipboard gives the clip an uptime timestamp; make it wall-clock time
        // as Android does on a device.
        ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType)
            .invoke(clip.description, System.currentTimeMillis())
        return clip
    }

    private fun chipFor(latinIME: LatinIME, contentMimeTypes: Array<String>?): View? {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.contentMimeTypes = contentMimeTypes
        return latinIME.clipboardHistoryManager.getClipboardSuggestionView(
            EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT
                this.contentMimeTypes = contentMimeTypes
            },
            FrameLayout(latinIME)
        )
    }

    @Test
    fun imageInClipboardCardIsLimitedToThumbnailHeight() {
        val card = LayoutInflater.from(context).inflate(R.layout.clipboard_entry_key, null)
        val image = card.findViewById<ImageView>(R.id.clipboard_entry_image_content)
        val expected = context.resources.getDimensionPixelSize(R.dimen.config_clipboard_image_max_height)
        assertEquals(expected, image.maxHeight)
        assertTrue(image.adjustViewBounds)
        assertEquals(ImageView.ScaleType.FIT_CENTER, image.scaleType)
    }

    @Test
    fun sampleSizeKeepsDecodedImageNearItsShownSize() {
        // Card image bounds on a 1080 px screen with two columns and a 120 dp max height.
        assertEquals(1, ClipboardHistoryEntry.calculateSampleSize(800, 500, 540, 315))
        assertEquals(1, ClipboardHistoryEntry.calculateSampleSize(100, 100, 540, 315))
        assertEquals(4, ClipboardHistoryEntry.calculateSampleSize(1080, 2400, 540, 315))
        assertEquals(4, ClipboardHistoryEntry.calculateSampleSize(2048, 2048, 540, 315))
        assertEquals(8, ClipboardHistoryEntry.calculateSampleSize(4000, 3000, 540, 315))
        assertEquals(16, ClipboardHistoryEntry.calculateSampleSize(4000, 6000, 540, 315))
    }

    @Test
    fun sampleSizeHandlesMissingBounds() {
        assertEquals(1, ClipboardHistoryEntry.calculateSampleSize(0, 500, 540, 315))
        assertEquals(1, ClipboardHistoryEntry.calculateSampleSize(800, -1, 540, 315))
        assertEquals(1, ClipboardHistoryEntry.calculateSampleSize(800, 500, 0, 315))
        assertEquals(1, ClipboardHistoryEntry.calculateSampleSize(800, 500, 540, 0))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun tappingAnImageChipCommitsTheImageToAnImageField() {
        val latinIME = Robolectric.setupService(LatinIME::class.java)
        val uri = Uri.parse("content://test/clipboard-chip.png")
        setImageClip(latinIME, uri, 4, 4)

        val chip = chipFor(latinIME, arrayOf("image/*"))
        assertNotNull(chip)
        val image = chip.findViewById<ImageView>(R.id.clipboard_suggestion_image)
        assertEquals(View.VISIBLE, image.visibility)
        image.performClick()

        assertEquals(uri, ShadowInputMethodService.lastCommittedContentUri)
        assertEquals("image/png", ShadowInputMethodService.lastCommittedContentMimeType)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun imageChipDecodeIsBoundedByTheStripHeight() {
        val latinIME = Robolectric.setupService(LatinIME::class.java)
        val uri = Uri.parse("content://test/clipboard-chip-large.png")
        setImageClip(latinIME, uri, 1200, 1800)

        val chip = chipFor(latinIME, null)
        assertNotNull(chip)
        val image = chip.findViewById<ImageView>(R.id.clipboard_suggestion_image)
        assertEquals(View.VISIBLE, image.visibility)
        val bitmap = (image.drawable as? BitmapDrawable)?.bitmap
        assertNotNull(bitmap)
        val chipSize = latinIME.resources.getDimensionPixelSize(R.dimen.config_suggestions_strip_height)
        assertTrue(bitmap.width <= chipSize * 2,
            "chip bitmap width ${bitmap.width} should be bounded by chip size $chipSize")
        assertTrue(bitmap.height <= chipSize * 2,
            "chip bitmap height ${bitmap.height} should be bounded by chip size $chipSize")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun tappingAnImageChipInAPlainTextFieldUsesPasteWithoutReplacingTheClipboard() {
        val latinIME = Robolectric.setupService(LatinIME::class.java)
        val uri = Uri.parse("content://test/clipboard-chip-plain.png")
        val clip = setImageClip(latinIME, uri, 4, 4)
        val clipboard = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        val chip = chipFor(latinIME, null)
        assertNotNull(chip)
        val image = chip.findViewById<ImageView>(R.id.clipboard_suggestion_image)
        assertEquals(View.VISIBLE, image.visibility)
        image.performClick()

        assertNull(ShadowInputMethodService.lastCommittedContentUri)
        assertSame(clip, clipboard.primaryClip)
    }
}
