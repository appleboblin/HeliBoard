// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.zhuyin

import helium314.keyboard.settings.screens.reflowLicenceText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every excerpt below is copied from one of the bundled licence texts. The
 * stored files stay hard-wrapped; only the displayed copy is joined.
 */
class ZhuyinLicenceReflowTest {
    @Test
    fun joinsTheLinesOfAProseParagraph() {
        val text = lines(
            "Permission is hereby granted, free of charge, to any person obtaining a copy",
            "of this software and associated documentation files (the \"Software\"), to deal",
            "in the Software without restriction, including without limitation the rights",
            "to use, copy, modify, merge, publish, distribute, sublicense, and/or sell",
            "copies of the Software, and to permit persons to whom the Software is",
            "furnished to do so, subject to the following conditions:",
        )

        assertEquals(text.lines().joinToString(" "), reflowLicenceText(text))
    }

    @Test
    fun keepsBlankLinesBetweenParagraphs() {
        val text = lines(
            "The above copyright notice and this permission notice shall be included in all",
            "copies or substantial portions of the Software.",
            "",
            "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR",
            "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,",
        )

        assertEquals(
            lines(
                "The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.",
                "",
                "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun keepsNumberedListItems() {
        val text = lines(
            "   4. Redistribution. You may reproduce and distribute copies of the",
            "      Work or Derivative Works thereof in any medium, with or without",
            "      modifications, and in Source or Object form, provided that You",
            "      meet the following conditions:",
            "",
            "   5. Submission of Contributions. Unless You explicitly state otherwise,",
            "      any Contribution intentionally submitted for inclusion in the Work",
        )

        assertEquals(
            lines(
                "   4. Redistribution. You may reproduce and distribute copies of the Work or Derivative Works thereof in any medium, with or without modifications, and in Source or Object form, provided that You meet the following conditions:",
                "",
                "   5. Submission of Contributions. Unless You explicitly state otherwise, any Contribution intentionally submitted for inclusion in the Work",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun keepsLetteredListItems() {
        val text = lines(
            "      (a) You must give any other recipients of the Work or",
            "          Derivative Works a copy of this License; and",
            "",
            "      (b) You must cause any modified files to carry prominent notices",
            "          stating that You changed the files; and",
        )

        assertEquals(
            lines(
                "      (a) You must give any other recipients of the Work or Derivative Works a copy of this License; and",
                "",
                "      (b) You must cause any modified files to carry prominent notices stating that You changed the files; and",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun keepsIndentedBlocksAndUrls() {
        val text = lines(
            "McBopomofo's BPMFMappings.txt, used by tools/merge_mcbopomofo_dictionary.py to add",
            "phrase readings to zhuyin_cedict.tsv, was originally simplified from tsi.src of",
            "libtabe and subsequently modified (see McBopomofo Source/Data/README.md at commit",
            "14f672cd9296deb4ff87034b05003b15a1e796f5).",
            "",
            "Debian's libtabe record also lists:",
            "  Copyright 1996 Chih-Hao Tsai @ Beckman Institute, University of Illinois",
            "",
            "Sources:",
            "  https://sources.debian.org/src/libtabe/0.2.6-1.2/COPYING/",
            "  https://sources.debian.org/src/libtabe/0.2.6-1.2/debian/copyright/",
            "  (debian/copyright reproduces the libtabe 0.2.5 COPYING file)",
        )

        assertEquals(
            lines(
                "McBopomofo's BPMFMappings.txt, used by tools/merge_mcbopomofo_dictionary.py to add phrase readings to zhuyin_cedict.tsv, was originally simplified from tsi.src of libtabe and subsequently modified (see McBopomofo Source/Data/README.md at commit 14f672cd9296deb4ff87034b05003b15a1e796f5).",
                "",
                "Debian's libtabe record also lists:",
                "  Copyright 1996 Chih-Hao Tsai @ Beckman Institute, University of Illinois",
                "",
                "Sources:",
                "  https://sources.debian.org/src/libtabe/0.2.6-1.2/COPYING/",
                "  https://sources.debian.org/src/libtabe/0.2.6-1.2/debian/copyright/",
                "  (debian/copyright reproduces the libtabe 0.2.5 COPYING file)",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun keepsCentredLines() {
        val text = lines(
            "                                 Apache License",
            "                           Version 2.0, January 2004",
            "                        http://www.apache.org/licenses/",
            "",
            "      \"License\" shall mean the terms and conditions for use, reproduction,",
            "      and distribution as defined by Sections 1 through 9 of this document.",
        )

        assertEquals(
            lines(
                "                                 Apache License",
                "                           Version 2.0, January 2004",
                "                        http://www.apache.org/licenses/",
                "",
                "      \"License\" shall mean the terms and conditions for use, reproduction, and distribution as defined by Sections 1 through 9 of this document.",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun keepsMarkdownHeadings() {
        val text = lines(
            "# Notices",
            "",
            "zhuyin-engine is the Zhuyin engine for the owner's keyboard, as a standalone",
            "Kotlin library. Its code is Apache-2.0; see `LICENSE`. This file lists the",
            "third-party code and data it contains and where each came from.",
        )

        assertEquals(
            lines(
                "# Notices",
                "",
                "zhuyin-engine is the Zhuyin engine for the owner's keyboard, as a standalone Kotlin library. Its code is Apache-2.0; see `LICENSE`. This file lists the third-party code and data it contains and where each came from.",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun keepsMetadataLinesApart() {
        val text = lines(
            "Source: CC-CEDICT from MDBG Chinese Dictionary",
            "CC-CEDICT: Community maintained free Chinese-English dictionary, published by MDBG.",
            "Referenced works: CEDICT - Copyright (C) 1997, 1998 Paul Andrew Denisowski",
            "Download: https://www.mdbg.net/chinese/export/cedict/cedict_1_0_ts_utf-8_mdbg.txt.gz",
            "Retrieved: 2026-09-23",
            "SHA-256: 98c1a804e9ecf103494c85c18300dcd792acced9d238350ebcd84297e77a2c30",
        )

        assertEquals(text, reflowLicenceText(text))
    }

    @Test
    fun showsCommentBlocksAsJoinedParagraphsWithoutMarkers() {
        val text = lines(
            "/*",
            " * Copyrighy (c) 1999 TaBE Project. All rights reserved.",
            " * Copyright (c) 1999 Pai-Hsiang Hsiao. All rights reserved.",
            " *",
            " * Redistribution and use in source and binary forms, with or without",
            " * modification, are permitted provided that the following conditions",
            " * are met:",
            " */",
        )

        assertEquals(
            lines(
                "Copyrighy (c) 1999 TaBE Project. All rights reserved. Copyright (c) 1999 Pai-Hsiang Hsiao. All rights reserved.",
                "",
                "Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun keepsNumberedItemsInsideCommentBlocks() {
        val text = lines(
            "/*",
            " * 1. Redistributions of source code must retain the above copyright",
            " *    notice, this list of conditions and the following disclaimer.",
            " * 2. Redistributions in binary form must reproduce the above copyright",
            " *    notice, this list of conditions and the following disclaimer in the",
            " *    documentation and/or other materials provided with the distribution.",
            " */",
        )

        assertEquals(
            lines(
                "1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.",
                "2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun keepsCommentTextApartFromTheLinesAroundIt() {
        val text = lines(
            "Prose before the comment.",
            "/*",
            " * Comment paragraph.",
            " */",
            "Prose after the comment.",
        )

        assertEquals(
            lines(
                "Prose before the comment.",
                "Comment paragraph.",
                "Prose after the comment.",
            ),
            reflowLicenceText(text),
        )
    }

    @Test
    fun leavesIrregularCommentBlocksAlone() {
        val text = lines(
            "/*",
            " * A starred line.",
            "A line without a star.",
            " * Another starred line.",
            " */",
        )

        assertEquals(text, reflowLicenceText(text))
    }

    @Test
    fun reflowsTheWholeLibtabeLicenceWithoutMarkers() {
        val reflowed = reflowLicenceText(File("../zhuyin-engine/data/libtabe_LICENSE.txt").readText()).lines()

        assertFalse(reflowed.any { it.trimStart().startsWith("*") }, "comment markers")
        assertFalse(reflowed.contains("/*"), "opening markers")
        assertFalse(reflowed.contains("*/"), "closing markers")
        assertTrue(
            reflowed.contains(
                "Copyrighy (c) 1999 TaBE Project. All rights reserved. Copyright (c) 1999 Pai-Hsiang Hsiao. All rights reserved."
            )
        )
        assertTrue(
            reflowed.contains(
                "1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer."
            )
        )
        assertTrue(
            reflowed.contains(
                "3. All advertising materials mentioning features or use of this software must display the following acknowledgement: This product includes software developed by Pai-Hsiang Hsiao and contributors for TaBE Project"
            )
        )
        assertTrue(
            reflowed.contains(
                "Copyright (c) 1999 Computer Systems and Communication Lab, Institute of Information Science, Academia Sinica. All rights reserved."
            )
        )
        assertTrue(
            reflowed.any {
                it.startsWith("THIS SOFTWARE IS PROVIDED BY THE AUTHOR AND CONTRIBUTORS ``AS IS'' AND") &&
                    it.endsWith("SUCH DAMAGE.")
            }
        )
    }

    @Test
    fun joinsTheWholeApacheLicenceWithoutLosingItsStructure() {
        val text = File("../zhuyin-engine/LICENSE").readText()
        val reflowed = reflowLicenceText(text).lines()

        assertEquals(text.lines().count { it.isBlank() }, reflowed.count { it.isBlank() }, "blank lines")
        assertTrue(reflowed.contains("   1. Definitions."))
        assertTrue(
            reflowed.contains(
                "   4. Redistribution. You may reproduce and distribute copies of the Work or Derivative Works thereof in any medium, with or without modifications, and in Source or Object form, provided that You meet the following conditions:"
            )
        )
        assertTrue(
            reflowed.contains(
                "      (a) You must give any other recipients of the Work or Derivative Works a copy of this License; and"
            )
        )
        assertTrue(reflowed.contains("                                 Apache License"))
        assertFalse(reflowed.contains("      \"License\" shall mean the terms and conditions for use, reproduction,"))
    }

    @Test
    fun joinsTheWholeNoticeWithoutMergingBullets() {
        val text = File("../zhuyin-engine/NOTICE").readText()
        val reflowed = reflowLicenceText(text).lines()

        assertEquals(text.lines().count { it.isBlank() }, reflowed.count { it.isBlank() }, "blank lines")
        assertTrue(reflowed.contains("- Repository: https://github.com/RaibowSky/dynamic-zhuyin-keyboard"))
        assertTrue(
            reflowed.contains(
                "  - Licence file: `data/McBopomofo_LICENSE.txt`, also reproduced in `data/zhuyin_cedict_LICENSE.txt`"
            )
        )
        assertTrue(
            reflowed.contains(
                "The likely continuations of a committed word. It is derived from the same McBopomofo `phrase.occ` (MIT, same commit) by `tools/build_next_word_table.py`."
            )
        )
    }
}

private fun lines(vararg lines: String): String = lines.joinToString("\n")
