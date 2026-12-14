package com.guardian.adblock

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
        assertEquals(0xFF111820.toInt(), GuardianThemePalette.forTheme(GuardianTheme.BLACK).background)
        assertEquals(0xFFFFFFFF.toInt(), GuardianThemePalette.forTheme(GuardianTheme.WHITE).panel)
        assertEquals(0xFF18212B.toInt(), GuardianThemePalette.forTheme(GuardianTheme.WHITE).text)
    }

    @Test fun selectedSettingsSurfaceIsThemeAwareAndReadable() {
        val white = GuardianThemePalette.forTheme(GuardianTheme.WHITE)
        val black = GuardianThemePalette.forTheme(GuardianTheme.BLACK)
        val guardian = GuardianThemePalette.forTheme(GuardianTheme.GUARDIAN)
        assertEquals(0xFF087F68.toInt(), white.selectionSurface)
        assertEquals(0xFF29443F.toInt(), black.selectionSurface)
        assertEquals(0xFF275352.toInt(), guardian.selectionSurface)
        assertNotEquals(white.selectionSurface, white.background)
        assertNotEquals(white.selectionSurface, white.text)
        assertEquals(0xFF18212B.toInt(), white.text)
    }

    @Test fun companyWordmarkMaintainsContrastAcrossThemes() {
        assertEquals(0xFFFFFFFF.toInt(), GuardianThemePalette.companyWordmarkColor(GuardianTheme.WHITE))
        assertEquals(0xFFFFFFFF.toInt(), GuardianThemePalette.companyWordmarkColor(GuardianTheme.BLACK))
        assertEquals(0xFFFFFFFF.toInt(), GuardianThemePalette.companyWordmarkColor(GuardianTheme.GUARDIAN))
    }

    @Test fun guardianPalettePreservesCurrentBrandColors() {
        val palette = GuardianThemePalette.forTheme(GuardianTheme.GUARDIAN)
        assertEquals(0xFF0A101E.toInt(), palette.background)
        assertEquals(0xFF48DCAE.toInt(), palette.accent)
        assertEquals(0xFFF1F6FF.toInt(), palette.text)
    }
}
