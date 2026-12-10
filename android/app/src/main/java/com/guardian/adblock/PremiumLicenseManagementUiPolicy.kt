package com.guardian.adblock

/** UI-only policy for the active PRO license management accordion. */
internal object PremiumLicenseManagementUiPolicy {
    const val TRIANGLE_SIZE_DP = 16
    const val TRIANGLE_TEXT_SP = 11f

    fun shouldExpandManagement(isProActive: Boolean, requestedByUser: Boolean): Boolean =
        isProActive && requestedByUser
}
