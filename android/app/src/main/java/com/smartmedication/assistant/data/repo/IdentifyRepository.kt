package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.media.CompressedImage
import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.domain.model.IdentifyResult

/**
 * AI 识别药物（**建计划时**用）。
 *
 * 与「拍照核对」是**两件事、两个端点**：
 * 识别读药名（`POST /ai/identify`），核对比图（`POST /verify-image`）。
 * 别把两者混成一个。
 *
 * 识别只是**替用户省打字**：认出来的药名可能错，客户端必须允许用户改。
 */
interface IdentifyRepository {

    /** 识别一张照片里的药物。 */
    suspend fun identify(image: CompressedImage): IdentifyResult
}

/** 真的那个：走 [ApiClient]。 */
class ApiIdentifyRepository(
    private val api: ApiClient,
) : IdentifyRepository {

    override suspend fun identify(image: CompressedImage): IdentifyResult =
        api.identifyMedicine(
            imageBytes = image.bytes,
            imageFileName = IMAGE_FILE_NAME,
            imageMediaType = image.mimeType,
        ).toDomain()

    companion object {
        private const val IMAGE_FILE_NAME = "medication.jpg"
    }
}
