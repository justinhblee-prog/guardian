package com.guardian.adblock

internal object GuardianUpdateVersionSelectionPolicy {
    fun latestThree(versions: List<GuardianDevUpdateVersion>): List<GuardianDevUpdateVersion> =
        versions.take(3)

    fun shouldInvalidateDownloadedApk(previousVersionCode: Int?, nextVersionCode: Int?): Boolean =
        previousVersionCode != nextVersionCode
}
