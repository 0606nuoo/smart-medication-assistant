package com.smartmedication.assistant.data.media

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 从 Uri 读出照片字节。
 *
 * 界面层不该自己碰 ContentResolver，ViewModel 里也不该有 Context：
 * 这一层由 AppContainer 用 appContext 创建后注入，
 * ViewModel 只拿到一个能读字节的接口。
 *
 * **抽成接口**是为了能在 JVM 单测里换掉真的那个——
 * 真的那个要 ContentResolver（要 Android Context），
 * 而 `Uri` 在 JVM 单测里也构造不出来。
 */
interface PhotoBytesReader {

    /**
     * 读出照片字节；读不到就抛异常。
     *
     * 异常消息只留一句中文提示，**不带** Uri（Uri 里可能有用户相册里的路径）。
     */
    suspend fun read(uri: Uri): ByteArray
}

/**
 * 真的那个：走 ContentResolver。
 *
 * 读字节必须离开主线程——一张手机照片有好几兆，主线程读会掉帧。
 */
class ContentResolverPhotoBytesReader(
    private val resolver: ContentResolver,
) : PhotoBytesReader {

    override suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        resolver.openInputStream(uri)?.use { stream -> stream.readBytes() }
            ?: throw IllegalStateException("照片读取失败")
    }
}
