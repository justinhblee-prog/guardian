package com.guardian.adblock

internal object GuardianStableUpdatePolicy {
    fun isRateLimitedHttpResponse(
        statusCode: Int,
        remainingRequests: String?,
        retryAfter: String?,
        responseBody: String
    ): Boolean {
        if (statusCode == 429) return true
        if (statusCode != 403) return false
        return remainingRequests == "0" ||
            !retryAfter.isNullOrBlank() ||
            responseBody.contains("API rate limit exceeded", ignoreCase = true) ||
            responseBody.contains("secondary rate limit", ignoreCase = true)
    }
    fun isStableRelease(draft: Boolean, prerelease: Boolean, tag: String): Boolean =
        !draft && !prerelease && Regex("^v[0-9]+\\.[0-9]+\\.[0-9]+$").matches(tag)
    fun isGuardianReleaseTagLocation(location: String?): Boolean {
        val value = location ?: return false
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", true) || !uri.host.equals("github.com", true) ||
            uri.userInfo != null || uri.query != null || uri.fragment != null) return false
        val prefix = "/justinhblee-prog/guardian/releases/tag/"
        return uri.path.startsWith(prefix) && uri.path.removePrefix(prefix).isNotBlank()
    }
    fun stableTagFromReleaseAtom(payload: String): String? {
        val pattern = Regex("https://github\\.com/justinhblee-prog/guardian/releases/tag/(v[0-9]+\\.[0-9]+\\.[0-9]+)")
        return pattern.findAll(payload)
            .mapNotNull { stableTagFromReleaseLocation(it.value) }
            .firstOrNull()
    }
    fun stableTagFromReleaseMetadata(draft: Boolean, prerelease: Boolean, tag: String?): String? {
        val value = tag?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return value.takeIf { isStableRelease(draft, prerelease, value) }
    }
    fun stableTagFromReleaseLocation(location: String?): String? {
        if (!isGuardianReleaseTagLocation(location)) return null
        val uri = java.net.URI(location!!)
        val tag = uri.path.removePrefix("/justinhblee-prog/guardian/releases/tag/")
        return tag.takeIf { isStableRelease(draft = false, prerelease = false, tag = it) }
    }
    fun isNewerVersion(installedVersionCode: Int, candidateVersionCode: Int): Boolean =
        candidateVersionCode > installedVersionCode
    fun isSha256(value: String): Boolean = Regex("^[a-fA-F0-9]{64}$").matches(value)
}
