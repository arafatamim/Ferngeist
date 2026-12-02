package com.tamimarafat.ferngeist.core.common.blob

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Base64
import java.util.concurrent.TimeUnit

class BlobCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `least recently used blobs are evicted when the budget is exceeded`() {
        val cache = BlobCache(temporary.root)
        val first = cache.put(encoded("abc"))!!
        val second = cache.put(encoded("def"))!!
        val firstFile = temporary.root.resolve(first)
        val secondFile = temporary.root.resolve(second)
        RandomAccessFile(firstFile, "rw").use { it.setLength(50L * 1024 * 1024) }
        RandomAccessFile(secondFile, "rw").use { it.setLength(50L * 1024 * 1024) }
        firstFile.setLastModified(System.currentTimeMillis() - 2000)
        secondFile.setLastModified(System.currentTimeMillis() - 1000)
        cache.use(first) { it.length() }
        cache.put(encoded("ghi"))
        assertNull(cache.use(second) { it.length() })
        assertNotNull(cache.use(first) { it.length() })
    }

    @Test
    fun `expired blobs are unavailable`() {
        val cache = BlobCache(temporary.root)
        val key = cache.put(encoded("abc"))!!
        temporary.root.resolve(key).setLastModified(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(15))
        cache.clean()
        assertNull(cache.use(key) { it.readBytes() })
        assertFalse(temporary.root.listFiles()!!.any { it.isFile })
    }

    @Test
    fun `reads expire only the requested blob`() {
        val cache = BlobCache(temporary.root)
        val checked = cache.put(encoded("check"))!!
        val opened = cache.put(encoded("open"))!!
        val unrelated = cache.put(encoded("unrelated"))!!
        val expiredAt = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(15)
        val checkedFile = temporary.root.resolve(checked)
        val openedFile = temporary.root.resolve(opened)
        val unrelatedFile = temporary.root.resolve(unrelated)
        assertTrue(checkedFile.setLastModified(expiredAt))
        assertTrue(openedFile.setLastModified(expiredAt))
        assertTrue(unrelatedFile.setLastModified(expiredAt))

        assertFalse(cache.contains(checked))
        assertNull(cache.use(opened) { it.length() })
        assertFalse(checkedFile.exists())
        assertFalse(openedFile.exists())
        assertTrue(unrelatedFile.exists())
    }

    @Test
    fun `invalid base64 leaves no partial file`() {
        val cache = BlobCache(temporary.root)
        assertThrows(IOException::class.java) { cache.put("aGVsbG8!") }
        assertFalse(temporary.root.listFiles()!!.any { it.isFile })
    }

    private fun encoded(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())
}
