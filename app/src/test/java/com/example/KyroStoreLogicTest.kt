package com.example

import com.example.system.ApkInspector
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
}
