// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.inputmethod.BaseInputConnection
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

/** The editor box, reporting its own selection moves to the input connection's owner. */
class ClipboardEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle
) : EditText(context, attrs, defStyleAttr) {
    var onSelectionChangedCallback: ((Int, Int, Int, Int) -> Unit)? = null
    private var previousSelectionStart = -1
    private var previousSelectionEnd = -1

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        val oldStart = previousSelectionStart
        val oldEnd = previousSelectionEnd
        previousSelectionStart = selStart
        previousSelectionEnd = selEnd
        if (oldStart >= 0 && oldEnd >= 0 && (oldStart != selStart || oldEnd != selEnd)) {
            onSelectionChangedCallback?.invoke(oldStart, oldEnd, selStart, selEnd)
        }
    }
}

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

    interface SelectionListener {
        fun onSelectionChanged(
            oldStart: Int,
            oldEnd: Int,
            newStart: Int,
            newEnd: Int,
            composingStart: Int,
            composingEnd: Int
        )
    }

    var listener: Listener? = null
    var selectionListener: SelectionListener? = null

    private lateinit var cancelButton: TextView
    private lateinit var titleText: TextView
    private lateinit var saveButton: TextView
    private lateinit var editText: ClipboardEditText
    private var suppressSelectionChanges = false

    init {
        orientation = VERTICAL
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        cancelButton = findViewById(R.id.clipboard_edit_cancel)
        titleText = findViewById(R.id.clipboard_edit_title)
        saveButton = findViewById(R.id.clipboard_edit_save)
        editText = findViewById(R.id.clipboard_edit_text)
        editText.onSelectionChangedCallback = { oldStart, oldEnd, newStart, newEnd ->
            if (!suppressSelectionChanges) {
                val text = editText.text
                selectionListener?.onSelectionChanged(
                    oldStart,
                    oldEnd,
                    newStart,
                    newEnd,
                    BaseInputConnection.getComposingSpanStart(text),
                    BaseInputConnection.getComposingSpanEnd(text)
                )
            }
        }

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
        suppressSelectionChanges = true
        editText.setText(text)
        editText.setSelection(editText.length())
        suppressSelectionChanges = false
        visibility = VISIBLE
        editText.requestFocus()
        editText.post {
            suppressSelectionChanges = true
            editText.setSelection(editText.length())
            suppressSelectionChanges = false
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
        suppressSelectionChanges = true
        editText.clearFocus()
        editText.setText("")
        suppressSelectionChanges = false
        listener = null
        selectionListener = null
        visibility = GONE
    }
}
