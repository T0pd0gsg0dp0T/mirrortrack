package com.potpal.mirrortrack.ui.insights

import org.junit.Test
import org.junit.Assert.*

class InsightMetaTest {

    @Test
    fun `age calculates correctly for recent timestamp`() {
        val now = System.currentTimeMillis()
        val meta = InsightMeta(newestDataMs = now - 30_000)
        assertTrue("age should be ~30s", meta.age in 29_000..31_000)
        assertEquals("< 1h old", meta.ageLabel)
    }

    @Test
    fun `age calculates correctly for hours ago`() {
        val now = System.currentTimeMillis()
        val meta = InsightMeta(newestDataMs = now - 3 * 3_600_000)
        assertTrue("age should be ~3h", meta.age >= 3 * 3_600_000 - 1000)
        assertEquals("3h old", meta.ageLabel)
    }

    @Test
    fun `age calculates correctly for days ago`() {
        val now = System.currentTimeMillis()
        val meta = InsightMeta(newestDataMs = now - 2 * 86_400_000)
        assertTrue("age should be ~2d", meta.age >= 2 * 86_400_000 - 1000)
        assertEquals("2d old", meta.ageLabel)
    }

    @Test
    fun `age is MAX_VALUE when no timestamp`() {
        val meta = InsightMeta(newestDataMs = 0L)
        assertEquals(Long.MAX_VALUE, meta.age)
        // ageLabel = Long.MAX_VALUE / 86_400_000
        assertTrue(meta.ageLabel.endsWith("d old"))
    }

    @Test
    fun `confidenceTier enum has expected values`() {
        val tiers = ConfidenceTier.entries.map { it.name }.toSet()
        assertEquals(3, tiers.size)
        assertTrue("LOW" in tiers)
        assertTrue("MODERATE" in tiers)
        assertTrue("HIGH" in tiers)
    }

    @Test
    fun `default values are sensible`() {
        val meta = InsightMeta()
        assertEquals(ConfidenceTier.HIGH, meta.confidence)
        assertEquals("primary", meta.dataSource)
        assertEquals(0, meta.dataPointCount)
        assertEquals(0L, meta.newestDataMs)
        assertFalse(meta.isStale)
        assertTrue(meta.attempted.isEmpty())
    }
}