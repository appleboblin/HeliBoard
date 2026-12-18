// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import android.view.View
import androidx.core.content.edit
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.keyboard.clipboard.ClipboardAdapter
import helium314.keyboard.keyboard.clipboard.ClipboardLayoutParams
import helium314.keyboard.keyboard.clipboard.OnKeyEventListener
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Select-mode card descriptions on Android 10 and below, where stateDescription does not exist. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ClipboardLegacyAccessibilityTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var adapter: ClipboardAdapter

    @Before
    fun setUp() {
        context.prefs().edit { clear() }
        Settings.init(context)
        Settings.getInstance().loadSettings(context)
        adapter = ClipboardAdapter(
            ClipboardLayoutParams(context),
            object : OnKeyEventListener {
                override fun onKeyDown(clipId: Long) {}
                override fun onKeyUp(clipId: Long) {}
            }
        )
    }

    @After
    fun tearDown() {
        context.prefs().edit { clear() }
    }

    private fun cardFor(entry: ClipboardHistoryEntry): View {
        val parent = RecyclerView(context).apply { layoutManager = LinearLayoutManager(context) }
        val holder = adapter.onCreateViewHolder(parent, 0)
        holder.setContent(entry)
        return holder.itemView
    }

    @Test
    fun selectModeReadsClipTextAndStateOnAndroid10AndBelow() {
        val entry = ClipboardHistoryEntry(1L, 1L, false, "first clip", null, null)
        adapter.enterSelectMode()
        val card = cardFor(entry)
        assertEquals("first clip, not selected", card.contentDescription?.toString())

        card.performClick()
        assertEquals("first clip, selected", cardFor(entry).contentDescription?.toString())

        adapter.exitSelectMode()
        assertNull(cardFor(entry).contentDescription)
    }
}
