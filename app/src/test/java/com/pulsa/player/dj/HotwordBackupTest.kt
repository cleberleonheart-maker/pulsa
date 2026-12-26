package com.pulsa.player.dj

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotwordBackupTest {

    @Test
    fun attachRevalidatesAndRestoresCanonicalSample() {
        val sample = HotwordSample.encode(16000, floatArrayOf(0.1f, 0.6f, 0.9f, 0.3f))
        val backup = JSONObject()
        HotwordBackup.attach(backup, sample, enabled = false)
        assertEquals(sample, backup.getString(HotwordBackup.KEY_SAMPLE))
        val restored = HotwordBackup.read(backup)
        assertEquals(sample, restored?.sample)
        assertFalse(restored!!.enabled)
    }

    @Test
    fun corruptSampleIsNeverWrittenOrRead() {
        val backup = JSONObject()
        HotwordBackup.attach(backup, "pw1|16000|NaN,2.0", enabled = true)
        assertFalse(backup.has(HotwordBackup.KEY_SAMPLE))
        assertNull(HotwordBackup.read(backup))
        backup.put(HotwordBackup.KEY_SAMPLE, 12345)
        assertNull(HotwordBackup.read(backup))
    }

    @Test
    fun legacyBackupWithoutKeyReadsAsNull() {
        assertNull(HotwordBackup.read(null))
        assertNull(HotwordBackup.read(JSONObject().put("backup_version", 1)))
        val sample = HotwordSample.encode(16000, floatArrayOf(0.2f, 0.8f))
        val backup = JSONObject().put(HotwordBackup.KEY_SAMPLE, sample)
        assertTrue(HotwordBackup.read(backup)?.enabled == true)
    }
}
