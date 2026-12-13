package com.guardian.adblock

/**
 * Older signed entitlements omitted the actual license expiry claim and used
 * the short-lived refresh-token expiry for both fields. Do not present that
 * token deadline as the customer's license expiration date.
 */
internal object LicenseExpiryDisplay {
    private const val PERMANENT_EXPIRY_SENTINEL = 253402300799L

    fun requiresServerConfirmation(licenseExpiresAt: Long, tokenExpiresAt: Long): Boolean =
        licenseExpiresAt == tokenExpiresAt && licenseExpiresAt < PERMANENT_EXPIRY_SENTINEL
}
