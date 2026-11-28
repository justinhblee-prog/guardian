package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardianPrivateUpdateManagerTest {
    @Test
    fun privateStorageUrlsArePinnedToTheProductionBranchAndBucket() {
        val valid = "https://br-shiny-mountain-bi4ia7g2.storage.c-5.ap-southeast-1.aws.neon.tech/guardian-private-updates/android/dev/0.7.48-dev.apk?X-Amz-Signature=test"
        assertTrue(isGuardianPrivateStorageUrl(valid))
        assertTrue(isGuardianPrivateStorageUrl(valid.replace(".tech/", ".tech:443/")))

        assertFalse(isGuardianPrivateStorageUrl(valid.replace("br-shiny-mountain-bi4ia7g2", "br-other-branch")))
        assertFalse(isGuardianPrivateStorageUrl(valid.replace("/guardian-private-updates/android/", "/other-bucket/android/")))
        assertFalse(isGuardianPrivateStorageUrl(valid.replace("https://", "http://")))
        assertFalse(isGuardianPrivateStorageUrl(valid.replace("https://", "https://user@")))
        assertFalse(isGuardianPrivateStorageUrl(valid.replace("?X-Amz-Signature=test", "")))
        assertFalse(isGuardianPrivateStorageUrl("$valid#fragment"))
        assertFalse(isGuardianPrivateStorageUrl(valid.replace(".tech/", ".tech:8443/")))
        assertFalse(isGuardianPrivateStorageUrl("not-a-url"))
    }

    @Test
    fun privateUpdateVersionNamesMustMatchTheirChannel() {
        assertTrue(isValidPrivateUpdateVersionName("dev", "0.7.48-dev"))
        assertFalse(isValidPrivateUpdateVersionName("dev", "0.7.48-beta"))
        assertFalse(isValidPrivateUpdateVersionName("dev", "0.7.48"))

        assertTrue(isValidPrivateUpdateVersionName("beta", "0.7.48-beta"))
        assertTrue(isValidPrivateUpdateVersionName("beta", "0.7.48-beta.1"))
        assertFalse(isValidPrivateUpdateVersionName("beta", "0.7.48-dev"))
        assertFalse(isValidPrivateUpdateVersionName("stable", "0.7.48"))
    }
}
