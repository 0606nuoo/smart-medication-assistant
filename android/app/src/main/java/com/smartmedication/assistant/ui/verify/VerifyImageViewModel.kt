package com.smartmedication.assistant.ui.verify

import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.media.CompressedImage
import com.smartmedication.assistant.data.media.ImageCompressor
import com.smartmedication.assistant.data.media.MedicinePhotoStore
import com.smartmedication.assistant.data.media.PhotoBytesReader
import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.data.remote.ERROR_CODE_NAME_MISMATCH
import com.smartmedication.assistant.data.repo.VerifyRepository
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.VerifyResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 拍照核对页的状态。
 *
 * **不复用 UiState**：这一页的四件事必须分得开——
 * 「还没拍照」「正在识别」「有结果了」「失败了」。
 * 用加载中/失败那套通用状态，会在"还没识别完"的时候显示成"没有结果"，
 * 那是替老人断言"你没吃药"——假终态比慢一拍严重得多。
 */
sealed interface VerifyPhase {
    /** 还没拍照（或者拍完了还没开始识别）。 */
    data object Idle : VerifyPhase

    /** 正在压缩 + 上传 + 识别。 */
    data object Working : VerifyPhase

    /** 有结果了。 */
    data class Done(val result: VerifyResult) : VerifyPhase

    /**
     * 失败：网络、没配 AI、图片太大、识别失败……用后端给的原文。
     *
     * [retryable] = **拿同一张照片重传有没有可能成功**。
     * 网络抖一下、图片太大 → 有（照片还在，重传就行）；
     * **药名对不上 → 没有**（同一张照片重传一万次也过不了，
     * 那时该给的是「重新拍照」）。
     */
    data class Failed(val message: String, val retryable: Boolean = true) : VerifyPhase
}

/**
 * 「完成服用」要做的事——**一个**方法，顺序在里面定死。
 *
 * 抽成接口是为了能在 JVM 单测里换掉——真的那个（记录仓库、闹钟调度器、通知）
 * 底下都要 Android Context，单测里起不来。
 *
 * ⚠️ **顺序不能乱**：写记录 → 撤通知 → 撤稍后提醒 → 标记今天已处理。
 * 顺序由 [com.smartmedication.assistant.data.repo.confirmDose] 统一执行，
 * 提醒页的「已服用」与核对页的「完成服用」走的是同一套——
 * 漏了标记已处理 → 今天的这一顿没被标记处理 → **闹钟明天再响**，
 * 已经吃过的药还会再提醒一遍。
 */
interface MedicationCompleter {
    /**
     * 写服药记录 + 收尾。
     *
     * [verified] **如实记**：核对过就是 true，走了例外入口就是 false。
     */
    suspend fun confirmTaken(plan: LocalPlan, verified: Boolean)
}

/**
 * 拍照核对页的 ViewModel。
 *
 * 这一页**会写数据**：核对通过才能完成服用（写服药记录）。
 * 但它**只写服药记录**，**绝不改服药计划**——核对结果不回写计划，
 * 更不自动决定该吃什么药。
 */
class VerifyImageViewModel(
    /**
     * 按本地 id 找计划。
     *
     * 用函数注入而不是直接持有 [com.smartmedication.assistant.data.repo.PlanRepository]：
     * 真仓库底下是 LocalStore，要一个真的 Android Context 才起不来，
     * JVM 单测里就没法构造这个 ViewModel。
     */
    private val planProvider: suspend (Long) -> LocalPlan?,
    private val verifyRepository: VerifyRepository,
    private val photoReader: PhotoBytesReader,
    /** 写记录 + 收尾（撤通知、撤稍后提醒、标记今天已处理）。 */
    private val completer: MedicationCompleter,
    /** 参考照片的文件仓库（只在本机）。 */
    private val photoStore: MedicinePhotoStore,
    /**
     * 压缩照片。默认就是 [ImageCompressor]——**生产行为一个字节都不变**。
     *
     * ⚠️ **这是测试缝**：JVM 单测里 `android.graphics` 是桩，
     * 压图会抛 "not mocked"——断网链路根本走不到「上传」那一步，
     * 测的就不是断网而是桩了。测试注入一个「原样透传」的压缩器，
     * 链路其余部分（上传、失败收敛、例外入口、收尾四步）**全都是真的**。
     */
    private val photoCompressor: suspend (ByteArray) -> CompressedImage =
        { bytes -> ImageCompressor.compress(bytes) },
) : ViewModel() {

    private val _phase = MutableStateFlow<VerifyPhase>(VerifyPhase.Idle)
    val phase: StateFlow<VerifyPhase> = _phase.asStateFlow()

    /**
     * 只给 JVM 单测用：把阶段直接摆到位。
     *
     * 走真实的「拍照 → 压缩 → 上传」在 JVM 里跑不了（`android.graphics` 不可用），
     * 所以那几条用例直接把阶段摆好——验的是**判定**（「核对没通过就不许写记录」），
     * 不是网络。
     */
    @VisibleForTesting
    internal fun setPhaseForTest(phase: VerifyPhase) {
        _phase.value = phase
    }

    /** 本次要比对的计划：从**本地库**读，断网也能看。 */
    private val _plan = MutableStateFlow<LocalPlan?>(null)
    val plan: StateFlow<LocalPlan?> = _plan.asStateFlow()

    /** 已拍的照片字节。失败时留着——不该为了网络抖一下就重拍。 */
    private val _preview = MutableStateFlow<ByteArray?>(null)
    val preview: StateFlow<ByteArray?> = _preview.asStateFlow()

    /**
     * 上一张照片的**压缩结果**。
     *
     * ⚠️ **重试时直接复用**：压一张 12MP 照片要 0.3–1 秒 CPU + 约 17MB 内存峰值。
     * 网络抖一下老人点「重试」，照片**根本没变**——重新压一遍压出来的字节
     * 必然一模一样，纯属白等。
     *
     * 建计划那条链路早就这么做了（`PlanFormViewModel` 的 `lastCompressed`），
     * 核对这条链路漏了。补上。
     *
     * 换照片时（[reset]）要清掉——不然会拿上一张的压缩结果去核对新照片。
     */
    private var lastCompressed: CompressedImage? = null

    /** 正在识别。 */
    val busy: StateFlow<Boolean> = _phase
        .map { it is VerifyPhase.Working }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * 「这一顿已经记上了」的信号。
     *
     * 界面收到它就退回提醒页（提醒页会重新读本地库，显示「已完成」）。
     */
    private val _completed = MutableStateFlow(false)
    val completed: StateFlow<Boolean> = _completed.asStateFlow()

    /** 当前计划 id（重试时要用）。 */
    private var currentPlanLocalId: Long = 0L

    /** 读本地计划。找不到就是找不到，不编一个出来。 */
    fun load(planLocalId: Long) {
        currentPlanLocalId = planLocalId
        viewModelScope.launch {
            val plan = planProvider(planLocalId)
            if (plan == null) {
                _phase.value = VerifyPhase.Failed("找不到这条服药计划")
                return@launch
            }
            _plan.value = plan
            if (_phase.value is VerifyPhase.Failed) {
                // 刚才是"找不到计划"才失败的，现在找到了，回到"还没拍照"。
                _phase.value = VerifyPhase.Idle
            }
        }
    }

    /** 拍完立即开始识别——不用老人再点一次确认。 */
    fun onPhotoTaken(uri: Uri) = processPhoto(uri)

    /** 从相册选图也一样：立即开始识别。 */
    fun onPhotoPicked(uri: Uri) = processPhoto(uri)

    private fun processPhoto(uri: Uri) {
        if (_phase.value is VerifyPhase.Working) return
        viewModelScope.launch {
            _phase.value = VerifyPhase.Working
            val bytes = runCatching { photoReader.read(uri) }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                _phase.value = VerifyPhase.Failed("照片读取失败，请重新拍照")
                return@launch
            }
            processPhotoBytes(bytes)
        }
    }

    /** 已有字节 → 记下照片（失败时留着，能重传）→ 上传核对。 */
    private suspend fun processPhotoBytes(bytes: ByteArray) {
        // 照片先留着：后面失败时还能重传，不用重拍。
        _preview.value = bytes
        // 换了一张照片 → 上一张的压缩结果作废。
        lastCompressed = null
        verify(bytes)
    }

    /**
     * 测试用：绕开 [Uri]（JVM 单测里 android.jar 的 Uri 是桩，构造不出来）。
     * 与 [setPhaseForTest] 同一个性质——**只给测试用**。
     */
    @VisibleForTesting
    internal fun onPhotoBytesForTest(bytes: ByteArray) {
        if (_phase.value is VerifyPhase.Working) return
        viewModelScope.launch {
            _phase.value = VerifyPhase.Working
            processPhotoBytes(bytes)
        }
    }

    /**
     * 重试：**用同一张照片**重传。
     *
     * 网络抖一下不该让老人重新摆药、重新拍一遍。
     */
    fun retry() {
        if (_phase.value is VerifyPhase.Working) return
        val bytes = _preview.value
        if (bytes == null) {
            // 压根没拍到照片（或者照片读不出来）：重读计划，回到"还没拍照"。
            load(currentPlanLocalId)
            return
        }
        viewModelScope.launch {
            _phase.value = VerifyPhase.Working
            verify(bytes)
        }
    }

    /** 重新拍照：清掉照片回到"还没拍照"。 */
    fun reset() {
        _preview.value = null
        // 换照片了 → 上一张的压缩结果作废。
        lastCompressed = null
        _phase.value = VerifyPhase.Idle
    }

    /**
     * 压缩 + 上传 + 识别。
     *
     * 压缩在 [ImageCompressor] 内部已经切到 IO 线程了，这里不重复切。
     *
     * ⚠️ **压缩结果会被缓存**（[lastCompressed]）：重试时照片没变，
     * 重新压一遍压出来的字节必然一模一样——白等 0.3–1 秒 CPU 与 17MB 内存峰值。
     */
    private suspend fun verify(bytes: ByteArray) {
        val plan = _plan.value
        if (plan == null) {
            _phase.value = VerifyPhase.Failed("找不到这条服药计划")
            return
        }
        _phase.value = try {
            // ⚠️ **缓存命中就别再压**：照片没变，压出来必然一样。
            val compressed = lastCompressed ?: photoCompressor(bytes).also {
                lastCompressed = it
            }
            VerifyPhase.Done(verifyRepository.verify(plan, compressed, loadReferences(plan)))
        } catch (e: ApiException) {
            // 失败提示用后端返回的中文原文，不要自己编。
            // ⚠️ **药名对不上时不可重试**：同一张照片重传永远过不了，
            // 那时该给「重新拍照」。后端用 error_code 告诉我们是哪一种。
            VerifyPhase.Failed(
                message = e.message,
                retryable = e.errorCode != ERROR_CODE_NAME_MISMATCH,
            )
        } catch (e: Exception) {
            // ⚠️ **固定的中文文案**：异常原文可能是本地库 JSON 的一角
            // （那是**健康数据**：吃的是什么药）。写日志也一样不行——
            // 排查用得上的是**异常类型**，不是消息本身。
            //
            // ⚠️ 上面的 `ApiException` 分支**保留后端原文**：那是后端给老人的
            // 中文业务失败（「药名对不上」之类），不是异常原文。
            //
            // `android.util.Log` 在 JVM 单测里会抛"未 mock"，
            // 所以包一层——日志失败不该把核对失败也带崩。
            runCatching {
                android.util.Log.w(
                    "VerifyImageViewModel",
                    "拍照核对失败：${e::class.java.simpleName}",
                )
            }
            VerifyPhase.Failed("识别失败，请稍后重试")
        }
    }

    /**
     * 各味药的**参考照片**，下标与 `plan.medicines` 一一对应；
     * 没有参考照片（或文件已经不在）就是 **null**。
     *
     * ⚠️ **绝不能压缩掉空缺**：计划里第 0 味药没照片、第 1 味药有照片时，
     * 压成 `[bytes_of_medicine1]` 再发成 `reference_0`，后端就会拿**第 1 味药的
     * 参考图**去跟**第 0 味药**比——**比对错药**，而且是静默的，看不出来。
     *
     * 读不到文件（照片被清了）**不抛异常**：那味药当没有参考照片，
     * 后端会判「无法核对，请人工确认」，不该打断整次核对。
     */
    private suspend fun loadReferences(plan: LocalPlan): List<ByteArray?> =
        plan.medicines.map { medicine ->
            val path = medicine.photoPath ?: return@map null
            photoStore.read(path)
        }

    /**
     * 核对通过 → 完成服用。
     *
     * ⚠️ **核对没通过就不许写记录**：否则就是给后端记下一个「核对过」的假账。
     * 判断依据：结果存在、判定一致、且不需要人工确认。
     */
    suspend fun confirmTaken() {
        val plan = _plan.value
        if (plan == null) {
            // ⚠️ **不能静默**：静默的话老人点了那颗按钮，界面毫无反应，
            // 他不知道刚才那一下到底算不算（这比明确失败难懂得多）。
            _phase.value = VerifyPhase.Failed("还没加载好，请稍后再试")
            return
        }
        val current = _phase.value
        if (current !is VerifyPhase.Done) return
        if (!current.result.matched || current.result.needsManualConfirmation) return
        finish(plan, verified = true)
    }

    /**
     * 例外入口 → 完成服用，但**记成未核对**。
     *
     * 摄像头坏了、AI 没配、照片拍糊了……这些时候也得能吃药。
     * 但记录里要留痕：这一顿**没有照片佐证**。
     */
    suspend fun confirmWithoutVerify() {
        val plan = _plan.value
        if (plan == null) {
            // ⚠️ **不能静默**（同上）：给一句明确的话，
            // 而不是让老人对着一个毫无反应的界面发呆。
            _phase.value = VerifyPhase.Failed("还没加载好，请稍后再试")
            return
        }
        finish(plan, verified = false)
    }

    /**
     * 写记录 + 收尾。
     *
     * 四步的顺序在 [com.smartmedication.assistant.data.repo.confirmDose] 里定死，
     * 这里**只管调**——别在这儿自己拼顺序（提醒页的「已服用」也走那一个函数）。
     */
    private suspend fun finish(plan: LocalPlan, verified: Boolean) {
        completer.confirmTaken(plan, verified)
        _completed.value = true
    }
}
