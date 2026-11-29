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
}
