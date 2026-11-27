package com.smartmedication.assistant.domain.model

/**
 * 拍照核对的结果（界面用的形态）。
 *
 * **界面永远不碰 DTO**：契约的坑（字段名是 snake_case、
 * `source` 可能是空串、差异的原因是一段英文标识）都在映射层消化掉。
 *
 * 这个模块只是**辅助核对**：它不决定用户该吃什么药、不改剂量、不做诊断。
 */
data class VerifyResult(
    /** 识别结果是否与服药计划一致。 */
    val matched: Boolean,
    /** 识别到的药片。 */
    val detected: List<DetectedMedicine>,
    /** 与服药计划的差异。 */
    val differences: List<MedicineDifference>,
    /** 面向用户的结果说明（后端给的中文，直接能显示）。 */
    val resultMessage: String,
    /**
     * 存在无法可靠识别的药片，**必须由人工确认**。
     *
     * 宁可要人工确认，也不能给一个错误的「一致」结论。
     */
    val needsManualConfirmation: Boolean,
)

/** 识别到的一类药片。 */
data class DetectedMedicine(
    val name: String,
    val count: Int,
    /** 置信度 0~1。 */
    val confidence: Double,
    /** "package"（药盒/药板上读到了中文药名）/ "appearance"（散装药片，只读出外观）/ null（来源未知）。 */
    val source: String?,
    /** 识别到的外观描述原文（颜色、形状、刻字）。 */
    val appearance: String?,
    /** 匹配上了计划里的哪味药（计划里的药名）；没匹配上为 null。 */
    val matchedName: String?,
)

/** 与服药计划的差异。 */
data class MedicineDifference(
    val name: String,
    /** 计划里要的片数。 */
    val expected: Int,
    /** 实际拍到的片数。 */
    val detected: Int,
    /** "missing" / "extra" / "count_mismatch"；后端没给就是 null。 */
    val reason: String?,
)

/**
 * AI 识别药物的结果（**建计划时**用）。
 *
 * **识别只是替用户省打字**：name 可能认错，用户可以改。
 * 真正作为核对基准的是**照片**，不是这段文字——
 * 所以「AI 识别成功」**不是**建计划的硬前置。
 */
data class IdentifyResult(
    /** 识别出的药物名称。可能认错，允许用户改。 */
    val name: String,
    /** 外观描述（颜色、形状、刻字），回填到计划的 `appearance` 字段。 */
    val appearance: String,
    /** 一句话的整体描述（包装形态等），仅供显示。 */
    val description: String,
    /** 照片里数出的片数。 */
    val count: Int,
    /** 识别置信度 0~1。 */
    val confidence: Double,
    /**
     * 存好的参考照片相对路径（filesDir/medicine_photos/xxx.jpg）。
     * 空串 = 还没存。
     */
    val photoPath: String = "",
)
