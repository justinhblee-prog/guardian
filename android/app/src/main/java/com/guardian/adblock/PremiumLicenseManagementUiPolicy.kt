package com.guardian.adblock

/** UI-only policy for the active PRO license management accordion. */
internal object PremiumLicenseManagementUiPolicy {
    const val CHEVRON_SIZE_DP = 16
    const val CHEVRON_TEXT_SP = 11f

    fun shouldExpandManagement(isProActive: Boolean, requestedByUser: Boolean): Boolean =
        isProActive && requestedByUser
}
