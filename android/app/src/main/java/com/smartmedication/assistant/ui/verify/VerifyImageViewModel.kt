package com.smartmedication.assistant.ui.verify

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.media.ImageCompressor
import com.smartmedication.assistant.data.media.PhotoBytesReader
import com.smartmedication.assistant.data.remote.ApiException
import com.smartmedication.assistant.data.repo.PlanRepository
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

    /** 失败：网络、没配 AI、图片太大、识别失败……用后端给的原文。 */
    data class Failed(val message: String) : VerifyPhase
}

/**
 * 拍照核对页的 ViewModel。
 *
 * **这一页不写数据**：核对结果不回写服药计划，也不写服药记录。
 * 它只是"看一眼对不对"。
 *
 * 依赖全部从外面注入：ViewModel 里不碰 Context、不碰 LocalStore。
 */
class VerifyImageViewModel(
    private val plans: PlanRepository,
    private val verifyRepository: VerifyRepository,
    private val photoReader: PhotoBytesReader,
) : ViewModel() {

    private val _phase = MutableStateFlow<VerifyPhase>(VerifyPhase.Idle)
    val phase: StateFlow<VerifyPhase> = _phase.asStateFlow()

    /** 本次要比对的计划：从**本地库**读，断网也能看。 */
    private val _plan = MutableStateFlow<LocalPlan?>(null)
    val plan: StateFlow<LocalPlan?> = _plan.asStateFlow()

    /** 已拍的照片字节。失败时留着——不该为了网络抖一下就重拍。 */
    private val _preview = MutableStateFlow<ByteArray?>(null)
    val preview: StateFlow<ByteArray?> = _preview.asStateFlow()

    /** 正在识别。 */
    val busy: StateFlow<Boolean> = _phase
        .map { it is VerifyPhase.Working }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** 当前计划 id（重试时要用）。 */
    private var currentPlanLocalId: Long = 0L

    /** 读本地计划。找不到就是找不到，不编一个出来。 */
    fun load(planLocalId: Long) {
        currentPlanLocalId = planLocalId
        viewModelScope.launch {
            val plan = plans.plan(planLocalId)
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
            // 照片先留着：后面失败时还能重传，不用重拍。
            _preview.value = bytes
            verify(bytes)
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
        _phase.value = VerifyPhase.Idle
    }

    /**
     * 压缩 + 上传 + 识别。
     *
     * 压缩在 [ImageCompressor] 内部已经切到 IO 线程了，这里不重复切。
     */
    private suspend fun verify(bytes: ByteArray) {
        val plan = _plan.value
        if (plan == null) {
            _phase.value = VerifyPhase.Failed("找不到这条服药计划")
            return
        }
        _phase.value = try {
            val compressed = ImageCompressor.compress(bytes)
            VerifyPhase.Done(verifyRepository.verify(plan, compressed))
        } catch (e: ApiException) {
            // 失败提示用后端返回的中文原文，不要自己编。
            VerifyPhase.Failed(e.message)
        } catch (e: Exception) {
            VerifyPhase.Failed(e.message ?: "识别失败，请稍后重试")
        }
    }
}
