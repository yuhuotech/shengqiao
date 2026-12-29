package com.yuhuo.shengqiao.bridge

/** Pure diagnostics for Xiaomi Recorder backup snapshot failures and heap capacity limits. */
object RecorderExportDiagnostics {
    // Xiaomi Recorder's SoundRecorderBackupAgent builds the full JSON inside a StringWriter.
    // Its StringBuffer doubles at 37,748,734 UTF-16 chars to a 144 MB char[], overflowing its 256 MB heap.
    const val RECORDER_OOM_CHAR_CLIFF = 37_748_734L
    const val CAPACITY_WARNING_CHARS = 30_000_000L
    const val MAX_SNAPSHOT_BYTES = 128L * 1024 * 1024
    private const val CLOCK_SKEW_MS = 2_000L

    private val epochLine = Regex("^\\s*(\\d+)\\.(\\d{3})\\s+(\\d+)\\s+\\d+\\s+[A-Z]\\s+([^:]+):\\s*(.*)$")

    fun formatLogcatSince(sinceMs: Long): String {
        val clamped = sinceMs.coerceAtLeast(0L)
        return "${clamped / 1000L}.${(clamped % 1000L).toString().padStart(3, '0')}"
    }

    fun hasRecentRecorderOom(
        crashLog: String,
        startedMs: Long,
        sourcePackage: String = "com.android.soundrecorder"
    ): Boolean {
        if (crashLog.isBlank()) return false
        val cutoff = startedMs - CLOCK_SKEW_MS
        val recorderPids = mutableSetOf<String>()
        val oomPids = mutableSetOf<String>()
        for (line in crashLog.lineSequence()) {
            val match = epochLine.matchEntire(line) ?: continue
            val seconds = match.groupValues[1].toLongOrNull() ?: continue
            val millis = match.groupValues[2].toLongOrNull() ?: continue
            if (seconds * 1000L + millis < cutoff) continue
            val pid = match.groupValues[3]
            val tag = match.groupValues[4].trim()
            val msg = match.groupValues[5]
            if (tag.contains("soundrecorder", ignoreCase = true) ||
                "Process: $sourcePackage" in msg ||
                "SoundRecorderBackupAgent" in msg
            ) {
                recorderPids += pid
            }
            if ("OutOfMemoryError" in msg) oomPids += pid
        }
        return recorderPids.any { it in oomPids }
    }

    fun diagnoseExportFailure(
        targetBytes: Long,
        jsonExists: Boolean,
        jsonBytes: Long,
        jsonLastModified: Long,
        startedMs: Long,
        crashLog: () -> String
    ): String? {
        val freshJson = jsonExists && jsonLastModified >= startedMs - CLOCK_SKEW_MS
        if (targetBytes > 0L && freshJson && jsonBytes in 2L..MAX_SNAPSHOT_BYTES) return null

        val emptyFreshJson = freshJson && jsonBytes == 0L
        if (emptyFreshJson || targetBytes <= 0L) {
            if (hasRecentRecorderOom(crashLog(), startedMs)) {
                return "小米录音机导出转写快照时内存溢出（OOM）：本地录音或转写过多，请先清空录音机「最近删除」，或删除已同步的旧录音后再刷新"
            }
            if (emptyFreshJson) {
                return "小米录音机生成了空转写快照（0 字节），通常因本地录音过多导致导出中断；请先清空录音机「最近删除」或清理已同步的旧录音后重试"
            }
        }
        if (targetBytes <= 0L || !freshJson) {
            return "录音机未生成新的转写快照；系统版本可能需要适配"
        }
        return "转写快照大小异常（${jsonBytes} 字节），已停止读取"
    }

    fun capacityWarning(snapshotChars: Long): String {
        if (snapshotChars < CAPACITY_WARNING_CHARS) return ""
        val percent = ((snapshotChars * 100L) / RECORDER_OOM_CHAR_CLIFF).coerceIn(1L, 99L)
        return "录音机快照已达导出上限约 ${percent}%，建议清空录音机「最近删除」或清理已同步的旧录音，避免后续刷新失败"
    }
}
