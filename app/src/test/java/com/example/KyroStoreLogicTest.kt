package com.example

import com.example.data.repository.PublisherRepository
import com.example.system.ApkInspector
import com.example.system.KyroCloudUrls
import com.example.util.FormatUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KyroStoreLogicTest {

    @Test
    fun packageNameValidation_acceptsValidAndRejectsInvalid() {
        assertTrue(ApkInspector.isValidPackageName("com.kyro.notes"))
        assertTrue(ApkInspector.isValidPackageName("org.example.app_v2"))
        assertFalse(ApkInspector.isValidPackageName("singleword"))
        assertFalse(ApkInspector.isValidPackageName("123.invalid.pkg"))
        assertFalse(ApkInspector.isValidPackageName("com.bad..pkg"))
    }

    @Test
    fun httpsUrlValidation_enforcesHttpsOnly() {
        assertTrue(ApkInspector.isValidHttpsUrl("https://cdn.example.com/app.apk"))
        assertFalse(ApkInspector.isValidHttpsUrl("http://cdn.example.com/app.apk"))
        assertFalse(ApkInspector.isValidHttpsUrl("file:///sdcard/app.apk"))
        assertFalse(ApkInspector.isValidHttpsUrl("javascript:alert(1)"))
    }

    @Test
    fun searchKeywords_extractsNormalizedTokens() {
        val keywords = ApkInspector.buildSearchKeywords(
            appName = "Kyro Notes",
            developerName = "Cairo Studio",
            description = "Fast offline notes and checklists.",
            packageName = "com.cairo.notes"
        )
        assertTrue(keywords.contains("kyro"))
        assertTrue(keywords.contains("cairo"))
        assertTrue(keywords.contains("checklists"))
    }

    @Test
    fun formatUtils_formatsSizesAndEta() {
        assertEquals("0 B", FormatUtils.formatBytes(0L))
        assertEquals("512 B", FormatUtils.formatBytes(512L))
        assertEquals("1.0 KB", FormatUtils.formatBytes(1024L))
        assertEquals("1.0 MB", FormatUtils.formatBytes(1024L * 1024L))
        assertEquals("1m 5s", FormatUtils.formatEta(65L))
    }

    @Test
    fun mediaChunkSizing_compliesWithFirestoreRulesAcrossSizes() {
        val sizes = listOf(100L, 4_096L, 25_000L, 120_000L, 650_000L, 5_000_000L)
        for (total in sizes) {
            val chunkSize = PublisherRepository.mediaChunkSizeFor(total)
            val chunkCount = ((total + chunkSize - 1) / chunkSize).toInt()
            assertTrue("chunkSize out of bounds for $total: $chunkSize", chunkSize in 1024..524288)
            assertTrue("chunkCount out of bounds for $total: $chunkCount", chunkCount in 1..120)
        }
    }

    @Test
    fun chunkedMediaUrl_roundTripsManifestId() {
        val url = KyroCloudUrls.chunkedMediaUrl("a_12345abc")
        assertEquals("https://kyrostore.firestore.media/cm_a_12345abc", url)
        assertEquals("a_12345abc", KyroCloudUrls.extractChunkedMediaManifestId("cm_a_12345abc"))
        assertEquals(null, KyroCloudUrls.extractChunkedMediaManifestId("m_legacy999"))
    }

    @Test
    fun appStatus_mapsVisibilityAndLegacyUnpublishedCorrectly() {
        assertEquals(com.example.data.model.AppStatus.PUBLISHED, com.example.data.model.AppStatus.fromRaw("PUBLISHED"))
        assertEquals(com.example.data.model.AppStatus.UNLISTED, com.example.data.model.AppStatus.fromRaw("UNLISTED"))
        assertEquals(com.example.data.model.AppStatus.PRIVATE, com.example.data.model.AppStatus.fromRaw("PRIVATE"))
        assertEquals(com.example.data.model.AppStatus.PRIVATE, com.example.data.model.AppStatus.fromRaw("UNPUBLISHED"))
    }

    @Test
    fun shareLinkAndDirectIdExtraction_parsesLinksAndIds() {
        assertEquals(
            "abcDEF_12345",
            com.example.data.repository.StoreRepository.extractAppId("https://kyrostore.app/app/abcDEF_12345")
        )
        assertEquals(
            "abcDEF_12345",
            com.example.data.repository.StoreRepository.extractAppId("kyrostore://app/abcDEF_12345")
        )
        assertEquals(
            "docId123456",
            com.example.data.repository.StoreRepository.extractAppId("docId123456")
        )
        assertEquals(null, com.example.data.repository.StoreRepository.extractAppId("notes"))
    }

    @Test
    fun themeOptions_roundTripAllPresets() {
        for (option in com.example.ui.theme.AppThemeOption.entries) {
            assertEquals(option, com.example.ui.theme.AppThemeOption.fromRaw(option.name))
        }
        assertEquals(com.example.ui.theme.AppThemeOption.SYSTEM, com.example.ui.theme.AppThemeOption.fromRaw("UNKNOWN"))
    }

    @Test
    fun developerFilter_matchesPublisherAppsAccurately() {
        val sample = listOf(
            com.example.data.model.StoreApp(
                id = "a1",
                publisherId = "kyrostore_official",
                publisherUsername = "kyrostore_official",
                developerName = "Kyrostore official",
                appName = "Calc"
            ),
            com.example.data.model.StoreApp(
                id = "a2",
                publisherId = "other_pub",
                publisherUsername = "other",
                developerName = "Other Dev",
                appName = "Game"
            ),
            com.example.data.model.StoreApp(
                id = "a3",
                publisherId = "kyrostore_official",
                publisherUsername = "kyrostore_official",
                developerName = "Kyrostore official",
                appName = "Notes"
            )
        )
        val filtered = com.example.ui.viewmodel.StoreViewModel.filterByDeveloper(
            apps = sample,
            publisherId = "kyrostore_official",
            developerName = "Kyrostore official",
            publisherUsername = "kyrostore_official"
        )
        assertEquals(listOf("a1", "a3"), filtered.map { it.id })
    }
}
