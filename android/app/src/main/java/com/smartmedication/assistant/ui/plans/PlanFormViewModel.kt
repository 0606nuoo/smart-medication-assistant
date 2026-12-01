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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 表单里的一条药物。数量用字符串存：输入过程中允许空串，保存时才校验。 */
data class MedicineForm(
    val name: String = "",
    val count: String = "1",
    val note: String = "",
    /**
     * 外观描述（可选）：由 AI 识别回填并保留在数据中；界面不显示。
     *
     * 它**不参与身份认定**——身份靠图对图。
     *
     * ⚠️ **保留它的理由是同步，不是给人看**：后端 `medicines.appearance`
     * 是真实列，客户端对账 `sameContent` 要比它。删了这个字段，
     * 本地与远端镜像会漂移 → `PENDING_UPDATE` → 每 60 秒推一次 PUT，
     * 永远推不完。
     */
    val appearance: String = "",
    /** 参考照片：设备本地的相对路径。null = 这味药还没拍照。 */
    val photoPath: String? = null,
    /**
     * AI 从**参考照片**上读到的药名（用于跟用户手输的 [name] 比对）。
     *
     * ⚠️ **只在表单内存里**，不进 `LocalMedicine`、不进后端：
     * 它是「这次拍照读到了什么」的中间产物，核对时用的是计划里的药名。
     *
     * 三态不能塌成两态：
     * - `null` → **没跑过识别**（这一味药是手打的，或只改了数量）→ **不比对**
     * - `""` → 跑了识别，但**照片上没药名** → 未识别 → 不予通过
     * - `"阿司匹林肠溶片"` → 读到了 → 与手输值比
     */
    val readName: String? = null,
)

/**
 * 药名与「照片上读到的药名」对不对得上。
 *
 * **返回 null = 通过**（或者压根没比对）；返回字符串 = 不通过，给老人的话。
 *
 * ⚠️ **三态不能塌成两态**：
 * - `read == null` → **没跑过识别** → 不比对
 *   （这一味药是手打的，或用户只是回来改数量的）
 * - `read == ""` → 跑了识别但**照片上没药名** → 未识别 → 不通过
 * - `read == "X"` → 读到了 → 跟手输值逐字比
 *
 * 逐字比是**故意严格**的：药名是这条计划里最要紧的一句话，
 * 「阿司匹林肠溶片」与「阿司匹林」不是同一个东西 ——
 * 差一点就可能吃错药。
 */
internal fun drugNameMismatch(typed: String, read: String?): String? {
    // 没跑识别 → 没得比，放行。
    if (read == null) return null

    val typedName = typed.trim()
    // 跑了识别，但照片上没有药名（AI 读不出来）。
    if (read.isBlank()) {
        return "没认出药名，请拍一张能看清药名的照片"
    }
    if (typedName != read.trim()) {
        return "照片上的药名是「$read」，与您填的「$typedName」不一致，请重新拍照或修改药名"
    }
    return null
}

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
 * 「识别药物」子流程里**正在编辑**的内容（AI 回填，药名可改）。
 *
 * 与 [IdentifyPhase.Done] 里的 [IdentifyResult] 分开：
 * 那个是**这次识别的原始结果**，这个是**用户正在改的内容**。
 */
data class IdentifyDraft(
    val name: String = "",
    val appearance: String = "",
    /** 数量用字符串存：输入过程中允许空串，提交时才校验。 */
    val count: String = "1",
    /** 识别置信度 0~1；保留供数据层使用，界面不显示。 */
    val confidence: Double = 0.0,
    /** 已经存好的参考照片相对路径。null = 还没拍照。 */
    val photoPath: String? = null,
    /**
     * AI 从**照片上读到的药名**（三态，语义见 [MedicineForm.readName]）。
     *
     * ⚠️ **药名不再由 AI 回填** —— 药名是**用户手输**的，
     * AI 读到的这个名字只用来**跟手输值比对**。
     * 老人看到「照片上的药名是 X」，可以照着填；填错了当场就被拦住。
     */
    val readName: String? = null,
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
 * 表单某一刻的样子：用来判断「有没有未保存的改动」。
 *
 * ⚠️ 是**整个表单**的快照，不是单个字段——
 * 少一个字段就少比一项，少比一项就可能把「改过」判成「没改过」。
 */
private data class FormSnapshot(
    val title: String,
    val time: String,
    val repeat: RepeatRule,
    val medicines: List<MedicineForm>,
)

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

    /**
     * 待删的旧照片：**整条计划保存成功后**才真删。
     *
     * 为什么不能「确认换药时就删」：那一刻计划还没落库。
     * 后面若重复规则校验失败、保存异常、或老人直接退出，
     * 已落库的旧计划仍指着那张被删掉的旧图 —— 照片没了，核对就废了。
     */
    private val _pendingPhotoDeletions = MutableStateFlow<List<String>>(emptyList())

    /** 只加载一次：旋转屏幕时 LaunchedEffect 会重跑，重跑就会把用户填的冲掉。 */
    private var started = false

    /**
     * 表单此刻的样子（标题 + 时间 + 重复规则 + 药物清单）。
     */
    private fun currentSnapshot(): FormSnapshot = FormSnapshot(
        title = _title.value,
        time = _time.value,
        repeat = _repeat.value,
        medicines = _medicines.value,
    )

    /**
     * 表单**打开时**的样子（新建 = 空白，编辑 = 加载出来的那条）。
     *
     * 「有没有未保存的改动」= 现在的样子与它**不一样**。
     *
     * ⚠️ **不用「改过就算脏」**：老人把标题改回原样、或者打开编辑页什么都没动，
     * 就不该被拦住问"要不要放弃"——那会平白吓他一跳。
     */
    private val _baseline = MutableStateFlow<FormSnapshot?>(currentSnapshot())

    /**
     * 有没有**未保存的改动**。
     *
     * 返回键/返回箭头要用它决定要不要先问一句：
     * 老人填了一半被系统返回手势弄没了，他会以为 App 坏了。
     */
    val hasUnsavedChanges: StateFlow<Boolean> = combine(
        _title, _time, _repeat, _medicines, _baseline,
    ) { title, time, repeat, medicines, baseline ->
        baseline != null && FormSnapshot(title, time, repeat, medicines) != baseline
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = false,
    )

    fun start(existingPlanLocalId: Long?) {
        if (started) return
        started = true
        planLocalId = existingPlanLocalId
        if (existingPlanLocalId == null) {
            // 新建：基线就是刚打开时的空白表单。
            _baseline.value = FormSnapshot(
                title = _title.value,
                time = _time.value,
                repeat = _repeat.value,
                medicines = _medicines.value,
            )
            return
        }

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
                // 基线 = 刚加载出来的样子（**在**改字段之前取）。
                _baseline.value = FormSnapshot(
                    title = _title.value,
                    time = _time.value,
                    repeat = _repeat.value,
                    medicines = _medicines.value,
                )
            } finally {
                _loading.value = false
            }
        }
    }

    fun onTitleChange(value: String) {
        clearErrorOnEdit()
        _title.value = value
    }

    fun onTimeChange(value: String) {
        clearErrorOnEdit()
        _time.value = value
    }

    fun onRepeatChange(value: RepeatRule) {
        clearErrorOnEdit()
        _repeat.value = value
    }

    fun onMedicineChange(index: Int, transform: (MedicineForm) -> MedicineForm) {
        clearErrorOnEdit()
        _medicines.value = _medicines.value.mapIndexed { i, form ->
            if (i == index) transform(form) else form
        }
    }

    /**
     * 用户已经在改了 → 让**常驻**的错误提示退场。
     *
     * ⚠️ 错误提示现在**不会自己消失**（原来只有一条 4 秒的提示条）：
     * 老人点完「保存计划」，提示一闪就没了，他还没看清说的是什么，
     * 只剩下一个"没反应"的表单。改成常驻之后，就得有个明确的退场时机——
     * 用户一动手改，它就该让位。
     */
    private fun clearErrorOnEdit() {
        val current = _formState.value
        if (current is FormState.Invalid || current is FormState.Failed) {
            _formState.value = FormState.Editing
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
        clearErrorOnEdit()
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
            // ⚠️ **带着上次读到的药名**：用户重新打开这一味药、但没重拍照片，
            // 那照片还是原来那张 —— 药名仍然要与它读出的名字对得上。
            // 重新拍了照片的话，requestIdentify 会把它覆盖掉。
            readName = existing?.readName,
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
        if (saved == null) {
            // ⚠️ **存不下就别往下走**。
            // 存失败时草稿里还指着**旧照片**（编辑已有药物时），
            // 要是接着识别，新照片读出的药名会写进这个旧照片的草稿里 ——
            // 最后存成「旧照片 + 新照片读出的名字」，药名与照片对不上。
            // 这里直接失败，让老人重拍。
            _identifyPhase.value = IdentifyPhase.Failed("照片保存失败，请重新拍照")
            return
        }
        val previous = _identifyDraft.value.photoPath
        // ⚠️ **新照片一存，旧照片的读数就作废了**：
        // `readName`（照片上读到的药名）与 `appearance`（外观描述）
        // 都是**上一张照片**的读数。换了一张照片还留着它们，
        // 就会拿旧照片的药名去跟新照片比 —— 比的都不是同一张图。
        //
        // 识别成功的话 `requestIdentify` 会把新的填回来；
        // 识别失败的话就是「不知道新照片上是什么」——
        // `readName = null` 表示**没读成**，不比对（见 drugNameMismatch）。
        _identifyDraft.value = _identifyDraft.value.copy(
            photoPath = saved,
            readName = null,
            appearance = "",
        )
        // ⚠️ **这里不删上一张**。
        //
        // 删它的时机是**整条计划保存成功之后**（见 save()），
        // 不是「刚拍完」，也不是「确认换药时」。因为那时整条计划还没落库：
        // 后面若校验失败、保存异常、或老人直接退出，
        // 已落库的旧计划仍指着那张被删掉的旧图 —— 照片没了，核对就废了。
        if (previous != null && previous != saved) {
            // 上一张是「这次识别过程中拍的中间照片」才删；
            // 「这一味药原来那张」留到保存成功后再删。
            if (previous != originalPhotoPath()) {
                photoStore.delete(previous)
            }
        }

        requestIdentify(compressed)
    }

    /**
     * 调识别接口，把结果回填成草稿。
     *
     * ⚠️ **药名不再由 AI 回填** —— 药名是**用户手输**的。
     * AI 读到的药名存进 [IdentifyDraft.readName]，只用来**跟手输值比对**。
     * 老人看到「照片上的药名是 X」可以照着填；填错了当场被拦住。
     */
    internal suspend fun requestIdentify(compressed: CompressedImage) {
        _identifyPhase.value = IdentifyPhase.Working
        try {
            val result = identifyRepository.identify(compressed)
            _identifyDraft.value = _identifyDraft.value.copy(
                // ⚠️ **name 不动** —— 那是用户手输的，不能被 AI 覆盖。
                readName = result.name,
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

    fun onIdentifyCountChange(value: String) {
        _identifyDraft.value = _identifyDraft.value.copy(count = value.filter(Char::isDigit).take(3))
    }

    /**
     * 把识别结果（或用户改过的值）加进计划，关闭子流程。
     *
     * **照片是必填的**：没有参考照片就不让加——没图就无从核对。
     * 但**不要求「AI 识别成功」**：识别失败时用户手打药名照样能加。
     *
     * ⚠️ **但「药名对不上」是不许通过的**：
     * 照片上读到的药名必须与用户手输的一致 —— 不一致就是
     * 「这张照片不是这味药」，放进计划里等于给后面埋一颗错药的雷。
     * 这里不通过，弹层**不关**，老人能当场改名字或重拍。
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
        // 药名与照片上读到的不一致 → 不予通过（readName == null 表示没跑识别，不查）。
        val mismatch = drugNameMismatch(name, draft.readName)
        if (mismatch != null) {
            _formState.value = FormState.Invalid(mismatch)
            return
        }

        val targetIndex = _identifyTargetIndex.value
        val existing = targetIndex?.let { _medicines.value.getOrNull(it) }
        // ⚠️ **旧照片路径要在改 _medicines 之前取**：
        // originalPhotoPath() 读的是 _medicines 里的值，
        // 先改了列表再问「原来那张是哪个」，问到的已经是新照片了。
        val originalPhoto = originalPhotoPath()
        val form = MedicineForm(
            name = name,
            count = draft.count.toIntOrNull()?.takeIf { it > 0 }?.toString() ?: "1",
            // 备注是用户自己写的，识别子流程不碰它。
            note = existing?.note.orEmpty(),
            appearance = draft.appearance.trim(),
            photoPath = photoPath,
            // 带着「照片上读到的药名」进主表单：老人在主表单里改了药名，
            // 保存时还要再比一次（见 save()）。
            readName = draft.readName,
        )

        _medicines.value = if (targetIndex != null && targetIndex in _medicines.value.indices) {
            _medicines.value.toMutableList().also { it[targetIndex] = form }
        } else {
            _medicines.value + form
        }

        // 换了一张照片 → 旧的那张没用了。
        // ⚠️ **但现在不能删** —— 整条计划还没保存。
        // 删早了会有两个后果：
        // 1. 后面重复规则校验失败 / 保存异常 / 用户直接退出 →
        //    已落库的旧计划仍然指着那张**已被删掉**的旧图（成了一条指向空文件的计划）；
        // 2. 药名对不上时提交被拒 → 那一味药还指着原来那张，删了就断。
        // 所以只**记下来**，等整条计划保存成功后再删（见 save()）。
        if (originalPhoto != null && originalPhoto != photoPath) {
            _pendingPhotoDeletions.value = _pendingPhotoDeletions.value + originalPhoto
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
            // ⚠️ **药名与照片上读到的不一致 → 不让保存**。
            // 主表单里的药名框是能改的，老人可能改了名字却没回去重拍照片 ——
            // 那就成了一条「照片是A、药名是B」的计划，比对时必然出错。
            // ⚠️ 只在 readName != null 时查：编辑**已有**计划时，
            // 本地库里没有 readName（它只在表单内存里），不能因此拦住老人。
            val mismatch = drugNameMismatch(name, form.readName)
            if (mismatch != null) {
                _formState.value = FormState.Invalid(mismatch)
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
                // ⚠️ **固定的中文文案**：异常原文可能是本地库 JSON 的一角
                // （那是**健康数据**：吃的是什么药）。写日志也一样不行——
                // 排查用得上的是**异常类型**，不是消息本身。
                //
                // `android.util.Log` 在 JVM 单测里会抛"未 mock"，
                // 所以包一层——日志失败不该把保存失败也带崩。
                runCatching {
                    android.util.Log.w(
                        "PlanFormViewModel",
                        "保存服药计划失败：${e::class.java.simpleName}",
                    )
                }
                _formState.value = FormState.Failed("保存失败，请稍后重试")
                return@launch
            }
            // ⚠️ **保存成功了才删旧照片**。
            // 存失败的话旧照片还在（已落库的旧计划还指着它，照片没丢）。
            val pending = _pendingPhotoDeletions.value
            _pendingPhotoDeletions.value = emptyList()
            pending.forEach { path -> photoStore.delete(path) }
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
