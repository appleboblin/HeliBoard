// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.latin.ClipboardHistoryManager
import androidx.core.view.isVisible
import androidx.core.view.isInvisible

class ClipboardHistoryRecyclerView @JvmOverloads constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0
) : RecyclerView(context, attrs, defStyleAttr) {

    var placeholderView: View? = null
    val historyManager: ClipboardHistoryManager? get() = (adapter as? ClipboardAdapter?)?.clipboardHistoryManager

    /** Called after a right swipe on a text clip; the clip stays in the list. */
    var onEditClip: ((Long) -> Unit)? = null

    /** Directions allowed for a card at [position]: left deletes unpinned clips, right edits text clips. */
    internal fun swipeDirections(position: Int): Int {
        if (position < 0) return 0
        val clipboardAdapter = adapter as? ClipboardAdapter ?: return 0
        if (clipboardAdapter.selectMode) return 0
        if (position >= clipboardAdapter.itemCount) return 0
        val entry = historyManager?.getHistoryEntry(position) ?: return 0
        var directions = 0
        if (!entry.isPinned && historyManager?.canRemove(position) != false) {
            directions = directions or ItemTouchHelper.LEFT
        }
        if (entry.filename == null) {
            directions = directions or ItemTouchHelper.RIGHT
        }
        return directions
    }

    internal fun canSwipe(position: Int): Boolean {
        if (position < 0) return false
        val clipboardAdapter = adapter as? ClipboardAdapter ?: return false
        if (clipboardAdapter.selectMode) return false
        return historyManager?.canRemove(position) != false
    }

    internal fun performSwipe(position: Int, direction: Int) {
        if (position < 0) return
        val allowed = swipeDirections(position)
        if (allowed and direction == 0) {
            // A blocked swipe springs the card back.
            adapter?.notifyItemChanged(position)
            return
        }
        if (direction == ItemTouchHelper.RIGHT) {
            val entry = historyManager?.getHistoryEntry(position) ?: return
            if (entry.filename != null) {
                adapter?.notifyItemChanged(position)
                return
            }
            onEditClip?.invoke(entry.id)
            adapter?.notifyItemChanged(position)
        } else if (direction == ItemTouchHelper.LEFT) {
            if (!canSwipe(position)) {
                adapter?.notifyItemChanged(position)
                return
            }
            historyManager?.removeEntry(position)
            adapter?.notifyItemRemoved(position)
        }
    }

    @Suppress("unused")
    private val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
    ) {
        override fun onMove(recyclerView: RecyclerView, viewHolder: ViewHolder, target: ViewHolder) = false
        override fun getSwipeDirs(recyclerView: RecyclerView, viewHolder: ViewHolder): Int {
            return swipeDirections(viewHolder.absoluteAdapterPosition)
        }
        override fun onSwiped(viewHolder: ViewHolder, dir: Int) {
            performSwipe(viewHolder.absoluteAdapterPosition, dir)
        }
    }).attachToRecyclerView(this)

    private val adapterDataObserver: AdapterDataObserver = object : AdapterDataObserver() {
        override fun onChanged() {
            checkAdapterContentChange()
        }

        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
            checkAdapterContentChange()
        }

        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
            checkAdapterContentChange()
        }

        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
            checkAdapterContentChange()
        }
    }

    private fun checkAdapterContentChange() {
        if (placeholderView == null) return
        val adapterIsEmpty = adapter == null || adapter?.itemCount == 0
        if (isVisible && adapterIsEmpty) {
            placeholderView!!.visibility = VISIBLE
            visibility = INVISIBLE
        } else if (isInvisible && !adapterIsEmpty) {
            placeholderView!!.visibility = INVISIBLE
            visibility = VISIBLE
        }
    }

    override fun setAdapter(adapter: Adapter<*>?) {
        this.adapter?.unregisterAdapterDataObserver(adapterDataObserver)
        super.setAdapter(adapter)
        checkAdapterContentChange()
        adapter?.registerAdapterDataObserver(adapterDataObserver)
    }

}
