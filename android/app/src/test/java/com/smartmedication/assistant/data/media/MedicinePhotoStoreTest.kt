package com.smartmedication.assistant.data.media

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 参考照片的文件仓库。
 *
 * 钉两件要紧的事：
 * - 存的是 **filesDir**（不是 cacheDir——系统会清 cacheDir，参考图丢了就核不了）；
 * - **路径穿越被拒**：库里存的相对路径是可被替换的（备份恢复、adb 改文件），
 *   不能假设它一定老实。
 */
class MedicinePhotoStoreTest {

    private lateinit var filesDir: File
    private lateinit var store: MedicinePhotoStore

    @Before
    fun setUp() {
        filesDir = Files.createTempDirectory("sma-photo-store").toFile()
        store = MedicinePhotoStore(filesDir)
    }

    @Test
    fun `存进去的是相对路径 不是绝对路径`() = runBlocking {
        val path = store.save(byteArrayOf(1, 2, 3))

        assertTrue("必须是相对路径：$path", !path.startsWith("/"))
        assertTrue("路径要指向照片目录：$path", path.startsWith("medicine_photos/"))
    }

    @Test
    fun `存在 filesDir 而不是 cacheDir`() {
        assertEquals(
            "照片目录必须在 filesDir 里面",
            File(filesDir, "medicine_photos").canonicalFile.parentFile,
            filesDir.canonicalFile,
        )
        // 目录名不能是 cache 之类：系统会清 cacheDir，参考图丢了就核不了。
        assertEquals("medicine_photos", MedicinePhotoStore.DIR_NAME)
        assertFalse(
            "参考照片不能存在 cache 目录下",
            MedicinePhotoStore.DIR_NAME.contains("cache", ignoreCase = true),
        )
    }

    @Test
    fun `读得回来`() = runBlocking {
        val path = store.save(byteArrayOf(7, 7, 7))

        val bytes = store.read(path)

        assertEquals(3, bytes?.size)
        assertEquals(7.toByte(), bytes?.get(0))
    }

    @Test
    fun `文件不在时读出来是空而不是抛异常`() = runBlocking {
        assertNull(store.read("medicine_photos/not-there.jpg"))
        assertNull(store.read(""))
    }

    @Test
    fun `删掉之后读不到`() = runBlocking {
        val path = store.save(byteArrayOf(1))

        store.delete(path)

        assertNull(store.read(path))
    }

    @Test
    fun `路径穿越被拒掉`() = runBlocking {
        // 目录外放一个「敏感文件」，路径穿越若生效就能读到它。
        val secret = File(filesDir, "secret.txt")
        secret.writeText("不该被读到")

        assertNull("上跳一层必须被拒", store.read("../secret.txt"))
        assertNull("多级上跳必须被拒", store.read("medicine_photos/../../secret.txt"))
        assertNull("绝对路径必须被拒", store.read(secret.absolutePath))
        assertNull("空路径必须被拒", store.read(""))
    }

    @Test
    fun `删不存在的文件也不报错`() = runBlocking {
        store.delete("medicine_photos/not-there.jpg")
        store.delete("../escape.jpg")
    }

    @Test
    fun `照片目录本身不算越界`() = runBlocking {
        // 目录本身在目录内——只是里面没有文件。
        assertNull(store.read("medicine_photos"))
        assertFalse(File(filesDir, "medicine_photos").exists() &&
            File(filesDir, "medicine_photos").isFile)
    }
}
