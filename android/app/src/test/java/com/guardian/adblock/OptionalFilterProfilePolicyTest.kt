package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionalFilterProfilePolicyTest {
    @Test fun profilePresetAppliesBeforeAnExplicitUserChoice() {
        assertTrue(OptionalFilterProfilePolicy.resolve(true, false, false))
        assertFalse(OptionalFilterProfilePolicy.resolve(false, true, false))
    }

    @Test fun explicitUserChoiceIsPreservedWhenProfilesChange() {
        assertFalse(OptionalFilterProfilePolicy.resolve(true, false, true))
        assertTrue(OptionalFilterProfilePolicy.resolve(false, true, true))
    }

    @Test fun automaticProfileChangesPreserveBothOptionalFilterStates() {
        assertFalse(OptionalFilterProfilePolicy.preserveForAutomaticChange(false))
        assertTrue(OptionalFilterProfilePolicy.preserveForAutomaticChange(true))
    }
}
