// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.util.Log
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import helium314.keyboard.latin.R
import java.io.File

/**
 * Debug-only field that accepts image content via commitContent, so image
 * pasting from the clipboard can be checked without a third-party app.
 */
class ClipboardImageTestActivity : ComponentActivity() {
    private var status: TextView? = null
    private var preview: ImageView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(EXTRA_COPY_TEXT)?.let { text ->
            putOnClipboard(ClipData.newPlainText("text", text))
        }
        intent.getStringExtra(EXTRA_COPY_FILE)?.let { name ->
            val file = resolveCopyFile(cacheDir, name)
            if (file != null && file.isFile) {
                try {
                    val uri = FileProvider.getUriForFile(
                        this, getString(R.string.clipboard_provider_authority), file
                    )
                    putOnClipboard(ClipData.newUri(contentResolver, "image", uri))
                } catch (e: Exception) {
                    Log.w(TAG, "could not put test clip on clipboard", e)
                }
            }
        }
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val title = TextView(this).apply {
            text = "Clipboard image paste test"
            textSize = 20f
        }
        val description = TextView(this).apply {
            text = "The last field accepts image/* via commitContent. Focus it and tap an image clip in the clipboard panel."
        }
        status = TextView(this).apply {
            text = "No image received yet"
            textSize = 16f
        }
        preview = ImageView(this).apply {
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val imageField = ImageTargetEditText(this).apply {
            hint = "Image target"
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setBackgroundColor(0xFFE0E0E0.toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
        }
        layout.addView(title)
        layout.addView(description)
        layout.addView(status)
        layout.addView(preview)
        layout.addView(imageField)
        setContentView(layout)
        imageField.requestFocus()
    }

    private fun putOnClipboard(clip: ClipData) {
        if (intent.getBooleanExtra(EXTRA_SENSITIVE, false) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    companion object {
        private const val TAG = "ClipboardImageTest"
        private const val TEST_IMAGE_DIR = "clipboard_test"

        /** Copies cacheDir/clipboard_test/<name> to the clipboard for manual checks. */
        const val EXTRA_COPY_FILE = "copyFile"

        /** Copies plain text to the clipboard for manual checks. */
        const val EXTRA_COPY_TEXT = "copyText"

        /** Marks the copied clip with the sensitive flag. */
        const val EXTRA_SENSITIVE = "sensitive"

        /** Accepts only a plain file name inside cacheDir/clipboard_test/. */
        private fun resolveCopyFile(cacheDir: File, name: String?): File? {
            if (name.isNullOrBlank() || name == "." || name.contains("..") ||
                name.contains('/') || name.contains('\\') || name.contains('\u0000')) return null
            val directory = File(cacheDir, TEST_IMAGE_DIR)
            return try {
                val canonicalDirectory = directory.canonicalFile
                val file = File(directory, name).canonicalFile
                if (file.parentFile == canonicalDirectory) file else null
            } catch (e: Exception) {
                null
            }
        }
    }

    @SuppressLint("ViewConstructor")
    private inner class ImageTargetEditText(context: Context) : EditText(context) {
        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
            val connection = super.onCreateInputConnection(outAttrs) ?: return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                outAttrs.contentMimeTypes = arrayOf("image/*")
            }
            outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE
            return object : InputConnectionWrapper(connection, true) {
                override fun commitContent(
                    inputContentInfo: InputContentInfo,
                    flags: Int,
                    opts: Bundle?
                ): Boolean {
                    return try {
                        inputContentInfo.requestPermission()
                        val uri = inputContentInfo.contentUri
                        val mime = inputContentInfo.description.getMimeType(0)
                        status?.text = "Requested permission for $mime ($uri)"
                        contentResolver.openInputStream(uri).use { stream ->
                            if (stream == null) {
                                status?.text = "commitContent failed: cannot open $uri"
                                return false
                            }
                            val bitmap = BitmapFactory.decodeStream(stream)
                            if (bitmap == null) {
                                status?.text = "commitContent failed: could not decode $mime from $uri"
                                return false
                            }
                            preview?.setImageBitmap(bitmap)
                            status?.text = "Received image: $mime (${bitmap.width}x${bitmap.height})"
                            true
                        }
                    } catch (e: Exception) {
                        status?.text = "commitContent failed: ${e.javaClass.simpleName}: ${e.message}"
                        false
                    }
                }
            }
        }
    }
}
