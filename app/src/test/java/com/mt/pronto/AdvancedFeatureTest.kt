package com.mt.pronto

import com.mt.pronto.backup.BackupManager
import com.mt.pronto.data.db.MemoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AdvancedFeatureTest {

    @Test
    fun backupEncryptionRoundTripsAndRejectsWrongPassword() {
        val json = """{"format":"shiguang-backup","memories":[{"title":"雨天"}]}"""
        val bytes = BackupManager.encrypt(json, "correct horse")
        assertEquals(json, BackupManager.decrypt(bytes, "correct horse"))
        assertNull(BackupManager.decrypt(bytes, "wrong password"))
    }

    @Test
    fun memoryCodecKeepsTagsAndImageLabels() {
        val memory = MemoryEntity(
            id = 7L,
            title = "在武康路",
            content = "和朋友们散步",
            tags = listOf("人物:小林", "地点:上海", "散步"),
            imageLabels = listOf("梧桐", "街道")
        )
        val encoded = MemoryCodec.encode(memory)
        val decoded = MemoryCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(listOf("人物:小林", "地点:上海", "散步"), decoded!!.tags)
        assertEquals(listOf("梧桐", "街道"), decoded.imageLabels)
    }
}
