package com.guardian.adblock

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GuardianThemeTest {
    @Test fun defaultsUnknownAndMissingValuesToExistingGuardianTheme() {
        assertEquals(GuardianTheme.GUARDIAN, GuardianTheme.fromStoredName(null))
        assertEquals(GuardianTheme.GUARDIAN, GuardianTheme.fromStoredName("unknown"))
        assertEquals(GuardianTheme.GUARDIAN, GuardianTheme.fromStoredName("guardian"))
    }

    @Test fun restoresEachExplicitThemeChoice() {
        assertEquals(GuardianTheme.WHITE, GuardianTheme.fromStoredName("white"))
        assertEquals(GuardianTheme.BLACK, GuardianTheme.fromStoredName("black"))
    }

    @Test fun allThemesHaveDistinctBackgroundAndReadableTextContrast() {
        GuardianTheme.values().forEach { theme ->
            val palette = GuardianThemePalette.forTheme(theme)
            assertNotEquals("Text and background must differ for ${theme.storageName}", palette.background, palette.text)
            assertNotEquals("Input and panel surfaces must remain distinct for ${theme.storageName}", palette.panel, palette.inputSurface)
            assertNotEquals("Accent and text must remain distinct for ${theme.storageName}", palette.accent, palette.text)
        }
        assertEquals(Color.BLACK, GuardianThemePalette.forTheme(GuardianTheme.BLACK).background)
        assertEquals(Color.WHITE, GuardianThemePalette.forTheme(GuardianTheme.WHITE).panel)
    }

    @Test fun guardianPalettePreservesCurrentBrandColors() {
        val palette = GuardianThemePalette.forTheme(GuardianTheme.GUARDIAN)
        assertEquals(Color.rgb(10, 16, 30), palette.background)
        assertEquals(Color.rgb(72, 220, 174), palette.accent)
        assertEquals(Color.rgb(241, 246, 255), palette.text)
    }
}
