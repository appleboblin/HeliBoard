// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import helium314.keyboard.latin.utils.Theme
import helium314.keyboard.settings.screens.ZhuyinTestScreen

/** Debug-only host for [ZhuyinTestScreen], launchable directly with adb. */
class ZhuyinTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Theme {
                ZhuyinTestScreen { finish() }
            }
        }
    }
}
