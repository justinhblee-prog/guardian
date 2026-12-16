package com.guardian.adblock

/** What a published channel manifest means for the build that is installed. */
internal enum class ChannelManifestVersionDecision {
    /** The manifest offers a version the installed build can update to. */
    UPDATE_AVAILABLE,

    /** The manifest is the installed version or older, so the channel has nothing to install. */
    UP_TO_DATE,

    /** The manifest does not match the requested version selection (or is not a usable manifest). */
    MISMATCH
}

/**
 * Pure version decision for customer BETA/STABLE manifests served by `/v1/updates`.
 *
 * The server answers with the highest published manifest for the channel even when that
 * manifest is already installed, so "not newer than the installed build" is an ordinary
 * up-to-date answer, not a validation failure.
 */
internal object GuardianChannelManifestPolicy {
    fun versionDecision(
        publishedVersionCode: Int,
        installedVersionCode: Int,
        selectedVersionCode: Int?
    ): ChannelManifestVersionDecision {
        if (publishedVersionCode <= 0) return ChannelManifestVersionDecision.MISMATCH
        if (selectedVersionCode != null) {
            return if (publishedVersionCode == selectedVersionCode) {
                ChannelManifestVersionDecision.UPDATE_AVAILABLE
            } else {
                ChannelManifestVersionDecision.MISMATCH
            }
        }
        return if (publishedVersionCode > installedVersionCode) {
            ChannelManifestVersionDecision.UPDATE_AVAILABLE
        } else {
            ChannelManifestVersionDecision.UP_TO_DATE
        }
    }
}
