// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa

import kotlin.test.Test
import kotlin.test.assertEquals

class RobolectricConfigTest {

    @Test
    fun androidRuntimesUseTheCanonicalMavenCentralHost() {
        assertEquals(
            "https://repo.maven.apache.org/maven2",
            System.getProperty("robolectric.dependency.repo.url"),
        )
    }
}
