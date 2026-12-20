package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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
        assertEquals(0xFF000000.toInt(), GuardianThemePalette.forTheme(GuardianTheme.BLACK).background)
        assertEquals(0xFFFFFFFF.toInt(), GuardianThemePalette.forTheme(GuardianTheme.WHITE).panel)
        assertEquals(0xFF0F172A.toInt(), GuardianThemePalette.forTheme(GuardianTheme.WHITE).text)
    }

    @Test fun selectedSettingsSurfaceIsThemeAwareAndReadable() {
        val white = GuardianThemePalette.forTheme(GuardianTheme.WHITE)
        val black = GuardianThemePalette.forTheme(GuardianTheme.BLACK)
        val guardian = GuardianThemePalette.forTheme(GuardianTheme.GUARDIAN)
        assertEquals(0xFF15803D.toInt(), white.selectionSurface)
        assertEquals(0xFF14532D.toInt(), black.selectionSurface)
        assertEquals(0xFF14532D.toInt(), guardian.selectionSurface)
        assertNotEquals(white.selectionSurface, white.background)
        assertNotEquals(white.selectionSurface, white.text)
        assertEquals(0xFF0F172A.toInt(), white.text)
    }

    @Test fun companyWordmarkMaintainsContrastAcrossThemes() {
        assertEquals(0xFF0F172A.toInt(), GuardianThemePalette.companyWordmarkColor(GuardianTheme.WHITE))
        assertEquals(0xFFFFFFFF.toInt(), GuardianThemePalette.companyWordmarkColor(GuardianTheme.BLACK))
        assertEquals(0xFFFFFFFF.toInt(), GuardianThemePalette.companyWordmarkColor(GuardianTheme.GUARDIAN))
    }

    @Test fun darkPaletteUsesRedesignedNavyAndGreen() {
        val palette = GuardianThemePalette.forTheme(GuardianTheme.GUARDIAN)
        assertEquals(0xFF0F172A.toInt(), palette.background)
        assertEquals(0xFF22C55E.toInt(), palette.accent)
        assertEquals(0xFFF8FAFC.toInt(), palette.text)
    }

    @Test fun themesAreOrderedAndLabelledAsDarkLightOled() {
        assertEquals(
            listOf("라이트", "OLED 블랙", "다크"),
            GuardianTheme.values().map { it.label }
        )
    }

    @Test fun bodyTextAndMutedTextMeetWcagAaOnEveryThemeSurface() {
        GuardianTheme.values().forEach { theme ->
            val p = GuardianThemePalette.forTheme(theme)
            listOf(p.background, p.panel, p.panelElevated).forEach { surface ->
                assertTrue("text on surface ${theme.storageName}", contrast(p.text, surface) >= 4.5)
                assertTrue("muted on surface ${theme.storageName}", contrast(p.muted, surface) >= 4.5)
                assertTrue("danger on surface ${theme.storageName}", contrast(p.danger, surface) >= 4.5)
            }
            assertTrue("accent on background ${theme.storageName}", contrast(p.accent, p.background) >= 3.0)
        }
    }

    private fun luminance(color: Int): Double {
        fun channel(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel((color shr 16) and 0xFF) +
            0.7152 * channel((color shr 8) and 0xFF) +
            0.0722 * channel(color and 0xFF)
    }

    private fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}
