package cn.partialy.pm.logging

import cn.partialy.pm.logging.db.LegacyLogSchema
import cn.partialy.pm.logging.db.LogSchema
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSchemaTest {

    @Test
    fun `legacy schema includes all 4 legacy tables and V2 playback source trace columns`() {
        val joined = LegacyLogSchema.ALL_DDL.joinToString("\n")
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS playback_fault_logs"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS playback_fault_state"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS playback_diagnostic_events"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS playback_source_traces"))

        // 验证 V2 换源关键字段未遗漏
        assertTrue(joined.contains("trigger_reason"))
        assertTrue(joined.contains("policy_revision"))
        assertTrue(joined.contains("extra_sources_json"))
        assertTrue(joined.contains("from_physical_cache"))
        assertTrue(joined.contains("timeline_json"))
    }

    @Test
    fun `new schema includes all 4 v1 tables account scope and indexes`() {
        val joined = LogSchema.ALL_DDL.joinToString("\n")
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS log_events"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS log_migrations"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS log_upload_batches"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS log_upload_items"))
        assertTrue(joined.contains("account_scope TEXT NOT NULL DEFAULT 'guest'"))
        assertTrue(joined.contains("idx_log_time"))
        assertTrue(joined.contains("idx_log_category_time"))
        assertTrue(joined.contains("idx_log_trace"))
        assertTrue(joined.contains("idx_log_level_time"))
        assertTrue(joined.contains("idx_log_account_time"))
        assertTrue(joined.contains("idx_log_upload_item"))
    }
}
