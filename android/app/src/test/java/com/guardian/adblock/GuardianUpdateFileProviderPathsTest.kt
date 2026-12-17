package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Contract tests for the FileProvider cache paths used when opening Android's installer.
 *
 * Both in-app updaters download the verified APK into a cache directory and pass it to
 * FileProvider.getUriForFile(). If that directory is missing from guardian_file_paths.xml,
 * opening the install screen fails with IllegalArgumentException.
 */
class GuardianUpdateFileProviderPathsTest {
    private fun sourceFile(relativePath: String): File =
        listOf(File("src/main/$relativePath"), File("android/app/src/main/$relativePath"))
            .firstOrNull { it.isFile }
            ?: error("$relativePath was not found from the Gradle test working directory")

    private fun declaredCachePaths(): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(sourceFile("res/xml/guardian_file_paths.xml"))
        val nodes = document.getElementsByTagName("cache-path")
        val paths = linkedMapOf<String, String>()
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as Element
            paths[element.getAttribute("name")] = element.getAttribute("path")
        }
        return paths
    }

    @Test
    fun stableUpdateCacheDirectoryIsDeclaredForFileProvider() {
        val cachePaths = declaredCachePaths()
        val declaredRoots = cachePaths.values.map { it.trimEnd('/') }
        assertTrue(
            "stable-updates/ must be a <cache-path> so GuardianStableUpdateManager.install can build a FileProvider URI",
            GuardianUpdateScreenPolicy.STABLE_CACHE_DIRECTORY in declaredRoots
        )
    }

    @Test
    fun developmentUpdateCacheDirectoryRemainsDeclaredForFileProvider() {
        val cachePaths = declaredCachePaths()
        val declaredRoots = cachePaths.values.map { it.trimEnd('/') }
        assertTrue(
            "updates/ must stay a <cache-path> for DevUpdateManager compatibility",
            GuardianUpdateScreenPolicy.DEV_CACHE_DIRECTORY in declaredRoots
        )
    }

    @Test
    fun updaterCacheDirectoriesHaveDistinctNamedEntries() {
        val cachePaths = declaredCachePaths()
        assertTrue("cache-path entries must be named", cachePaths.keys.none { it.isBlank() })
        val updaterEntries = cachePaths.filterValues {
            it.trimEnd('/') in setOf(
                GuardianUpdateScreenPolicy.DEV_CACHE_DIRECTORY,
                GuardianUpdateScreenPolicy.STABLE_CACHE_DIRECTORY
            )
        }
        assertEquals(
            "each updater cache directory must have its own named entry",
            2,
            updaterEntries.size
        )
        assertEquals(2, updaterEntries.keys.toSet().size)
    }

    @Test
    fun fileProviderAuthorityAndMetadataMatchTheInstallCall() {
        val manifest = sourceFile("AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:name=\"androidx.core.content.FileProvider\""))
        assertTrue(manifest.contains("android:authorities=\"\${applicationId}.fileprovider\""))
        assertTrue(manifest.contains("android:resource=\"@xml/guardian_file_paths\""))
        val manager = sourceFile("java/com/guardian/adblock/GuardianStableUpdateManager.kt").readText()
        assertTrue(manager.contains("FileProvider.getUriForFile(context, \"\${context.packageName}.fileprovider\", apk)"))
        assertTrue(manager.contains("GuardianUpdateScreenPolicy.STABLE_CACHE_DIRECTORY"))
    }
}
