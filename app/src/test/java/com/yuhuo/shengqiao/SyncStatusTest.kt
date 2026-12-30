package com.yuhuo.shengqiao

import com.yuhuo.shengqiao.data.*
import com.yuhuo.shengqiao.sync.MarkdownExport
import org.junit.Assert.*
import org.junit.Test

class SyncStatusTest {
    private val r = Recording("a".repeat(40), "会议", "/test.mp3", 3, 60, 1, "", "{}", "", "{}", contentSha256 = "b".repeat(64))
    private fun completed(r: Recording) = SyncMark(audio = r.contentSha256, text = r.transcriptHash,
        summary = r.summaryHash, metadata = r.metadataHash, time = 1,
        obsidian = if (r.transcript.isBlank()) "" else MarkdownExport.fingerprint(r, "vault"))
    @Test fun `completed audio without transcript is synced instead of pending`() {
        assertEquals("已同步", SyncStatus.state(r, completed(r), "vault"))
        assertEquals("未同步", SyncStatus.state(r, SyncMark(), "vault"))
        assertEquals("待更新", SyncStatus.state(r, completed(r).copy(metadata = ""), "vault"))
    }
    @Test fun `new transcript invalidates completion until both destinations are updated`() {
        val next = r.copy(transcript = "新转写", transcriptJson = "{\"text\":\"新转写\"}")
        assertEquals("待更新", SyncStatus.state(next, completed(r), "vault"))
        assertEquals("待更新", SyncStatus.state(next, completed(next).copy(obsidian = ""), "vault"))
        assertEquals("已同步", SyncStatus.state(next, completed(next), "vault"))
    }
    @Test fun `errors changed audio and unstable files never inflate synced count`() {
        assertEquals("同步失败", SyncStatus.state(r, completed(r).copy(error = "失败")))
        assertEquals("待更新", SyncStatus.state(r, completed(r).copy(audio = "c".repeat(64))))
        assertNotEquals("已同步", SyncStatus.state(r.copy(skipReason = "仍在录制"), completed(r)))
        assertNotEquals("已同步", SyncStatus.state(r.copy(available = false), completed(r)))
    }
    @Test fun `105 completed recordings including 22 without transcript count as 105`() {
        val records = List(105) { if (it < 22) r else r.copy(transcript = "转写", transcriptJson = "{\"text\":\"转写\"}") }
        assertEquals(22, records.count { it.transcript.isBlank() })
        assertEquals(105, records.count { SyncStatus.state(it, completed(it), "vault") == "已同步" })
    }

    @Test fun `removed phone recordings separate archived backups from unsynced unavailable entries`() {
        val transcribed = r.copy(transcript = "会议内容", transcriptJson = "{\"text\":\"会议内容\"}")
        val removed = transcribed.copy(available = false)
        assertEquals(SyncStatus.ARCHIVED, SyncStatus.state(removed, completed(transcribed), "vault"))
        assertEquals(SyncStatus.ARCHIVED, SyncStatus.state(r.copy(available = false), completed(r), "vault"))
        assertEquals(SyncStatus.UNAVAILABLE, SyncStatus.state(removed, SyncMark(), "vault"))
        assertEquals(SyncStatus.UNAVAILABLE, SyncStatus.state(removed, completed(transcribed).copy(obsidian = ""), "vault"))
        assertEquals(SyncStatus.UNAVAILABLE, SyncStatus.state(removed, completed(transcribed).copy(text = "stale"), "vault"))
        assertEquals(SyncStatus.UNAVAILABLE, SyncStatus.state(removed, completed(transcribed).copy(audio = "c".repeat(64)), "vault"))
        assertEquals(SyncStatus.FAILED, SyncStatus.state(removed, completed(transcribed).copy(error = "上传失败"), "vault"))
        assertEquals(SyncStatus.ARCHIVED, SyncStatus.state(removed.copy(contentSha256 = ""), completed(transcribed), "vault"))
        assertEquals(SyncStatus.ARCHIVED, SyncStatus.state(removed, completed(transcribed).copy(obsidian = ""), ""))
    }

    @Test fun `filters and summary isolate archived entries from pending sync`() {
        assertTrue(SyncStatus.matchesFilter(SyncStatus.ARCHIVED, "全部"))
        assertTrue(SyncStatus.matchesFilter(SyncStatus.ARCHIVED, SyncStatus.ARCHIVED))
        assertFalse(SyncStatus.matchesFilter(SyncStatus.ARCHIVED, "待同步"))
        assertFalse(SyncStatus.matchesFilter(SyncStatus.ARCHIVED, SyncStatus.SYNCED))
        assertFalse(SyncStatus.matchesFilter(SyncStatus.ARCHIVED, "失败"))

        assertTrue(SyncStatus.matchesFilter(SyncStatus.UNAVAILABLE, "待同步"))
        assertTrue(SyncStatus.matchesFilter("未同步", "待同步"))
        assertTrue(SyncStatus.matchesFilter("待更新", "待同步"))
        assertTrue(SyncStatus.matchesFilter(SyncStatus.SYNCED, SyncStatus.SYNCED))
        assertTrue(SyncStatus.matchesFilter(SyncStatus.FAILED, "失败"))
        assertFalse(SyncStatus.matchesFilter(SyncStatus.SYNCED, "待同步"))
        assertFalse(SyncStatus.matchesFilter(SyncStatus.FAILED, "待同步"))

        assertEquals("105 条录音   105 条已同步", SyncStatus.homeSummaryText(105, 105, 0))
        assertEquals("120 条录音   118 条已同步", SyncStatus.homeSummaryText(120, 100, 18))

        assertEquals("全部录音均有转写", SyncStatus.homeCoverageText(0, 0))
        assertEquals("3 条缺少转写 · 转写生成后可补同步", SyncStatus.homeCoverageText(3, 0))
        assertEquals("含 18 条已归档 · 全部录音均有转写", SyncStatus.homeCoverageText(0, 18))
        assertEquals("含 18 条已归档 · 2 条缺少转写", SyncStatus.homeCoverageText(2, 18))
    }
}
