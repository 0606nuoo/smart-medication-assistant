package com.smartmedication.assistant.ui.plans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.repo.PlanRepository
import com.smartmedication.assistant.domain.TimeFormat
import com.smartmedication.assistant.domain.model.LocalMedicine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 表单里的一条药物。数量用字符串存：输入过程中允许空串，保存时才校验。 */
data class MedicineForm(
    val name: String = "",
    val count: String = "1",
    val note: String = "",
    /**
     * 外观描述（可选）：散装药片拍照读不出药名，只能靠这句人工标注对上。
     * 空串 = 没填。
     */
    val appearance: String = "",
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
 * 闹钟重排与同步由 `PlanRepository` 在写完之后触发。
 */
class PlanFormViewModel(
    private val repository: PlanRepository,
) : ViewModel() {

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _time = MutableStateFlow(DEFAULT_TIME)
    val time: StateFlow<String> = _time.asStateFlow()

    private val _medicines = MutableStateFlow(listOf(MedicineForm()))
    val medicines: StateFlow<List<MedicineForm>> = _medicines.asStateFlow()

    private val _formState = MutableStateFlow<FormState>(FormState.Editing)
    val formState: StateFlow<FormState> = _formState.asStateFlow()

    /** 编辑模式下的**本地**计划 id；null 表示新建。 */
    private var planLocalId: Long? = null

    /** 正在从本地库读计划详情。表单在它完成前不让编辑。 */
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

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
                _medicines.value = plan.medicines.map {
                    MedicineForm(
                        name = it.name,
                        count = it.count.toString(),
                        note = it.note ?: "",
                        appearance = it.appearance ?: "",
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

    fun onMedicineChange(index: Int, transform: (MedicineForm) -> MedicineForm) {
        _medicines.value = _medicines.value.mapIndexed { i, form ->
            if (i == index) transform(form) else form
        }
    }

    fun addMedicine() {
        _medicines.value = _medicines.value + MedicineForm()
    }

    fun removeMedicine(index: Int) {
        val current = _medicines.value
        if (current.size <= 1) return
        _medicines.value = current.filterIndexed { i, _ -> i != index }
    }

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

        val medicines = _medicines.value
            .filter { it.name.isNotBlank() }
            .map {
                LocalMedicine(
                    name = it.name.trim(),
                    count = it.count.toIntOrNull()?.takeIf { count -> count > 0 } ?: 1,
                    note = it.note.trim(),
                    // 留白就当没填：null 而不是空串，和远端"没填"的形态对齐。
                    appearance = it.appearance.trim().ifBlank { null },
                )
            }
        if (medicines.isEmpty()) {
            _formState.value = FormState.Invalid("请至少填写一种药物")
            return
        }

        _formState.value = FormState.Saving
        viewModelScope.launch {
            try {
                val id = planLocalId
                if (id == null) {
                    repository.createPlan(title, normalizedTime, medicines)
                } else {
                    repository.updatePlan(id, title, normalizedTime, medicines)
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

    companion object {
        const val DEFAULT_TIME = "08:00"
    }
}
