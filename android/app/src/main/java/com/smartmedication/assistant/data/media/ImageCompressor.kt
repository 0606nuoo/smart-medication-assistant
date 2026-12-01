package com.smartmedication.assistant.data.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

// ============================================================================
// 纯函数部分：压缩决策。不碰 android.graphics，JVM 单测能直接跑。
// ============================================================================

/** 照片长边的上限（像素）。超过就没必要了，识别用不着更细。 */
const val MAX_EDGE = 1280

/** 照片体积的上限（字节）。后端按 1.5MB 拒收，客户端自己先压到位。 */
const val MAX_BYTES = 900 * 1024

/** 长边的下限（像素）：再小就认不出药片了，宁可超体积也不能压到这么小。 */
const val MIN_EDGE = 640

/** 最多压几轮。压不动就认了，不能无限压。 */
const val MAX_ATTEMPTS = 4

/** 每缩一轮，长边乘的系数。 */
const val SHRINK_FACTOR = 0.85

/** 质量档位：从 85 逐级降到 65。降到 65 还超就改缩边。 */
val QUALITY_STEPS = listOf(85, 75, 65)

/**
 * 一轮压缩的决策。
 *
 * @param quality 本轮 JPEG 质量
 * @param targetEdge 本轮的目标长边（像素）；null = 这一轮只降质量，不缩边
 */
data class CompressionStep(
    val quality: Int,
    val targetEdge: Int?,
)

/**
 * 下一轮压缩该怎么压（纯函数）。
 *
 * 规则：
 * - 已经小于 [MAX_BYTES]：不用再压了，返回 null；
 * - 质量档位还没用完（85 → 75 → 65）：先降质量，不缩边；
 * - 质量用完还超：质量保持 65，长边 × [SHRINK_FACTOR]；
 * - 缩边后长边不得小于 [MIN_EDGE]（再小就认不出药片了）；
 * - 轮数用完（[MAX_ATTEMPTS]）：压不下去了，返回 null。
 *
 * @param currentMaxEdge 当前图片的长边（像素）
 * @param encodedBytes 当前这一轮编码出来的字节数
 * @param usedSteps 已经压过几轮（第一轮是 85 质量、不缩边）
 */
fun nextCompressionStep(
    currentMaxEdge: Int,
    encodedBytes: Int,
    usedSteps: Int,
): CompressionStep? {
    if (encodedBytes <= MAX_BYTES) return null
    if (usedSteps >= MAX_ATTEMPTS) return null

    val quality = QUALITY_STEPS[usedSteps.coerceIn(0, QUALITY_STEPS.lastIndex)]
    val shrink = usedSteps > QUALITY_STEPS.lastIndex
    val targetEdge = if (shrink) {
        max(MIN_EDGE, (currentMaxEdge * SHRINK_FACTOR).toInt())
    } else {
        null
    }
    return CompressionStep(quality = quality, targetEdge = targetEdge)
}

// ============================================================================
// Android 胶水部分：真正的解码、旋转、缩放、编码。
// ============================================================================

/**
 * 压好的照片。
 *
 * 注意 [bytes] 是数组：data class 的 equals/hashCode 按**引用**比，
 * 两张内容相同的照片不相等——这里不拿它做集合键，别踩这个坑。
 */
data class CompressedImage(
    val bytes: ByteArray,
    /** "image/jpeg"。 */
    val mimeType: String,
    val width: Int,
    val height: Int,
)

/**
 * 粗采样的倍数（纯函数，好让 JVM 单测直接测）。
 *
 * ⚠️ **只能按 2 的幂采样**（`inSampleSize` 的限制），所以 12MP 的 4032 长边
 * 最优解就是采样 2 倍 → 2016×1512 ≈ 3MP。
 * 再采一次（1008）就小于 1280 了，缩回去要放大量，画质反而更差。
 */
internal fun calculateInSampleSizeForTest(width: Int, height: Int, maxEdge: Int): Int {
    var sampleSize = 1
    var longEdge = maxOf(width, height)
    while (longEdge / 2 >= maxEdge) {
        longEdge /= 2
        sampleSize *= 2
    }
    return sampleSize
}

/**
 * 一条位图在某个像素数下占多少字节（ARGB_8888 = 4 字节/像素）。
 */
internal fun bitmapBytes(pixels: Int): Int = pixels * 4

/**
 * 「解码 → 旋转」这条路上的**内存峰值**（字节）。
 *
 * 旋转会**另外分配**一张位图，所以峰值是两张图之和：
 * 源图还在的时候，新分配的那张已经要占内存了。
 *
 * 纯函数，好让 JVM 单测直接测——这个数字决定老年机上会不会闪退。
 */
internal fun peakBytes(source: Int, rotated: Int): Int =
    bitmapBytes(source) + bitmapBytes(rotated)

/**
 * 照片压缩。
 *
 * 手机直出照片是 12MP：`BitmapFactory.decodeByteArray` 直接解会 OOM，
 * 所以先 `inJustDecodeBounds` 量尺寸、再用 `inSampleSize` 粗采样，
 * 最后才精确缩放到长边 ≤ [MAX_EDGE]。
 *
 * **EXIF 旋转必须处理**：相机竖拍的照片靠 EXIF Orientation 标记，
 * 而 `BitmapFactory` **不认**这个标记——不处理的话传上去的照片是躺着的，
 * 识别率直接崩，用户还完全看不出为什么。
 */
object ImageCompressor {

    /** 压到长边 ≤ [MAX_EDGE] 且体积 < [MAX_BYTES]，返回 JPEG 字节。 */
    suspend fun compress(imageBytes: ByteArray): CompressedImage = withContext(Dispatchers.IO) {
        require(imageBytes.isNotEmpty()) { "图片为空" }

        // 先只量尺寸，不解像素：这一步不占内存。
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "图片无法解析" }

        // 粗采样：把 12MP 压到还够用的量级，再精确缩放。
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE)
        }
        var bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, options)
            ?: throw IllegalArgumentException("图片无法解析")

        // ⚠️ **先缩放，再旋转**（顺序很重要）。
        //
        // 原来反过来：解码 3MP → EXIF 旋转（**再分配一张 3MP**）→ 缩放。
        // 峰值 = 3MP + 3MP ≈ **24MB**。
        //
        // 现在：解码 3MP → 缩到 1280（约 1.2MP）→ 在小图上旋转（再分配 1.2MP）。
        // 峰值 = 3MP + 1.2MP ≈ **17MB**。
        //
        // 差的那 7MB 在 64MB heap 的老年机上就是「有余」与「OOM」的区别。
        //
        // ⚠️ **画质不受影响**：旋转与缩放的先后只影响重采样顺序，
        // 而且旋转不改变长边（1280 的长边转完还是 1280）。
        bitmap = scaleToMaxEdge(bitmap, MAX_EDGE)
        // 相机竖拍的照片是躺着的：按 EXIF 转回来。
        bitmap = applyExifRotation(imageBytes, bitmap)

        var current = bitmap
        var maxEdge = max(current.width, current.height)
        var step = CompressionStep(quality = QUALITY_STEPS.first(), targetEdge = null)
        var encoded = encodeJpeg(current, step.quality)
        var usedSteps = 1

        // 体积还是超：按纯函数规则降质量、缩边，最多 MAX_ATTEMPTS 轮。
        while (encoded.size > MAX_BYTES) {
            val next = nextCompressionStep(maxEdge, encoded.size, usedSteps) ?: break
            if (next.targetEdge != null && next.targetEdge < maxEdge) {
                current = scaleToMaxEdge(current, next.targetEdge)
                maxEdge = max(current.width, current.height)
            }
            encoded = encodeJpeg(current, next.quality)
            usedSteps++
        }

        val result = CompressedImage(
            bytes = encoded,
            mimeType = MIME_JPEG,
            width = current.width,
            height = current.height,
        )
        current.recycle()
        result
    }

    /**
     * 粗采样的倍数：解出来的图还要够缩到 MAX_EDGE，但别过度采样。
     *
     * ⚠️ **只能按 2 的幂采样**（`inSampleSize` 的限制），所以 12MP 的 4032 长边
     * 最优解就是采样 2 倍 → 2016×1512 ≈ 3MP。
     * 再采一次（1008）就小于 1280 了，缩回去要放大量，画质反而更差。
     *
     * 真正的内存峰值不在采样，在**旋转与缩放的顺序**（见 [compress]）。
     */
    private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int =
        calculateInSampleSizeForTest(width, height, maxEdge)

    /** 按 EXIF Orientation 把照片转正。 */
    private fun applyExifRotation(imageBytes: ByteArray, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            // 平台的 ExifInterface 只收 File / InputStream / String，
            // 没有收字节数组的构造器——用输入流即可（API 24+，本项目 minSdk 26）。
            ExifInterface(imageBytes.inputStream()).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true,
        )
        if (rotated != bitmap) bitmap.recycle()
        return rotated
    }

    /** 精确缩放到长边 ≤ [maxEdge]。 */
    private fun scaleToMaxEdge(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = max(bitmap.width, bitmap.height)
        if (longEdge <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / longEdge
        val width = max(1, (bitmap.width * ratio).roundToInt())
        val height = max(1, (bitmap.height * ratio).roundToInt())
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        if (scaled != bitmap) bitmap.recycle()
        return scaled
    }

    /** 编码成 JPEG。 */
    private fun encodeJpeg(bitmap: Bitmap, quality: Int): ByteArray {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        return stream.toByteArray()
    }

    private const val MIME_JPEG = "image/jpeg"
}

/**
 * 把字节解成预览用的图（界面拍照预览用）。
 *
 * 不引 Coil/Glide：预览只是一张图，直接解就行。
 *
 * ⚠️ **要采样**：原来全尺寸解 12MP ≈ **48MB**（ARGB_8888）。
 * 预览在屏幕上最多显示几百像素，解那么大的图纯属浪费——
 * 老年机上这就是「拍完照界面卡住/闪退」的来源。
 * 预览目标 [PREVIEW_EDGE] 足够（屏幕上看着清楚）。
 */
fun decodePreviewImage(bytes: ByteArray): ImageBitmap? {
    // 先只量尺寸，不解像素：这一步不占内存。
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val options = BitmapFactory.Options().apply {
        inSampleSize = calculateInSampleSizeForTest(
            bounds.outWidth,
            bounds.outHeight,
            PREVIEW_EDGE,
        )
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}

/** 预览图的目标长边（像素）。 */
private const val PREVIEW_EDGE = 512
