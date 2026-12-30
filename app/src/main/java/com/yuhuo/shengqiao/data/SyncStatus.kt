package com.yuhuo.shengqiao.data

/** Completion means all content currently available at the source has been synced. */
object SyncStatus {
    const val SYNCED = "已同步"
    const val ARCHIVED = "已归档"
    const val UNAVAILABLE = "源文件不可用"
    const val FAILED = "同步失败"

    fun state(r: Recording, mark: SyncMark, obsidianDestination: String = ""): String {
        if (r.skipReason.isNotEmpty()) return "文件未稳定 · 暂缓同步"
        if (mark.error.isNotBlank()) return FAILED
        val synced = isFullySynced(r, mark, obsidianDestination)
        if (!r.available) return if (synced) ARCHIVED else UNAVAILABLE
        if (mark.audio.isEmpty()) return "未同步"
        if (!synced) return "待更新"
        return SYNCED
    }

    fun isFullySynced(r: Recording, mark: SyncMark, obsidianDestination: String = ""): Boolean {
        if (mark.audio.isEmpty()) return false
        if (mark.text != r.transcriptHash || mark.metadata != r.metadataHash || mark.summary != r.summaryHash) return false
        if (r.contentSha256.isNotEmpty() && mark.audio != r.contentSha256) return false
        if (r.transcript.isNotBlank() && obsidianDestination.isNotEmpty() &&
            mark.obsidian != com.yuhuo.shengqiao.sync.MarkdownExport.fingerprint(r, obsidianDestination)
        ) return false
        return true
    }

    fun matchesFilter(state: String, filter: String): Boolean = when (filter) {
        SYNCED -> state == SYNCED
        ARCHIVED -> state == ARCHIVED
        "失败" -> state == FAILED
        "待同步" -> state != SYNCED && state != ARCHIVED && state != FAILED
        else -> true
    }

    fun homeSummaryText(total: Int, synced: Int, archived: Int): String =
        "$total 条录音   ${synced + archived} 条已同步"

    fun homeCoverageText(missingTranscripts: Int, archived: Int): String = when {
        archived > 0 && missingTranscripts > 0 -> "含 $archived 条已归档 · $missingTranscripts 条缺少转写"
        archived > 0 -> "含 $archived 条已归档 · 全部录音均有转写"
        missingTranscripts > 0 -> "$missingTranscripts 条缺少转写 · 转写生成后可补同步"
        else -> "全部录音均有转写"
    }
}
