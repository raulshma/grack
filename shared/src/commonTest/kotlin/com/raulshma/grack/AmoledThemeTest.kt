package com.raulshma.grack

import androidx.compose.ui.graphics.toArgb
import com.raulshma.grack.core.designsystem.AmoledPalette
import com.raulshma.grack.core.designsystem.isAmoledActive
import com.raulshma.grack.core.model.TerminalAppearance
import com.raulshma.grack.core.model.TerminalThemePreset
import com.raulshma.grack.core.model.ThemeVariant
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.effectivePreset
import com.raulshma.grack.core.model.selectingThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AmoledThemeTest {

    @Test
    fun obsidianUsesTrueBlackRampWithHairlineSeparation() {
        assertEquals(0xFF000000.toInt(), AmoledPalette.Background.toArgb())
        assertEquals(0xFF000000.toInt(), AmoledPalette.Surface.toArgb())
        assertEquals(0xFF0A0A0A.toInt(), AmoledPalette.ElevatedSurface.toArgb())
        assertEquals(0xFF121212.toInt(), AmoledPalette.ContainerSurface.toArgb())
        assertEquals(0x14FFFFFF.toInt(), AmoledPalette.Border.toArgb())
    }

    @Test
    fun obsidianIsInertOutsideDarkMode() {
        assertTrue(isAmoledActive(ThemeVariant.AMOLED_OBSIDIAN, isDark = true))
        assertFalse(isAmoledActive(ThemeVariant.AMOLED_OBSIDIAN, isDark = false))
        assertFalse(isAmoledActive(ThemeVariant.DYNAMIC_SYSTEM, isDark = true))
        assertFalse(isAmoledActive(ThemeVariant.PRISMATIC_RACK, isDark = true))
    }

    @Test
    fun selectingObsidianSwitchesToDarkWithoutChangingOtherThemes() {
        val obsidian = UserPreferences(darkModeOverride = false).selectingThemeVariant(ThemeVariant.AMOLED_OBSIDIAN)
        assertEquals(ThemeVariant.AMOLED_OBSIDIAN, obsidian.themeVariant)
        assertEquals(true, obsidian.darkModeOverride)

        val other = UserPreferences(darkModeOverride = true)
            .selectingThemeVariant(ThemeVariant.PRISMATIC_RACK)
        assertEquals(true, other.darkModeOverride)
    }

    @Test
    fun terminalAutoPresetFollowsThemeButExplicitChoiceWins() {
        val auto = TerminalAppearance()
        assertEquals(TerminalThemePreset.AUTO, auto.themePreset)
        assertEquals(TerminalThemePreset.PRISMATIC, auto.effectivePreset(isAmoled = false))
        assertEquals(TerminalThemePreset.OBSIDIAN, auto.effectivePreset(isAmoled = true))
        assertEquals(0xFF000000, TerminalThemePreset.OBSIDIAN.backgroundArgb)

        val explicit = auto.copy(themePreset = TerminalThemePreset.DRACULA)
        assertEquals(TerminalThemePreset.DRACULA, explicit.effectivePreset(isAmoled = true))
    }
}
