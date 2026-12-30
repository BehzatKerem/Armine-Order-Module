package com.example.armineordermodule

import com.example.armineordermodule.OfflineOrderSender.Outcome
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineLogicTest {

    @Test
    fun turkishLettersFoldToSameText() {
        assertEquals("sal isik guloc", OfflineSearchText.fold("ŞAL IŞIK GÜLÖÇ"))
        assertEquals("sal isik guloc", OfflineSearchText.fold("şal ışık gülöç"))
        assertEquals("istanbul", OfflineSearchText.fold("İSTANBUL"))
    }

    @Test
    fun searchWordsBecomeSeparateEscapedPatterns() {
        assertArrayEquals(arrayOf("%yilmaz%", "%ist%", "%"), OfflineSearchText.likePatterns(" Yılmaz  İST "))
        assertArrayEquals(arrayOf("%", "%", "%"), OfflineSearchText.likePatterns("  "))
        assertArrayEquals(arrayOf("%50\\%\\_%", "%", "%"), OfflineSearchText.likePatterns("50%_"))
    }

    @Test
    fun sendOutcomes() {
        assertEquals(Outcome.SENT, OfflineOrderSender.classify(200, true, "Sent"))
        // 200 ama Nebim onayi yok: gonderildi sayilmaz.
        assertEquals(Outcome.UNKNOWN, OfflineOrderSender.classify(200, true, ""))
        assertEquals(Outcome.REJECTED, OfflineOrderSender.classify(200, true, "Failed"))
        assertEquals(Outcome.REVIEW, OfflineOrderSender.classify(200, true, "Unknown"))
        assertEquals(Outcome.REJECTED, OfflineOrderSender.classify(400, true, ""))
        assertEquals(Outcome.NOT_PROCESSED, OfflineOrderSender.classify(401, true, ""))
        assertEquals(Outcome.NOT_PROCESSED, OfflineOrderSender.classify(404, true, ""))
        assertEquals(Outcome.CONFLICT, OfflineOrderSender.classify(409, true, ""))
        assertEquals(Outcome.UNKNOWN, OfflineOrderSender.classify(500, true, ""))
        assertEquals(Outcome.NOT_PROCESSED, OfflineOrderSender.classify(0, false, ""))
        // Istek gitti, yanit gelmedi.
        assertEquals(Outcome.UNKNOWN, OfflineOrderSender.classify(0, true, ""))
    }

    @Test
    fun unprocessedRetryKeepsEarlierUncertainty() {
        assertTrue(OfflineOrderSender.uncertainAfter(Outcome.NOT_PROCESSED, true))
        assertFalse(OfflineOrderSender.uncertainAfter(Outcome.NOT_PROCESSED, false))
        assertTrue(OfflineOrderSender.uncertainAfter(Outcome.CONFLICT, true))
        assertFalse(OfflineOrderSender.uncertainAfter(Outcome.CONFLICT, false))
        assertTrue(OfflineOrderSender.uncertainAfter(Outcome.UNKNOWN, false))
        assertFalse(OfflineOrderSender.uncertainAfter(Outcome.REJECTED, true))
    }

    @Test
    fun cursorSurvivesUrlUnchanged() {
        val url = "http://10.0.0.1:5000/api/X/Customers"
        val cursor = "120.01+A&B #ŞİĞ/5% "
        assertEquals(cursor, OfflineApiClient.pageUrl(url, cursor, 2000, "").queryParameter("after"))
        assertEquals(
            "$url?after=120%2B1%261%20&pageSize=2000",
            OfflineApiClient.pageUrl(url, "120+1&1 ", 2000, "").toString()
        )
        assertEquals("$url?after=&pageSize=5000", OfflineApiClient.pageUrl(url, "", 5000, "").toString())
        val since = "2026-12-30T09:15:00.123"
        assertEquals(since, OfflineApiClient.pageUrl(url, "", 5000, since).queryParameter("since"))
    }
}
