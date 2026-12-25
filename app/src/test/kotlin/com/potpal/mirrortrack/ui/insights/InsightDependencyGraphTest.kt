package com.potpal.mirrortrack.ui.insights

import com.potpal.mirrortrack.ui.insights.InsightDependencyGraph
import org.junit.Test
import org.junit.Assert.*

class InsightDependencyGraphTest {

    @Test
    fun `all cards have at least one primary collector`() {
        for (card in InsightDependencyGraph.cards) {
            assertTrue("Card ${card.cardName} has no primary collectors", card.primary.isNotEmpty())
        }
    }

    @Test
    fun `cardCountForCollector returns correct counts`() {
        val screenStateCount = InsightDependencyGraph.cardCountForCollector("screen_state")
        assertTrue("screen_state should feed many cards", screenStateCount >= 8)
        
        val locationCount = InsightDependencyGraph.cardCountForCollector("location")
        assertTrue("location should feed some cards", locationCount >= 3)
        
        assertEquals(0, InsightDependencyGraph.cardCountForCollector("unknown_collector"))
    }

    @Test
    fun `cardsForCollector returns correct card names`() {
        val screenStateCards = InsightDependencyGraph.cardsForCollector("screen_state")
        assertTrue("screen_state should feed Today card", "Today" in screenStateCards)
        assertTrue("screen_state should feed Sleep card", "Sleep" in screenStateCards)
        assertTrue("screen_state should feed Anomalies card", "Anomalies" in screenStateCards)
    }

    @Test
    fun `allCollectorIds returns all unique collector IDs`() {
        val allIds = InsightDependencyGraph.allCollectorIds()
        assertTrue("Should have many collector IDs", allIds.size >= 20)
        assertTrue("screen_state in allIds", "screen_state" in allIds)
        assertTrue("location in allIds", "location" in allIds)
        assertTrue("usage_stats in allIds", "usage_stats" in allIds)
    }

    @Test
    fun `total card count matches expected`() {
        assertEquals(38, InsightDependencyGraph.cards.size)
    }

    @Test
    fun `no duplicate cards`() {
        val names = InsightDependencyGraph.cards.map { it.cardName }
        assertEquals(names.size, names.toSet().size)
    }
}