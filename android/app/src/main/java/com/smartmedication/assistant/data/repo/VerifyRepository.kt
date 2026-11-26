package com.smartmedication.assistant.data.repo

import com.smartmedication.assistant.data.media.CompressedImage
import com.smartmedication.assistant.data.media.MedicinePhotoStore
import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.data.remote.PlanMedicinePayload
import com.smartmedication.assistant.data.remote.PlanSnapshotPayload
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.VerifyResult
import kotlinx.serialization.json.Json

/**
 * 拍照核对。
 *
 * **本地是权威**：比对的基准是本机的服药计划快照，随照片一起发给后端，
 * 所以核对**不依赖同步是否完成**，也不受后端数据滞后影响。
 *
 * 这个模块只是**辅助核对**：它不决定用户该吃什么药、不改剂量、不做诊断，
 * 也不替代医生或家属确认。
 */
class VerifyRepository(
    private val api: ApiClient,
    /** 参考照片的文件仓库（只在本机，不进远端镜像）。 */
    private val photoStore: MedicinePhotoStore,
    /**
     * 按本地 id 找计划。
     *
     * 用函数注入而不是直接持有 [PlanRepository]：仓库层要能在 JVM 单测里直接测，
     * 而 [PlanRepository] 底下是 LocalStore，要一个真的 Android Context 才起得来。
     */
    private val planProvider: suspend (Long) -> LocalPlan?,
) {

    /**
     * 生产用法：直接接计划仓库。
     *
     * 计划以**本机**为准——所以查的是本地库，不是后端。
     */
    constructor(
        plans: PlanRepository,
        api: ApiClient,
        photoStore: MedicinePhotoStore,
    ) : this(api, photoStore, plans::plan)

    /**
     * 计划快照 JSON——multipart 里 `plan_json` 字段的内容。
     *
     * **`appearance` 没填时传空字符串，绝不传 null**：后端把这个字段声明成
     * `str`，传 null 会让参数校验失败，整个请求被回成「计划信息格式不正确」，
     * 老人根本看不出哪里错了。后端那边「没填外观描述」就等于空字符串。
     */
    suspend fun planJson(plan: LocalPlan): String {
        val payload = PlanSnapshotPayload(
            title = plan.title,
            time = plan.time,
            medicines = plan.medicines.map { medicine ->
                PlanMedicinePayload(
                    name = medicine.name,
                    count = medicine.count,
                    appearance = medicine.appearance.orEmpty(),
                )
            },
        )
        return json.encodeToString(payload)
    }

    /** 按本地 id 取计划并生成快照 JSON；计划不在了返回 null。 */
    suspend fun planJson(planLocalId: Long): String? {
        val plan = planProvider(planLocalId) ?: return null
        return planJson(plan)
    }

    /**
     * 上传照片并核对。
     *
     * 远端 id 一并带上（后端优先用计划快照，远端 id 只是兜底，查不到也不报错）。
     */
    suspend fun verify(plan: LocalPlan, image: CompressedImage): VerifyResult =
        verify(plan, image, loadReferences(plan))

    /**
     * 上传照片并核对，参考照片由调用方给。
     *
     * [references] 的**下标就是 `plan.medicines` 的下标**，null = 那味药没有参考照片。
     * 绝不能压缩掉空缺——那会让后端拿别的药的参考图去比（比对错药，且是静默的）。
     */
    suspend fun verify(
        plan: LocalPlan,
        image: CompressedImage,
        references: List<ByteArray?>,
    ): VerifyResult {
        val result = api.verifyImage(
            imageBytes = image.bytes,
            imageFileName = IMAGE_FILE_NAME,
            imageMediaType = image.mimeType,
            planJson = planJson(plan),
            planId = plan.remoteId,
            references = references,
        )
        return result.toDomain()
    }

    /**
     * 按计划里的顺序读出各味药的参考照片。
     *
     * **读不到（文件没了）就当没有参考照片**（null），不抛异常打断整次核对——
     * 后端会把那味药判成「无法核对，请人工确认」。
     */
    private suspend fun loadReferences(plan: LocalPlan): List<ByteArray?> =
        plan.medicines.map { medicine ->
            val path = medicine.photoPath ?: return@map null
            photoStore.read(path)
        }

    /**
     * 识别一张照片里的药物（**建计划时**用）。
     *
     * 识别只是替用户省打字——认出来的药名可能错，界面必须允许用户改。
     */
    companion object {
        private const val IMAGE_FILE_NAME = "medication.jpg"

        /**
         * 序列化计划快照用的 Json。
         *
         * **显式带上默认值**：没填外观描述时也要把 `"appearance":""` 发出去，
         * 不能因为「没填」就把字段整个丢掉——后端要的是一个明确的空字符串。
         */
        private val json = Json {
            encodeDefaults = true
        }
    }
}
