package com.guardian.adblock

internal object GuardianStableUpdatePolicy {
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
    fun stableTagFromReleaseMetadata(draft: Boolean, prerelease: Boolean, tag: String?): String? {
        val value = tag?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return value.takeIf { isStableRelease(draft, prerelease, value) }
    }

    /** Select the highest canonical Stable tag from GitHub's public releases Atom feed. */
    fun latestStableTagFromAtom(payload: String): String? {
        val pattern = Regex("""https://github\.com/justinhblee-prog/guardian/releases/tag/(v[0-9]+\.[0-9]+\.[0-9]+)["'<\s]""")
        val tags = pattern.findAll(payload)
            .map { it.groupValues[1] }
            .distinct()
            .toList()
        return tags.maxWithOrNull { left, right -> compareStableTags(left, right) }
    }

    private fun compareStableTags(left: String, right: String): Int {
        val leftParts = left.removePrefix("v").split(".")
        val rightParts = right.removePrefix("v").split(".")
        for (index in 0..2) {
            // Compare decimal components without parsing to Long: a valid tag
            // must never crash update discovery merely because a component is large.
            val leftPart = leftParts[index].trimStart('0').ifEmpty { "0" }
            val rightPart = rightParts[index].trimStart('0').ifEmpty { "0" }
            val comparison = leftPart.length.compareTo(rightPart.length)
                .takeIf { it != 0 } ?: leftPart.compareTo(rightPart)
            if (comparison != 0) return comparison
        }
        return 0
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
