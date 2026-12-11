package com.guardian.adblock

/** Shared UI policy for compact Settings accordions and PRO license management. */
internal object PremiumLicenseManagementUiPolicy {
    const val TRIANGLE_SIZE_DP = 24
    const val TRIANGLE_TEXT_SP = 16f
    const val GENERAL_ROW_HEIGHT_DP = 38
    const val GENERAL_ROW_TEXT_SP = 13f

    fun shouldExpandManagement(isProActive: Boolean, requestedByUser: Boolean): Boolean =
        isProActive && requestedByUser
}
