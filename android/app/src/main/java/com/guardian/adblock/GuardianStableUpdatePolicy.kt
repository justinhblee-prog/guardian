package com.guardian.adblock

internal object GuardianStableUpdatePolicy {
    fun isStableRelease(draft: Boolean, prerelease: Boolean, tag: String): Boolean =
        !draft && !prerelease && Regex("^v[0-9]+\\.[0-9]+\\.[0-9]+$").matches(tag)
    fun stableTagFromReleaseLocation(location: String?): String? {
        val value = location ?: return null
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) || !uri.host.equals("github.com", true) ||
            uri.userInfo != null || uri.query != null || uri.fragment != null) return null
        val prefix = "/justinhblee-prog/guardian/releases/tag/"
        if (!uri.path.startsWith(prefix)) return null
        val tag = uri.path.removePrefix(prefix)
        return tag.takeIf { isStableRelease(draft = false, prerelease = false, tag = it) }
    }
    fun isNewerVersion(installedVersionCode: Int, candidateVersionCode: Int): Boolean =
        candidateVersionCode > installedVersionCode
    fun isSha256(value: String): Boolean = Regex("^[a-fA-F0-9]{64}$").matches(value)
}
