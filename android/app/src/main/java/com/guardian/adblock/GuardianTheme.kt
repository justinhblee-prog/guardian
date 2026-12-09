package com.guardian.adblock

import android.graphics.Color

enum class GuardianTheme(
    val storageName: String,
    val label: String,
    val description: String,
    val previewBackground: Int,
    val previewText: Int,
    val previewAccent: Int
) {
    WHITE(
        "white",
        "화이트",
        "밝은 배경 · 어두운 글자",
        Color.rgb(245, 247, 250),
        Color.rgb(28, 39, 52),
        Color.rgb(8, 127, 104)
    ),
    BLACK(
        "black",
        "블랙",
        "검정 배경 · 밝은 글자",
        Color.BLACK,
        Color.rgb(245, 245, 245),
        Color.rgb(98, 230, 180)
    ),
    GUARDIAN(
        "guardian",
        "Guardian 기본",
        "기존 에메랄드 · 블루 디자인",
        Color.rgb(10, 16, 30),
        Color.rgb(241, 246, 255),
        Color.rgb(72, 220, 174)
    );

    companion object {
        const val PREFERENCES = "guardian_ui_preferences"
        const val KEY_SELECTED = "selected_theme"

        fun fromStoredName(name: String?): GuardianTheme =
            values().firstOrNull { it.storageName == name } ?: GUARDIAN
    }
}

data class GuardianThemePalette(
    val background: Int,
    val panel: Int,
    val panelElevated: Int,
    val inputSurface: Int,
    val inputStroke: Int,
    val accent: Int,
    val muted: Int,
    val text: Int,
    val danger: Int
) {
    companion object {
        fun forTheme(theme: GuardianTheme): GuardianThemePalette = when (theme) {
            GuardianTheme.WHITE -> GuardianThemePalette(
                background = Color.rgb(245, 247, 250),
                panel = Color.WHITE,
                panelElevated = Color.rgb(232, 237, 243),
                inputSurface = Color.rgb(240, 243, 247),
                inputStroke = Color.rgb(190, 201, 214),
                accent = Color.rgb(8, 127, 104),
                muted = Color.rgb(83, 97, 113),
                text = Color.rgb(25, 35, 47),
                danger = Color.rgb(190, 42, 55)
            )
            GuardianTheme.BLACK -> GuardianThemePalette(
                background = Color.BLACK,
                panel = Color.rgb(15, 15, 15),
                panelElevated = Color.rgb(27, 27, 27),
                inputSurface = Color.rgb(36, 36, 36),
                inputStroke = Color.rgb(83, 83, 83),
                accent = Color.rgb(98, 230, 180),
                muted = Color.rgb(181, 181, 181),
                text = Color.rgb(246, 246, 246),
                danger = Color.rgb(255, 112, 125)
            )
            GuardianTheme.GUARDIAN -> GuardianThemePalette(
                background = Color.rgb(10, 16, 30),
                panel = Color.rgb(20, 29, 48),
                panelElevated = Color.rgb(27, 39, 61),
                inputSurface = Color.rgb(39, 56, 81),
                inputStroke = Color.rgb(75, 96, 126),
                accent = Color.rgb(72, 220, 174),
                muted = Color.rgb(151, 166, 190),
                text = Color.rgb(241, 246, 255),
                danger = Color.rgb(255, 112, 125)
            )
        }
    }
}
