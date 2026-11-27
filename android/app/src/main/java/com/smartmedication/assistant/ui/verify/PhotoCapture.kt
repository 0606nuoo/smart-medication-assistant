package com.smartmedication.assistant.ui.verify

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * 拍照与选图的"造路径"逻辑。
 *
 * ActivityResult 的 launcher 是**组件级**的，必须在 Composable 里注册，
 * 所以这里只放纯逻辑：文件放哪、Uri 怎么造。
 *
 * **不声明 CAMERA 权限**：走 ACTION_IMAGE_CAPTURE 不需要运行时权限弹窗，
 * 声明了反而多一个弹窗，CAMERA 还是敏感权限，上架要额外说明。
 */
object PhotoCapture {

    /** 相机拍的照片放在 cache/verify/ 下——file_paths.xml 里配的就是这个子目录。 */
    const val CAPTURE_DIR = "verify"

    /** 新建一个待拍摄的文件。 */
    fun newCaptureFile(context: Context): File {
        val dir = File(context.cacheDir, CAPTURE_DIR).apply { mkdirs() }
        return File(dir, "capture_${System.currentTimeMillis()}.jpg")
    }

    /**
     * 交给相机 App 的 Uri。
     *
     * 必须用 FileProvider：第三方相机拿不到 file:// Uri，会直接拒绝拍照。
     * authorities 要和 manifest 里的一致（${applicationId}.fileprovider）。
     */
    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
}
