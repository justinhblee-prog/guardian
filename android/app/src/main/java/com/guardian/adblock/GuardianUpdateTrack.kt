package com.guardian.adblock

/** Product entitlement is independent from the release channel (DEV/BETA/STABLE). */
internal enum class GuardianUpdateTrack(val label: String) {
    FREE("FREE · 무료판"),
    PAID("PAID · 유료"),
    // Read-only compatibility aliases for settings persisted by older app versions.
    @Deprecated("Use PAID") LICENSE("LICENSE · 라이선스"),
    @Deprecated("Use PAID") PREMIUM("PREMIUM · 프리미엄");

    companion object {
        val all: List<GuardianUpdateTrack> = listOf(FREE, PAID)

        fun fromName(value: String?): GuardianUpdateTrack = when (value?.trim()?.uppercase()) {
            "PAID", "LICENSE", "PREMIUM" -> PAID
            else -> FREE
        }
    }
}
