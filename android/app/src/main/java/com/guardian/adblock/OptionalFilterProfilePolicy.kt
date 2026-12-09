package com.guardian.adblock

/** Profile presets must not override an optional filter after the user chose it explicitly. */
internal object OptionalFilterProfilePolicy {
    fun resolve(
        profileEnabled: Boolean,
        currentEnabled: Boolean,
        userExplicitlySelected: Boolean
    ): Boolean = if (userExplicitlySelected) currentEnabled else profileEnabled
}
