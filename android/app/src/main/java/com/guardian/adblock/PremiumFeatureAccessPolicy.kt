package com.guardian.adblock

/**
 * Central UI policy for Premium-only capabilities.
 *
 * A release build must have a currently verified signed entitlement.
 * DEBUG preview is deliberately limited to development builds and is not
 * a substitute for a license or an entitlement-store mutation.
 */
internal object PremiumFeatureAccessPolicy {
    fun canAccess(verifiedEntitlement: Boolean, developmentPreview: Boolean): Boolean =
        verifiedEntitlement || developmentPreview

    fun isDevelopmentPreview(verifiedEntitlement: Boolean, debugBuild: Boolean): Boolean =
        debugBuild && !verifiedEntitlement

    fun showActivationForm(verifiedEntitlement: Boolean): Boolean = !verifiedEntitlement

    fun featureSectionTitle(verifiedEntitlement: Boolean): String =
        if (verifiedEntitlement) "PRO 기능" else "PRO 기능 미리보기"
}
