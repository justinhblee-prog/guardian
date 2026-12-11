package com.guardian.adblock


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
        0xFFF5F7FA.toInt(),
        0xFF1C2734.toInt(),
        0xFF087F68.toInt()
    ),
    BLACK(
        "black",
        "블랙",
        "검정 배경 · 밝은 글자",
        0xFF000000.toInt(),
        0xFFF5F5F5.toInt(),
        0xFF62E6B4.toInt()
    ),
    GUARDIAN(
        "guardian",
        "Guardian 기본",
        "기존 에메랄드 · 블루 디자인",
        0xFF0A101E.toInt(),
        0xFFF1F6FF.toInt(),
        0xFF48DCAE.toInt()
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
    val selectionSurface: Int,
    val accent: Int,
    val muted: Int,
    val text: Int,
    val danger: Int
) {
    companion object {
        fun forTheme(theme: GuardianTheme): GuardianThemePalette = when (theme) {
            GuardianTheme.WHITE -> GuardianThemePalette(
                background = 0xFFF5F7FA.toInt(),
                panel = 0xFFFFFFFF.toInt(),
                panelElevated = 0xFFE8EDF3.toInt(),
                inputSurface = 0xFFF0F3F7.toInt(),
                inputStroke = 0xFFBEC9D6.toInt(),
                selectionSurface = 0xFF087F68.toInt(),
                accent = 0xFF087F68.toInt(),
                muted = 0xFF536171.toInt(),
                text = 0xFF19232F.toInt(),
                danger = 0xFFBE2A37.toInt()
            )
            GuardianTheme.BLACK -> GuardianThemePalette(
                background = 0xFF000000.toInt(),
                panel = 0xFF0F0F0F.toInt(),
                panelElevated = 0xFF1B1B1B.toInt(),
                inputSurface = 0xFF242424.toInt(),
                inputStroke = 0xFF535353.toInt(),
                selectionSurface = 0xFF202020.toInt(),
                accent = 0xFF62E6B4.toInt(),
                muted = 0xFFB5B5B5.toInt(),
                text = 0xFFF6F6F6.toInt(),
                danger = 0xFFFF707D.toInt()
            )
            GuardianTheme.GUARDIAN -> GuardianThemePalette(
                background = 0xFF0A101E.toInt(),
                panel = 0xFF141D30.toInt(),
                panelElevated = 0xFF1B273D.toInt(),
                inputSurface = 0xFF273851.toInt(),
                inputStroke = 0xFF4B607E.toInt(),
                selectionSurface = 0xFF275352.toInt(),
                accent = 0xFF48DCAE.toInt(),
                muted = 0xFF97A6BE.toInt(),
                text = 0xFFF1F6FF.toInt(),
                danger = 0xFFFF707D.toInt()
            )
        }

        /** Uses dark readable lettering on white surfaces and white lettering on dark themes. */
        fun companyWordmarkColor(theme: GuardianTheme): Int =
            if (theme == GuardianTheme.WHITE) forTheme(theme).text else 0xFFFFFFFF.toInt()
    }
}
