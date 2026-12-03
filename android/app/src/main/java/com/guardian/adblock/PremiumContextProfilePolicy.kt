package com.guardian.adblock

/**
 * Chooses a DNS protection preset from device power context.
 * Low-power conditions favor compatibility; charging permits the stronger preset.
 */
internal object PremiumContextProfilePolicy {
    fun choose(
        batteryPercent: Int,
        charging: Boolean,
        powerSaveMode: Boolean
    ): PremiumSecurityProfilePolicy.Profile {
        return when {
            powerSaveMode || batteryPercent <= 20 -> PremiumSecurityProfilePolicy.find("light")
            charging -> PremiumSecurityProfilePolicy.find("strict")
            else -> PremiumSecurityProfilePolicy.find("balanced")
        }
    }
}
