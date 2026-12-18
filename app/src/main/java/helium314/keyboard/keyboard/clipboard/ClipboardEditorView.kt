// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.widget.TextViewCompat
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings

/** The in-keyboard editor for a clipboard text clip: Cancel, title, Save and a text box. */
class ClipboardEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : LinearLayout(context, attrs, defStyle) {

    interface Listener {
        fun onCancel()
        fun onSave(text: CharSequence)
    }

    var listener: Listener? = null

    private lateinit var cancelButton: TextView
    private lateinit var titleText: TextView
    private lateinit var saveButton: TextView
    private lateinit var editText: EditText

    init {
        orientation = VERTICAL
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        cancelButton = findViewById(R.id.clipboard_edit_cancel)
        titleText = findViewById(R.id.clipboard_edit_title)
        saveButton = findViewById(R.id.clipboard_edit_save)
        editText = findViewById(R.id.clipboard_edit_text)

        val colors = Settings.getValues().mColors
        val textColor = colors.get(ColorType.KEY_TEXT)
        titleText.setTextColor(textColor)
        cancelButton.setTextColor(textColor)
        saveButton.setTextColor(textColor)
        val iconTint = ColorStateList.valueOf(colors.get(ColorType.KEY_TEXT))
        TextViewCompat.setCompoundDrawableTintList(cancelButton, iconTint)
        TextViewCompat.setCompoundDrawableTintList(saveButton, iconTint)
        colors.setBackground(this, ColorType.MAIN_BACKGROUND)
        colors.setBackground(editText, ColorType.CLIPBOARD_CARD_BACKGROUND)
        editText.setTextColor(textColor)
        KeyboardTypeface.applyToTextView(editText)
        editText.setShowSoftInputOnFocus(false)

        cancelButton.setOnClickListener { listener?.onCancel() }
        saveButton.setOnClickListener { listener?.onSave(editText.text ?: "") }
    }

    fun show(text: String) {
        editText.setText(text)
        editText.setSelection(editText.length())
        visibility = VISIBLE
        editText.requestFocus()
        editText.post {
            editText.setSelection(editText.length())
            if (AccessibilityUtils.instance.isAccessibilityEnabled) {
                ViewCompat.performAccessibilityAction(
                    editText,
                    AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS,
                    null
                )
            }
        }
    }

    fun getText(): CharSequence = editText.text ?: ""

    fun createInputConnection(outAttrs: EditorInfo): InputConnection? =
        editText.onCreateInputConnection(outAttrs)

    fun hideAndClear() {
        editText.clearFocus()
        editText.setText("")
        listener = null
        visibility = GONE
    }
}
