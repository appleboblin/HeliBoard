// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.core.util.TypedValueCompat
import kotlin.math.ceil
import kotlin.math.max

/**
 * Gives the clipboard header's buttons a touch target of at least 48 dp without changing
 * their layout or the header's height. Touches outside a button's own bounds are forwarded
 * to the nearest button's expanded target.
 */
internal class ClipboardHeaderTouchDelegate(
        private val host: ViewGroup,
        private val visibleButtons: () -> List<View>
) {
    private val minTouchSizePx = ceil(
        TypedValueCompat.dpToPx(MIN_TOUCH_TARGET_DP, host.resources.displayMetrics)
    ).toInt()
    private val touchSlop = ViewConfiguration.get(host.context).scaledTouchSlop
    private var activeTarget: View? = null
    private var activeSlopBounds: Rect? = null

    /** The visible header buttons paired with their expanded touch targets in host coordinates. */
    fun touchTargets(): List<Pair<View, Rect>> =
        visibleButtons().map { it to expandedTouchBounds(it) }

    /** Sends [event] to an expanded header target when the point is outside every button's bounds. */
    fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            clearActive()
            val x = event.x.toInt()
            val y = event.y.toInt()
            var selected: Pair<View, Rect>? = null
            var bestDistance = Float.MAX_VALUE
            for ((view, bounds) in touchTargets()) {
                if (!bounds.contains(x, y)) continue
                // Touches on a button itself are dispatched normally.
                if (actualBounds(view).contains(x, y)) return false
                val dx = x - bounds.exactCenterX()
                val dy = y - bounds.exactCenterY()
                val distance = dx * dx + dy * dy
                if (selected == null || distance < bestDistance) {
                    selected = view to bounds
                    bestDistance = distance
                }
            }
            val (target, bounds) = selected ?: return false
            activeTarget = target
            activeSlopBounds = Rect(bounds).apply { inset(-touchSlop, -touchSlop) }
            val handled = forward(event, target, hit = true)
            if (!handled) clearActive()
            return handled
        }
        val target = activeTarget ?: return false
        val slopBounds = activeSlopBounds
        val hit = action == MotionEvent.ACTION_CANCEL ||
                slopBounds?.contains(event.x.toInt(), event.y.toInt()) == true
        forward(event, target, hit)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) clearActive()
        return true
    }

    private fun expandedTouchBounds(view: View): Rect {
        val rect = actualBounds(view)
        val targetWidth = max(rect.width(), minTouchSizePx)
        val targetHeight = max(rect.height(), minTouchSizePx)
        val left = rect.left - (targetWidth - rect.width()) / 2
        val top = rect.top - (targetHeight - rect.height()) / 2
        rect.set(left, top, left + targetWidth, top + targetHeight)
        // Keep the target inside the host so it can receive touches; the header is at the top edge,
        // so its vertical expansion grows down into the card list (or the toolbar row when open).
        if (rect.right > host.width) rect.offset(host.width - rect.right, 0)
        if (rect.left < 0) rect.offset(-rect.left, 0)
        if (rect.bottom > host.height) rect.offset(0, host.height - rect.bottom)
        if (rect.top < 0) rect.offset(0, -rect.top)
        return rect
    }

    private fun actualBounds(view: View): Rect {
        val rect = Rect(0, 0, view.width, view.height)
        host.offsetDescendantRectToMyCoords(view, rect)
        return rect
    }

    private fun forward(event: MotionEvent, target: View, hit: Boolean): Boolean {
        val forwarded = MotionEvent.obtain(event)
        try {
            if (hit) {
                forwarded.setLocation(target.width / 2f, target.height / 2f)
            } else {
                forwarded.setLocation(-2f * touchSlop, -2f * touchSlop)
            }
            return target.dispatchTouchEvent(forwarded)
        } finally {
            forwarded.recycle()
        }
    }

    private fun clearActive() {
        activeTarget = null
        activeSlopBounds = null
    }

    private companion object {
        const val MIN_TOUCH_TARGET_DP = 48f
    }
}
