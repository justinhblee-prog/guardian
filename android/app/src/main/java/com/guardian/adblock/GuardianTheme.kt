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
        "라이트",
        "밝은 배경 · 어두운 글자",
        0xFFF1F5F9.toInt(),
        0xFF0F172A.toInt(),
        0xFF15803D.toInt()
    ),
    BLACK(
        "black",
        "OLED 블랙",
        "순수 검정 배경 · OLED 절전",
        0xFF000000.toInt(),
        0xFFF8FAFC.toInt(),
        0xFF4ADE80.toInt()
    ),
    GUARDIAN(
        "guardian",
        "다크",
        "Guardian 기본 · 네이비 배경",
        0xFF0F172A.toInt(),
        0xFFF8FAFC.toInt(),
        0xFF22C55E.toInt()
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
                background = 0xFFF1F5F9.toInt(),
                panel = 0xFFFFFFFF.toInt(),
                panelElevated = 0xFFE2E8F0.toInt(),
                inputSurface = 0xFFF1F5F9.toInt(),
                inputStroke = 0xFFCBD5E1.toInt(),
                selectionSurface = 0xFF15803D.toInt(),
                accent = 0xFF15803D.toInt(),
                muted = 0xFF475569.toInt(),
                text = 0xFF0F172A.toInt(),
                danger = 0xFFB91C1C.toInt()
            )
            GuardianTheme.BLACK -> GuardianThemePalette(
                background = 0xFF000000.toInt(),
                panel = 0xFF0B0F17.toInt(),
                panelElevated = 0xFF161C28.toInt(),
                inputSurface = 0xFF111827.toInt(),
                inputStroke = 0xFF334155.toInt(),
                selectionSurface = 0xFF14532D.toInt(),
                accent = 0xFF4ADE80.toInt(),
                muted = 0xFFA3AEC2.toInt(),
                text = 0xFFF8FAFC.toInt(),
                danger = 0xFFFCA5A5.toInt()
            )
            GuardianTheme.GUARDIAN -> GuardianThemePalette(
                background = 0xFF0F172A.toInt(),
                panel = 0xFF192134.toInt(),
                panelElevated = 0xFF222E45.toInt(),
                inputSurface = 0xFF1E293B.toInt(),
                inputStroke = 0xFF475569.toInt(),
                selectionSurface = 0xFF14532D.toInt(),
                accent = 0xFF22C55E.toInt(),
                muted = 0xFF94A3B8.toInt(),
                text = 0xFFF8FAFC.toInt(),
                danger = 0xFFF87171.toInt()
            )
        }

        /** Uses dark readable lettering on white surfaces and white lettering on dark themes. */
        fun companyWordmarkColor(theme: GuardianTheme): Int =
            if (theme == GuardianTheme.WHITE) forTheme(theme).text else 0xFFFFFFFF.toInt()
    }
}
