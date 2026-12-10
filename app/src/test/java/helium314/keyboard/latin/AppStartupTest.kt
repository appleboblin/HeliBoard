// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.settings.Settings
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * App.onCreate must initialize Settings itself, before it starts the parallel setup jobs.
 * Loading SettingsSubtype reads Settings' context, so a job that gets there first crashes
 * the process with a NullPointerException (issue #63).
 *
 * Mockito's static mock only records calls from the thread that created it, so the old
 * ordering, where Settings.init runs in a Dispatchers.Default worker, leaves the list empty.
 */
@RunWith(RobolectricTestRunner::class)
class AppStartupTest {
    @Test
    fun settingsInitRunsBeforeTheParallelJobsStart() {
        val initThreads = mutableListOf<Thread>()
        Mockito.mockStatic(Settings::class.java, Mockito.CALLS_REAL_METHODS).use { settings ->
            settings.`when`<Unit> { Settings.init(Mockito.any(Context::class.java)) }
                .thenAnswer { initThreads.add(Thread.currentThread()); Unit }

            // The test application has already started once; run the startup again with
            // Settings.init recorded. On the old ordering it runs on a Dispatchers.Default
            // worker, on the fixed one on this thread, before any job is launched.
            ApplicationProvider.getApplicationContext<App>().onCreate()
        }

        assertEquals(
            listOf(Thread.currentThread()),
            initThreads,
            "Settings.init must run in App.onCreate itself, not in the parallel jobs"
        )
    }
}
