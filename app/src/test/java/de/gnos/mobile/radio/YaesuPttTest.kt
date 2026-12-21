package de.gnos.mobile.radio

import org.junit.Assert.assertEquals
import org.junit.Test

class YaesuPttTest {
    @Test
    fun catTxBefehleSindWieYaesuCat() {
        assertEquals("TX1;", Yaesu991aPtt.catTxCommand(true))
        assertEquals("TX0;", Yaesu991aPtt.catTxCommand(false))
    }
}
