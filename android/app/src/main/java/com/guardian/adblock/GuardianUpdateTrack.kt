package com.guardian.adblock

/** Independent product/update tracks; these are not the stable/beta/dev release channels. */
internal enum class GuardianUpdateTrack(val label: String) {
    FREE("FREE · 무료판"),
    LICENSE("LICENSE · 라이선스"),
    PREMIUM("PREMIUM · 프리미엄");

    companion object {
        val all: List<GuardianUpdateTrack> = values().toList()
        fun fromName(value: String?): GuardianUpdateTrack =
            values().firstOrNull { it.name == value?.uppercase() } ?: FREE
    }
}
