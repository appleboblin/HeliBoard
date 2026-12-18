// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings

class ClipboardAdapter(
       val clipboardLayoutParams: ClipboardLayoutParams,
       val keyEventListener: OnKeyEventListener
) : RecyclerView.Adapter<ClipboardAdapter.ViewHolder>() {

    var clipboardHistoryManager: ClipboardHistoryManager? = null

    var pinnedIconResId = 0
    var itemTypeFace: Typeface? = null
    var itemTextColor = 0
    var itemTextSize = 0f
    var historyEnabled = true

    var selectMode = false
        private set
    private val selected = mutableSetOf<Long>()
    val selectedIds: Set<Long> get() = selected
    var selectionChangeListener: (() -> Unit)? = null

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.clipboard_entry_key, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.setContent(getItem(position))
    }

    private fun getItem(position: Int) = clipboardHistoryManager?.getHistoryEntry(position)

    override fun getItemCount() = if (!historyEnabled) 0 else clipboardHistoryManager?.getHistorySize() ?: 0

    fun enterSelectMode() {
        if (selectMode) return
        selectMode = true
        selected.clear()
        notifyDataSetChanged()
        selectionChangeListener?.invoke()
    }

    fun exitSelectMode() {
        val changed = selectMode || selected.isNotEmpty()
        selectMode = false
        selected.clear()
        if (changed) {
            notifyDataSetChanged()
            selectionChangeListener?.invoke()
        }
    }

    fun resetSelection() {
        selectMode = false
        selected.clear()
    }

    private fun toggleSelection(id: Long) {
        if (!selected.remove(id)) selected.add(id)
        val position = findPosition(id)
        if (position >= 0) notifyItemChanged(position)
        selectionChangeListener?.invoke()
    }

    private fun findPosition(id: Long): Int {
        if (!historyEnabled) return -1
        for (position in 0 until itemCount) {
            if (getItem(position)?.id == id) return position
        }
        return -1
    }

    inner class ViewHolder(
            view: View
    ) : RecyclerView.ViewHolder(view), View.OnClickListener, View.OnTouchListener, View.OnLongClickListener {

        private val checkIconView: ImageView
        private val pinnedIconView: ImageView
        private val contentTextView: TextView
        private val contentImageView: ImageView

        init {
            view.apply {
                setOnClickListener(this@ViewHolder)
                setOnTouchListener(this@ViewHolder)
                setOnLongClickListener(this@ViewHolder)
                isHapticFeedbackEnabled = false
            }
            Settings.getValues().mColors.setBackground(view, ColorType.CLIPBOARD_CARD_BACKGROUND)
            checkIconView = view.findViewById<ImageView>(R.id.clipboard_entry_check).apply {
                visibility = View.GONE
                setImageResource(R.drawable.ic_check_circle_outline)
            }
            pinnedIconView = view.findViewById<ImageView>(R.id.clipboard_entry_pinned_icon).apply {
                visibility = View.GONE
                setImageResource(pinnedIconResId)
            }
            contentTextView = view.findViewById<TextView>(R.id.clipboard_entry_text_content).apply {
                typeface = itemTypeFace
                setTextColor(itemTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, itemTextSize)
            }
            contentImageView = view.findViewById(R.id.clipboard_entry_image_content)
            clipboardLayoutParams.setItemProperties(view)
            val colors = Settings.getValues().mColors
            colors.setColor(pinnedIconView, ColorType.CLIPBOARD_PIN)
            colors.setColor(checkIconView, ColorType.TOOL_BAR_KEY)
        }

        fun setContent(historyEntry: ClipboardHistoryEntry?) {
            if (historyEntry == null) return
            itemView.tag = historyEntry.id
            if (historyEntry.filename != null) {
                historyEntry.setImageAndDescription(contentImageView, contentTextView)
            } else {
                contentTextView.text = historyEntry.text?.take(1000) // truncate displayed text for performance reasons
            }
            pinnedIconView.visibility = if (historyEntry.isPinned) View.VISIBLE else View.GONE
            contentImageView.visibility = if (historyEntry.filename != null) View.VISIBLE else View.GONE
            contentTextView.visibility = if (contentTextView.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            val isSelected = selectMode && selected.contains(historyEntry.id)
            if (selectMode) {
                checkIconView.visibility = View.VISIBLE
                checkIconView.setImageResource(
                    if (isSelected) R.drawable.ic_check_circle else R.drawable.ic_check_circle_outline
                )
                Settings.getValues().mColors.setColor(
                    checkIconView,
                    if (isSelected) ColorType.CLIPBOARD_PIN else ColorType.TOOL_BAR_KEY
                )
                itemView.isSelected = isSelected
                setSelectionState(
                    itemView,
                    itemView.context.getString(
                        if (isSelected) R.string.clipboard_selected else R.string.clipboard_not_selected
                    ),
                    contentTextView.text.takeIf { it.isNotBlank() }?.toString() ?: historyEntry.text
                )
            } else {
                checkIconView.visibility = View.GONE
                itemView.isSelected = false
                setSelectionState(itemView, null, null)
            }
        }

        private fun setSelectionState(view: View, state: String?, clipText: String?) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                view.stateDescription = state
                view.contentDescription = null
            } else {
                view.contentDescription = when {
                    state == null -> null
                    clipText.isNullOrBlank() -> state
                    else -> view.context.getString(R.string.clipboard_clip_state, clipText, state)
                }
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                keyEventListener.onKeyDown(view.tag as Long)
            }
            return false
        }

        override fun onClick(view: View) {
            val id = view.tag as Long
            if (selectMode) toggleSelection(id)
            else keyEventListener.onKeyUp(id)
        }

        override fun onLongClick(view: View): Boolean {
            if (selectMode) return true
            clipboardHistoryManager?.toggleClipPinned(view.tag as Long)
            return true
        }
    }
}
