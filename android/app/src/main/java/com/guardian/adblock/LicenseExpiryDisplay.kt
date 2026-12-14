package com.guardian.adblock

/**
 * Older signed entitlements omitted the actual license expiry claim and used
 * the short-lived refresh-token expiry for both fields. Do not present that
 * token deadline as the customer's license expiration date.
 */
internal object LicenseExpiryDisplay {
    fun requiresServerConfirmation(hasExplicitLicenseExpiry: Boolean): Boolean =
        !hasExplicitLicenseExpiry
}
