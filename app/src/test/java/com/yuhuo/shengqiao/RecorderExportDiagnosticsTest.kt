package com.yuhuo.shengqiao

import com.yuhuo.shengqiao.bridge.RecorderExportDiagnostics
import org.junit.Assert.*
import org.junit.Test

class RecorderExportDiagnosticsTest {
    private val startedMs = 1_798_550_309_000L

    private fun oomCrashLog(
        epochSec: String = "1798550311.133",
        pid: Int = 30463,
        pkg: String = "com.android.soundrecorder",
        includeProcessLine: Boolean = true
    ): String = buildString {
        appendLine("         $epochSec $pid  2925 E AndroidRuntime: FATAL EXCEPTION: binder:${pid}_8")
        if (includeProcessLine) {
            appendLine("         $epochSec $pid  2925 E AndroidRuntime: Process: $pkg, PID: $pid")
        }
        appendLine("         $epochSec $pid  2925 E AndroidRuntime: java.lang.OutOfMemoryError: Failed to allocate a 150994952 byte allocation")
        appendLine("         $epochSec $pid  2925 E AndroidRuntime: \tat com.android.soundrecorder.backup.SoundRecorderBackupAgent.onFullBackup(SourceFile:138)")
    }

    @Test fun `valid fresh snapshot passes without reading crash log`() {
        var crashRead = false
        val failure = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 1024L,
            jsonExists = true,
            jsonBytes = 4096L,
            jsonLastModified = startedMs + 500L,
            startedMs = startedMs,
            crashLog = { crashRead = true; "" }
        )
        assertNull(failure)
        assertFalse(crashRead)
    }

    @Test fun `detects recorder OOM when target is empty and backup json is zero bytes`() {
        val failure = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 0L,
            jsonExists = true,
            jsonBytes = 0L,
            jsonLastModified = startedMs + 1000L,
            startedMs = startedMs,
            crashLog = { oomCrashLog() }
        )
        assertNotNull(failure)
        assertTrue(failure!!.contains("内存溢出"))
        assertTrue(failure.contains("最近删除"))
    }

    @Test fun `detects recorder OOM even when target header was written before zero-byte json`() {
        val failure = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 512L,
            jsonExists = true,
            jsonBytes = 0L,
            jsonLastModified = startedMs + 800L,
            startedMs = startedMs,
            crashLog = { oomCrashLog(includeProcessLine = false) }
        )
        assertNotNull(failure)
        assertTrue(failure!!.contains("内存溢出"))
    }

    @Test fun `detects ART main-buffer OOM warning when BackupManager kills agent before crash buffer write`() {
        val mainLog = """
            --------- beginning of main
                     1798550372.253  4042  4042 W d.soundrecorder: ClassLoaderContext shared library size mismatch
                     1798550373.981  4042  4083 W d.soundrecorder: Throwing OutOfMemoryError "Failed to allocate a 150994952 byte allocation with 33505280 free bytes and 132MB until OOM"
        """.trimIndent()
        val failure = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 0L,
            jsonExists = true,
            jsonBytes = 0L,
            jsonLastModified = 1_798_550_373_093L,
            startedMs = 1_798_550_372_000L,
            crashLog = { mainLog }
        )
        assertNotNull(failure)
        assertTrue(failure!!.contains("内存溢出"))
        assertEquals("1798550370.005", RecorderExportDiagnostics.formatLogcatSince(1_798_550_370_005L))
        assertEquals("0.000", RecorderExportDiagnostics.formatLogcatSince(-50L))
    }

    @Test fun `explains empty fresh snapshot clearly when crash buffer has rotated`() {
        val failure = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 0L,
            jsonExists = true,
            jsonBytes = 0L,
            jsonLastModified = startedMs + 500L,
            startedMs = startedMs,
            crashLog = { "" }
        )
        assertNotNull(failure)
        assertTrue(failure!!.contains("0 字节"))
        assertTrue(failure.contains("最近删除"))
    }

    @Test fun `ignores stale recorder OOM crashes and unrelated process OOM crashes`() {
        val stale = oomCrashLog(epochSec = "1798547917.733", pid = 21453)
        val otherApp = """
                     1798550311.500 99999  1001 E AndroidRuntime: Process: com.example.other, PID: 99999
                     1798550311.500 99999  1001 E AndroidRuntime: java.lang.OutOfMemoryError: heap full
                     1798550311.500 88888  1002 E AndroidRuntime: Process: com.android.soundrecorder, PID: 88888
                     1798550311.500 88888  1002 E AndroidRuntime: java.lang.NullPointerException: boom
                     malformed line without timestamp
        """.trimIndent()
        assertFalse(RecorderExportDiagnostics.hasRecentRecorderOom(stale, startedMs))
        assertFalse(RecorderExportDiagnostics.hasRecentRecorderOom(otherApp, startedMs))
        assertFalse(RecorderExportDiagnostics.hasRecentRecorderOom("   ", startedMs))

        val failure = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 0L,
            jsonExists = false,
            jsonBytes = 0L,
            jsonLastModified = 0L,
            startedMs = startedMs,
            crashLog = { stale + "\n" + otherApp }
        )
        assertEquals("录音机未生成新的转写快照；系统版本可能需要适配", failure)
    }

    @Test fun `reports stale json file and out-of-range snapshot byte sizes`() {
        val staleJson = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 2048L,
            jsonExists = true,
            jsonBytes = 2048L,
            jsonLastModified = startedMs - 10_000L,
            startedMs = startedMs,
            crashLog = { "" }
        )
        assertEquals("录音机未生成新的转写快照；系统版本可能需要适配", staleJson)

        val tooSmall = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 2048L,
            jsonExists = true,
            jsonBytes = 1L,
            jsonLastModified = startedMs + 100L,
            startedMs = startedMs,
            crashLog = { "" }
        )
        assertEquals("转写快照大小异常（1 字节），已停止读取", tooSmall)

        val tooLarge = RecorderExportDiagnostics.diagnoseExportFailure(
            targetBytes = 2048L,
            jsonExists = true,
            jsonBytes = RecorderExportDiagnostics.MAX_SNAPSHOT_BYTES + 1L,
            jsonLastModified = startedMs + 100L,
            startedMs = startedMs,
            crashLog = { "" }
        )
        assertTrue(tooLarge!!.startsWith("转写快照大小异常（"))
    }

    @Test fun `capacity warning stays silent below threshold and reports percentage near OOM cliff`() {
        assertEquals("", RecorderExportDiagnostics.capacityWarning(0L))
        assertEquals("", RecorderExportDiagnostics.capacityWarning(RecorderExportDiagnostics.CAPACITY_WARNING_CHARS - 1L))

        val atThreshold = RecorderExportDiagnostics.capacityWarning(RecorderExportDiagnostics.CAPACITY_WARNING_CHARS)
        assertTrue(atThreshold.contains("约 79%"))
        assertTrue(atThreshold.contains("最近删除"))

        val nearCliff = RecorderExportDiagnostics.capacityWarning(RecorderExportDiagnostics.RECORDER_OOM_CHAR_CLIFF - 10L)
        assertTrue(nearCliff.contains("约 99%"))

        val aboveCliff = RecorderExportDiagnostics.capacityWarning(RecorderExportDiagnostics.RECORDER_OOM_CHAR_CLIFF * 2)
        assertTrue(aboveCliff.contains("约 99%"))
    }
}
