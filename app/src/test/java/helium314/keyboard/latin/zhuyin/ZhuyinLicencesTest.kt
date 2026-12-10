package helium314.keyboard.latin.zhuyin

import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.App
import helium314.keyboard.settings.screens.ZhuyinLicences
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ZhuyinLicencesTest {
    private val context = ApplicationProvider.getApplicationContext<App>()

    @Test
    fun everyEntryHasItsOwnTextAndLink() {
        assertEquals(4, ZhuyinLicences.entries.size)
        ZhuyinLicences.entries.forEach { entry ->
            assertTrue(entry.assets.isNotEmpty(), "${entry.id} has no licence text")
            assertTrue(entry.links.isNotEmpty(), "${entry.id} has no link")
        }
    }

    @Test
    fun listsTheEngineNoticesAndDataLicences() {
        assertEquals(
            setOf(
                "zhuyin-engine/NOTICE",
                "zhuyin-engine/LICENSE",
                "zhuyin-engine/data/zhuyin_cedict_LICENSE.txt",
                "zhuyin-engine/data/McBopomofo_LICENSE.txt",
                "zhuyin-engine/data/libtabe_LICENSE.txt",
            ),
            ZhuyinLicences.entries.flatMap { entry -> entry.assets.map { it.sourcePath } }.toSet()
        )
    }

    @Test
    fun shippedCopiesMatchTheEngineExactly() {
        ZhuyinLicences.entries.flatMap { it.assets }.forEach { asset ->
            val expected = File("../${asset.sourcePath}").readBytes()
            val actual = context.assets.open(asset.assetPath).readBytes()
            assertContentEquals(expected, actual, asset.assetPath)
        }
    }
}
