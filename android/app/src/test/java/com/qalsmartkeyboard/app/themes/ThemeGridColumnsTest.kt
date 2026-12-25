package com.qalsmartkeyboard.app.themes

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeGridColumnsTest {
    @Test fun aPhoneKeepsThreeColumns() {
        assertEquals(3, themeGridColumns(328.dp)) // a 360 dp phone minus the side padding
        assertEquals(3, themeGridColumns(380.dp))
    }

    @Test fun aTabletUsesMoreColumnsUpToSix() {
        assertEquals(3, themeGridColumns(688.dp)) // a 10" tablet upright, beside the rail
        assertEquals(5, themeGridColumns(1168.dp)) // the same tablet sideways
        assertEquals(6, themeGridColumns(2400.dp))
    }
}
