// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictionary

import android.content.Context
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileFilter
import kotlin.test.Test

@RunWith(RobolectricTestRunner::class)
class ExpandableDictionaryUtilsTest {
    @Test
    fun initUpToDateDictsDoesNotThrowWhenFilesDirCannotBeListed() {
        // Before the first unlock, credential-encrypted storage is not available yet: filesDir
        // exists as a path, but listFiles returns null as it does for any unreadable directory.
        val unlistableDir = object : File("files") {
            override fun listFiles(filter: FileFilter?): Array<File>? = null
        }
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.filesDir).thenReturn(unlistableDir)

        ExpandableDictionaryUtils.initUpToDateDicts(context)
    }
}
