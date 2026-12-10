// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import androidx.annotation.StringRes
import helium314.keyboard.latin.R

const val ZhuyinLicencesDestination = "zhuyin_licences"

data class ZhuyinLicenceAsset(
    val assetPath: String,
    val sourcePath: String,
)

data class ZhuyinLicenceLink(
    @StringRes val label: Int,
    val url: String,
)

data class ZhuyinLicence(
    val id: String,
    @StringRes val title: Int,
    @StringRes val licence: Int,
    val assets: List<ZhuyinLicenceAsset>,
    val links: List<ZhuyinLicenceLink>,
)

/**
 * The Zhuyin notices and data licences, with the engine file each shipped copy
 * comes from. [helium314.keyboard.latin.zhuyin.ZhuyinLicencesTest] compares
 * the copies with those files, so the text is never reworded here.
 */
object ZhuyinLicences {
    private const val ENGINE_NOTICE = "zhuyin/NOTICE"
    private const val ENGINE_LICENSE = "zhuyin/ZHUYIN_ENGINE_LICENSE.txt"
    private const val CEDICT_LICENSE = "zhuyin/zhuyin_cedict_LICENSE.txt"
    private const val MCBOPOMOFO_LICENSE = "zhuyin/McBopomofo_LICENSE.txt"
    private const val LIBTABE_LICENSE = "zhuyin/libtabe_LICENSE.txt"

    val entries = listOf(
        ZhuyinLicence(
            id = "engine",
            title = R.string.zhuyin_licence_engine_title,
            licence = R.string.zhuyin_licence_apache,
            assets = listOf(
                ZhuyinLicenceAsset(ENGINE_NOTICE, "zhuyin-engine/NOTICE"),
                ZhuyinLicenceAsset(ENGINE_LICENSE, "zhuyin-engine/LICENSE"),
            ),
            links = listOf(
                ZhuyinLicenceLink(
                    R.string.zhuyin_licence_engine_link,
                    "https://github.com/appleboblin/zhuyin-engine"
                ),
                ZhuyinLicenceLink(
                    R.string.zhuyin_licence_dynamic_link,
                    "https://github.com/RaibowSky/dynamic-zhuyin-keyboard"
                ),
            ),
        ),
        ZhuyinLicence(
            id = "cedict",
            title = R.string.zhuyin_licence_cedict_title,
            licence = R.string.zhuyin_licence_cc_by_sa,
            assets = listOf(
                ZhuyinLicenceAsset(CEDICT_LICENSE, "zhuyin-engine/data/zhuyin_cedict_LICENSE.txt"),
            ),
            links = listOf(
                ZhuyinLicenceLink(R.string.zhuyin_licence_cedict_link, "https://cc-cedict.org/"),
            ),
        ),
        ZhuyinLicence(
            id = "mcbopomofo",
            title = R.string.zhuyin_licence_mcbopomofo_title,
            licence = R.string.zhuyin_licence_mit,
            assets = listOf(
                ZhuyinLicenceAsset(MCBOPOMOFO_LICENSE, "zhuyin-engine/data/McBopomofo_LICENSE.txt"),
            ),
            links = listOf(
                ZhuyinLicenceLink(
                    R.string.zhuyin_licence_mcbopomofo_link,
                    "https://github.com/openvanilla/McBopomofo"
                ),
            ),
        ),
        ZhuyinLicence(
            id = "libtabe",
            title = R.string.zhuyin_licence_libtabe_title,
            licence = R.string.zhuyin_licence_bsd,
            assets = listOf(
                ZhuyinLicenceAsset(LIBTABE_LICENSE, "zhuyin-engine/data/libtabe_LICENSE.txt"),
            ),
            links = listOf(
                ZhuyinLicenceLink(
                    R.string.zhuyin_licence_libtabe_link,
                    "https://sources.debian.org/src/libtabe/0.2.6-1.2/COPYING/"
                ),
            ),
        ),
    )
}
