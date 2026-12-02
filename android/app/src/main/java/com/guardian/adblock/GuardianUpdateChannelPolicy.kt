package com.guardian.adblock

/** Selects the channel that matches the installed build without hiding owner-only channels. */
internal object GuardianUpdateChannelPolicy {
    fun defaultIndex(channels: List<String>, developmentBuild: Boolean): Int {
        val preferred = if (developmentBuild) "개발 (공개 Dev)" else "안정 (Stable)"
        return channels.indexOf(preferred).takeIf { it >= 0 } ?: 0
    }
}
