package com.smartmedication.assistant.ui.plans

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.media.CompressedImage
import com.smartmedication.assistant.data.media.ImageCompressor
import com.smartmedication.assistant.data.media.MedicinePhotoStore
import com.smartmedication.assistant.data.media.PhotoBytesReader
import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.data.repo.IdentifyRepository
import com.smartmedication.assistant.data.repo.PlanFormRepository
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.domain.model.IdentifyResult
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.domain.model.RepeatType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 表单里的一条药物。数量用字符串存：输入过程中允许空串，保存时才校验。 */
data class MedicineForm(
    val name: String = "",
    val count: String = "1",
    val note: String = "",
    /**
     * 外观描述（可选）：由 AI 识别回填，可改。空串 = 没填。
     *
     * 它**给人看**，不参与身份认定——身份靠图对图。
     */
    val appearance: String = "",
    /** 参考照片：设备本地的相对路径。null = 这味药还没拍照。 */
    val photoPath: String? = null,
)

/**
 * 「识别药物」子流程的状态。
 *
 * **不复用 `UiState`**：那一套是「加载中 / 加载失败 / 内容」，
 * 而这里有**四件**必须分得开的事：
 * 「还没选图」「正在识别」「有结果了」「失败了」。
 *
 * 尤其：识别失败**不是**「没有结果」——照片还在，用户可以手动填药名。
 */
sealed interface IdentifyPhase {
    /** 还没选图（或刚打开）。 */
    data object Idle : IdentifyPhase

    /** 正在压缩 + 上传 + 识别。 */
    data object Working : IdentifyPhase

    /** 识别出来了。[result] 里的药名**允许用户改**。 */
    data class Done(val result: IdentifyResult) : IdentifyPhase

    /** 失败：网络、没配 AI、图片太大……用后端给的原文。 */
    data class Failed(val message: String) : IdentifyPhase
}

/**
 * 「识别药物」子流程里**正在编辑**的内容（AI 回填，用户可以改）。
 *
 * 与 [IdentifyPhase.Done] 里的 [IdentifyResult] 分开：
 * 那个是**这次识别的原始结果**，这个是**用户正在改的内容**。
 */
data class IdentifyDraft(
    val name: String = "",
    val appearance: String = "",
    /** 数量用字符串存：输入过程中允许空串，提交时才校验。 */
    val count: String = "1",
    /** 识别置信度 0~1；只是给用户看的参考值。 */
    val confidence: Double = 0.0,
    /** 已经存好的参考照片相对路径。null = 还没拍照。 */
    val photoPath: String? = null,
)

/** 表单的校验与保存状态。 */
sealed interface FormState {
    data object Editing : FormState
    data object Saving : FormState

    /** 校验没过：还没保存。 */
    data class Invalid(val message: String) : FormState

    /** 保存失败：没保存成功。 */
    data class Failed(val message: String) : FormState

    /** 保存成功。[warning] 非空表示"存上了，但闹钟没排成功"——要说给用户听。 */
    data class Saved(val warning: String? = null) : FormState
}

/**
 * 服药计划表单（新建 / 编辑）。
 *
 * 保存**先落本地**：断网时老人的修改也丢不了。
 * 闹钟重排与同步由 [PlanFormRepository] 在写完之后触发。
 *
 * ## 照片是必填的，「AI 识别成功」不是
 *
 * 建计划时每味药都要拍一张**参考照片**——它就是以后核对的基准，
 * 没图就无从核对。
 *
 * 但**必填的是「照片」，不是「AI 识别成功」**：
 * AI 挂了、拍糊了，用户自己手打药名照样能把这一味药加进计划。
 * 若把「AI 识别成功」也设成硬前置，AI 一挂就完全没法建计划——那是把
 * 「辅助」变成了「前提」。
 */
class PlanFormViewModel(
    private val repository: PlanFormRepository,
    private val identifyRepository: IdentifyRepository,
    private val photoReader: PhotoBytesReader,
    private val photoStore: MedicinePhotoStore,
    /**
     * 压缩照片。
     *
     * 抽成参数是为了能在 JVM 单测里换掉——`android.graphics` 在单测里不可用。
     */
    private val compress: suspend (ByteArray) -> CompressedImage = ImageCompressor::compress,
) : ViewModel() {

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _time = MutableStateFlow(DEFAULT_TIME)
    val time: StateFlow<String> = _time.asStateFlow()

    private val _repeat = MutableStateFlow(
        RepeatRule(startDate = LocalDate.now().toString()),
    )
    val repeat: StateFlow<RepeatRule> = _repeat.asStateFlow()

    private val _medicines = MutableStateFlow(listOf(MedicineForm()))
    val medicines: StateFlow<List<MedicineForm>> = _medicines.asStateFlow()

    private val _formState = MutableStateFlow<FormState>(FormState.Editing)
    val formState: StateFlow<FormState> = _formState.asStateFlow()

    // ---------- 识别药物子流程 ----------

    private val _identifySheetOpen = MutableStateFlow(false)
    val identifySheetOpen: StateFlow<Boolean> = _identifySheetOpen.asStateFlow()

    private val _identifyPhase = MutableStateFlow<IdentifyPhase>(IdentifyPhase.Idle)
    val identifyPhase: StateFlow<IdentifyPhase> = _identifyPhase.asStateFlow()

    private val _identifyDraft = MutableStateFlow(IdentifyDraft())
    val identifyDraft: StateFlow<IdentifyDraft> = _identifyDraft.asStateFlow()

    /** 正在编辑的那味药的下标；null = 新增一味药。 */
    private val _identifyTargetIndex = MutableStateFlow<Int?>(null)
    val identifyTargetIndex: StateFlow<Int?> = _identifyTargetIndex.asStateFlow()

    /** 编辑模式下的**本地**计划 id；null 表示新建。 */
    private var planLocalId: Long? = null

    /** 正在从本地库读计划详情。表单在它完成前不让编辑。 */
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** 上一次压缩好的照片：重试时**用同一张**重传（网络抖一下不该重拍）。 */
    private var lastCompressed: CompressedImage? = null

    /** 只加载一次：旋转屏幕时 LaunchedEffect 会重跑，重跑就会把用户填的冲掉。 */
    private var started = false

    fun start(existingPlanLocalId: Long?) {
        if (started) return
        started = true
        planLocalId = existingPlanLocalId
        if (existingPlanLocalId == null) return

        _loading.value = true
        viewModelScope.launch {
            try {
                val plan = repository.plan(existingPlanLocalId)
                if (plan == null) {
                    _formState.value = FormState.Failed("这条计划已经不在了")
                    return@launch
                }
                _title.value = plan.title
                _time.value = TimeFormat.normalize(plan.time) ?: plan.time
                _repeat.value = plan.repeat
                _medicines.value = plan.medicines.map {
                    MedicineForm(
                        name = it.name,
                        count = it.count.toString(),
                        note = it.note ?: "",
                        appearance = it.appearance ?: "",
                        // 老计划可能没有参考照片（那是上一版建的）——编辑时不用重拍。
                        photoPath = it.photoPath,
                    )
                }.ifEmpty { listOf(MedicineForm()) }
            } finally {
                _loading.value = false
            }
        }
    }

    fun onTitleChange(value: String) {
        _title.value = value
    }

    fun onTimeChange(value: String) {
        _time.value = value
    }

    fun onRepeatChange(value: RepeatRule) {
        _repeat.value = value
    }

    fun onMedicineChange(index: Int, transform: (MedicineForm) -> MedicineForm) {
        _medicines.value = _medicines.value.mapIndexed { i, form ->
            if (i == index) transform(form) else form
        }
    }

    /**
     * 删一味药。
     *
     * **连它的参考照片一起删**：照片是本机文件，留在那儿就是垃圾；
     * 而且本地库里的路径会指向一个不存在的文件。
     */
    fun removeMedicine(index: Int) {
        val current = _medicines.value
        if (current.size <= 1) return
        current.getOrNull(index)?.photoPath?.let { path ->
            viewModelScope.launch { photoStore.delete(path) }
        }
        _medicines.value = current.filterIndexed { i, _ -> i != index }
    }

    // ---------- 识别药物子流程 ----------

    /**
     * 打开「识别药物」子流程。
     *
     * [index] 为 null = 新增一味药；不为 null = 编辑那一味药，
     * 预填它现在的药名、外观、数量与照片。
     */
    fun openIdentify(index: Int?) {
        val existing = index?.let { _medicines.value.getOrNull(it) }
        _identifyTargetIndex.value = index
        _identifySheetOpen.value = true
        _identifyPhase.value = IdentifyPhase.Idle
        lastCompressed = null
        _identifyDraft.value = IdentifyDraft(
            name = existing?.name.orEmpty(),
            appearance = existing?.appearance.orEmpty(),
            count = existing?.count ?: "1",
            // 已有照片就先用着（编辑老计划时**不用重拍**）。
            photoPath = existing?.photoPath,
        )
    }

    /** 关闭子流程，**不**把这一味药加进计划。 */
    fun dismissIdentify() {
        // 这次拍的照片没人要了 → 删掉，别在 filesDir 里留垃圾。
        val pending = _identifyDraft.value.photoPath
        val original = originalPhotoPath()
        if (pending != null && pending != original) {
            viewModelScope.launch { photoStore.delete(pending) }
        }
        _identifySheetOpen.value = false
        _identifyPhase.value = IdentifyPhase.Idle
        _identifyTargetIndex.value = null
        lastCompressed = null
        _identifyDraft.value = IdentifyDraft()
    }

    /** 拍完/选完：读字节 → 压缩 → 存参考照片 → 识别。 */
    fun onIdentifyPhoto(uri: Uri) {
        viewModelScope.launch {
            val bytes = runCatching { photoReader.read(uri) }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                _identifyPhase.value = IdentifyPhase.Failed("照片读取失败，请重新拍照")
                return@launch
            }
            identifyAndStore(bytes)
        }
    }

    /** 直接给字节（相机/相册已经读出来了）。 */
    fun onIdentifyBytes(bytes: ByteArray) {
        viewModelScope.launch { identifyAndStore(bytes) }
    }

    /**
     * 压缩 → 存参考照片 → 调识别。
     *
     * ⚠️ **照片先存，识别在后**：识别失败时照片照样在——
     * 用户可以「手动填写」照样把这一味药加进计划，**不要让用户重拍**。
     */
    internal suspend fun identifyAndStore(rawBytes: ByteArray) {
        if (_identifyPhase.value is IdentifyPhase.Working) return
        _identifyPhase.value = IdentifyPhase.Working

        val compressed = try {
            compress(rawBytes)
        } catch (e: Exception) {
            _identifyPhase.value = IdentifyPhase.Failed(e.message ?: "照片处理失败，请重新拍照")
            return
        }
        lastCompressed = compressed

        // 存参考照片（**filesDir**，不是 cacheDir——系统会清 cacheDir）。
        val saved = try {
            photoStore.save(compressed.bytes)
        } catch (e: Exception) {
            null
        }
        if (saved != null) {
            val previous = _identifyDraft.value.photoPath
            _identifyDraft.value = _identifyDraft.value.copy(photoPath = saved)
            // 同一味药又拍了一张 → 上一张没用了，删掉。
            if (previous != null && previous != saved) {
                photoStore.delete(previous)
            }
        }

        requestIdentify(compressed)
    }

    /** 调识别接口，把结果回填成草稿。 */
    internal suspend fun requestIdentify(compressed: CompressedImage) {
        _identifyPhase.value = IdentifyPhase.Working
        try {
            val result = identifyRepository.identify(compressed)
            _identifyDraft.value = _identifyDraft.value.copy(
                name = result.name,
                appearance = result.appearance,
                count = result.count.toString(),
                confidence = result.confidence,
            )
            _identifyPhase.value = IdentifyPhase.Done(
                IdentifyResult(
                    name = result.name,
                    appearance = result.appearance,
                    count = result.count,
                    confidence = result.confidence,
                    photoPath = _identifyDraft.value.photoPath.orEmpty(),
                )
            )
        } catch (e: ApiException) {
            // 失败提示用后端返回的中文原文，不要自己编。
            _identifyPhase.value = IdentifyPhase.Failed(e.message)
        } catch (e: Exception) {
            _identifyPhase.value = IdentifyPhase.Failed(e.message ?: "识别失败，请稍后重试")
        }
    }

    /** 重试：用**同一张照片**重传（网络抖一下不该让老人重拍）。 */
    fun retryIdentify() {
        val compressed = lastCompressed
        if (compressed == null) {
            _identifyPhase.value = IdentifyPhase.Failed("请重新拍照")
            return
        }
        viewModelScope.launch { requestIdentify(compressed) }
    }

    fun onIdentifyNameChange(value: String) {
        _identifyDraft.value = _identifyDraft.value.copy(name = value)
    }

    fun onIdentifyAppearanceChange(value: String) {
        _identifyDraft.value = _identifyDraft.value.copy(appearance = value)
    }

    fun onIdentifyCountChange(value: String) {
        _identifyDraft.value = _identifyDraft.value.copy(count = value.filter(Char::isDigit).take(3))
    }

    /**
     * 把识别结果（或用户改过的值）加进计划，关闭子流程。
     *
     * **照片是必填的**：没有参考照片就不让加——没图就无从核对。
     * 但**不要求「AI 识别成功」**：识别失败时用户手打药名照样能加。
     */
    fun confirmIdentify() {
        val draft = _identifyDraft.value
        val photoPath = draft.photoPath
        if (photoPath == null) {
            _formState.value = FormState.Invalid("请给每种药物拍一张照片")
            return
        }
        val name = draft.name.trim()
        if (name.isEmpty()) {
            _formState.value = FormState.Invalid("请填写药物名称")
            return
        }

        val targetIndex = _identifyTargetIndex.value
        val existing = targetIndex?.let { _medicines.value.getOrNull(it) }
        val form = MedicineForm(
            name = name,
            count = draft.count.toIntOrNull()?.takeIf { it > 0 }?.toString() ?: "1",
            // 备注是用户自己写的，识别子流程不碰它。
            note = existing?.note.orEmpty(),
            appearance = draft.appearance.trim(),
            photoPath = photoPath,
        )

        _medicines.value = if (targetIndex != null && targetIndex in _medicines.value.indices) {
            _medicines.value.toMutableList().also { it[targetIndex] = form }
        } else {
            _medicines.value + form
        }

        // 换了一张照片 → 旧的那张没用了，删掉。
        val original = originalPhotoPath()
        if (original != null && original != photoPath) {
            viewModelScope.launch { photoStore.delete(original) }
        }

        _identifySheetOpen.value = false
        _identifyPhase.value = IdentifyPhase.Idle
        _identifyTargetIndex.value = null
        lastCompressed = null
        _identifyDraft.value = IdentifyDraft()
    }

    /** 读参考照片的字节（界面画缩略图用）。读不到返回 null。 */
    suspend fun photoBytes(path: String): ByteArray? = photoStore.read(path)

    // ---------- 保存 ----------

    fun save() {
        if (_formState.value == FormState.Saving) return

        val title = _title.value.trim()
        if (title.isEmpty()) {
            _formState.value = FormState.Invalid("请填写计划名称")
            return
        }

        // 时间必须规范成 HH:mm：挑"下一顿"是按字符串比较的，"9:00" 会挑错。
        val normalizedTime = TimeFormat.normalize(_time.value)
        if (normalizedTime == null) {
            _formState.value = FormState.Invalid("服药时间格式不正确")
            return
        }

        val repeat = _repeat.value
        if (repeat.type == RepeatType.WEEKLY && repeat.daysOfWeek.isEmpty()) {
            _formState.value = FormState.Invalid("请选择每周的哪几天")
            return
        }
        if (repeat.type == RepeatType.INTERVAL && repeat.intervalDays !in 2..365) {
            _formState.value = FormState.Invalid("每隔几天请填 2 到 365")
            return
        }
        // 「每 N 天」的相位从开始日期算起：没有锚点，本地会退化成「每天」天天响，
        // 后端也会拒（`interval 必须给出 start_date 作为锚点`）。
        if (repeat.type == RepeatType.INTERVAL && repeat.startDate == null) {
            _formState.value = FormState.Invalid("每 N 天需要开始日期")
            return
        }
        // 结束早于开始的规则后端会拒（422）——本地却已经存下来了：
        // 既同步不上去，也排不出闹钟。
        if (repeat.startDate != null && repeat.endDate != null &&
            repeat.endDate < repeat.startDate
        ) {
            _formState.value = FormState.Invalid("结束日期不能早于开始日期")
            return
        }

        // **完全空**的行（没照片也没名字）→ 静默忽略（老人可能只是多点了几个空行）。
        val forms = _medicines.value.filter { it.name.isNotBlank() || it.photoPath != null }
        if (forms.isEmpty()) {
            _formState.value = FormState.Invalid("请至少填写一种药物")
            return
        }

        val medicines = mutableListOf<LocalMedicine>()
        for (form in forms) {
            val name = form.name.trim()
            if (name.isEmpty()) {
                // 有照片但没名字 → **不能静默丢掉**：用户拍了照、认了半天。
                _formState.value = FormState.Invalid("请填写药物名称")
                return
            }
            if (form.photoPath == null) {
                // 照片是核对的基准，没图就无从核对。
                _formState.value = FormState.Invalid("请给每种药物拍一张照片")
                return
            }
            medicines += LocalMedicine(
                name = name,
                count = form.count.toIntOrNull()?.takeIf { count -> count > 0 } ?: 1,
                note = form.note.trim(),
                appearance = form.appearance.trim().ifBlank { null },
                photoPath = form.photoPath,
            )
        }

        _formState.value = FormState.Saving
        viewModelScope.launch {
            try {
                val id = planLocalId
                if (id == null) {
                    repository.createPlan(title, normalizedTime, medicines, repeat.normalized())
                } else {
                    repository.updatePlan(id, title, normalizedTime, medicines, repeat.normalized())
                }
            } catch (e: Exception) {
                _formState.value = FormState.Failed(e.message ?: "保存失败，请稍后重试")
                return@launch
            }
            _formState.value = FormState.Saved(null)
        }
    }

    /** 播报完错误后复位。 */
    fun consumeError() {
        if (_formState.value is FormState.Invalid || _formState.value is FormState.Failed) {
            _formState.value = FormState.Editing
        }
    }

    /** 播报完"已保存"后复位：否则旋转屏幕会再 pop 一次。 */
    fun consumeSaved() {
        if (_formState.value is FormState.Saved) {
            _formState.value = FormState.Editing
        }
    }

    /** 正在编辑的那味药原来的照片（换照片时要删掉它）。 */
    private fun originalPhotoPath(): String? =
        _identifyTargetIndex.value?.let { _medicines.value.getOrNull(it)?.photoPath }

    companion object {
        const val DEFAULT_TIME = "08:00"
    }
}
