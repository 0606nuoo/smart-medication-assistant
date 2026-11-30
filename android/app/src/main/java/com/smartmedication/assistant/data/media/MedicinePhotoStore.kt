package com.smartmedication.assistant.data.media

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 参考照片的**文件仓库**。
 *
 * 参考照片是「建计划时拍的那张」——它就是以后核对的基准，所以：
 *
 * - 存 `filesDir/medicine_photos/`，⚠️ **不是 `cacheDir`**：
 *   系统会清 cacheDir，参考图丢了就再也核不了；
 * - 库里只存**相对路径**（如 `medicine_photos/xxx.jpg`），不存图片本身。
 *
 * > ⚠️ **绝不能把图片 base64 塞进本地库那个单 key JSON**：
 * > `LocalStore.mutate` 每次都要「解码整份 → 改 → 编码整份 → 写回」，
 * > 一张 900KB 的图进 JSON 就是 1.2MB，改个计划名都要全量重写；
 * > 而且 base64 混进 JSON 后，任何一处把库内容打进日志的路径
 * > 都会泄漏整张照片（本地库是健康数据）。
 *
 * **一个存储一个主人**：这个类只在 `AppContainer` 里创建。
 */
class MedicinePhotoStore(
    private val filesDir: File,
    /**
     * 文件读写用的调度器。
     *
     * 默认 [Dispatchers.IO]（真实设备上就该在后台线程做，别卡界面）。
     *
     * 单测里换成 [Dispatchers.Unconfined]：存/读/删就在调用处**同步完成**。
     * ⚠️ 这不是可有可无的测试洁癖——`removeMedicine` 删照片是在
     * `viewModelScope.launch` 里做的（不阻塞界面），而「照片被删掉了」
     * 这类断言紧跟着就去读文件：**删和读在两个 IO 线程上赛跑**。
     * 断言不能靠运气（本地通常删赢，CI 机器上读赢过一次）。
     */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    /** 由 `AppContainer` 用 appContext 创建。 */
    constructor(context: Context) : this(context.applicationContext.filesDir)

    /** 参考照片的目录名（相对于 filesDir）。 */
    private val photoDir: File get() = File(filesDir, DIR_NAME)

    /** 文件名自增序号：同一毫秒存两张也不会撞名。 */
    private val counter = AtomicLong(0L)

    /**
     * 存一张照片，返回**相对路径**（如 `medicine_photos/xxx.jpg`）。
     *
     * 相对路径是为了让本地库在不同设备/不同安装目录下都能用——
     * 绝对路径一换机就失效了。
     */
    suspend fun save(bytes: ByteArray): String = withContext(ioDispatcher) {
        require(bytes.isNotEmpty()) { "图片为空" }
        val dir = photoDir
        if (!dir.exists()) dir.mkdirs()
        val name = "med_${System.currentTimeMillis()}_${counter.incrementAndGet()}.jpg"
        File(dir, name).writeBytes(bytes)
        "$DIR_NAME/$name"
    }

    /**
     * 读出照片字节；文件不在（或读不了）返回 **null**，**不抛异常**。
     *
     * 返回 null 而不是抛异常，是因为「参考照片没了」不该打断整次核对——
     * 那味药当成没参考照片（后端会判「无法核对，请人工确认」）。
     */
    suspend fun read(path: String): ByteArray? = withContext(ioDispatcher) {
        val file = resolvePhotoFile(filesDir, path) ?: return@withContext null
        if (!file.isFile) return@withContext null
        runCatching { file.readBytes() }.getOrNull()
    }

    /** 删掉一张照片；文件不在就当已经删过了。 */
    suspend fun delete(path: String) = withContext(ioDispatcher) {
        val file = resolvePhotoFile(filesDir, path) ?: return@withContext
        runCatching { file.delete() }
        Unit
    }

    companion object {
        /** 参考照片目录名（相对于 filesDir）。 */
        const val DIR_NAME = "medicine_photos"
    }
}

/**
 * 路径穿越防护的**纯逻辑**：把相对路径解析到参考照片目录内，解析后跑出去就拒绝。
 *
 * 相对路径是本地库里的字符串——它虽然是自己写进去的，但库文件是**可被替换**的
 * （备份恢复、adb 拉下来改一改）。所以不能假设它一定老实。
 *
 * `../../etc/passwd` 这种路径必须被拒掉：
 * 否则「读一张照片」就能读到应用私有目录外的任何文件。
 */
internal fun resolvePhotoFile(filesDir: File, relativePath: String): File? {
    if (relativePath.isBlank()) return null
    val photoDir = File(filesDir, MedicinePhotoStore.DIR_NAME).canonicalFile
    val candidate = File(filesDir, relativePath).canonicalFile
    // 必须在目录**之内**（用分隔符收尾，免得 `medicine_photos_evil` 混进来）。
    val prefix = photoDir.path + File.separator
    if (!candidate.path.startsWith(prefix)) return null
    return candidate
}
