package com.smartmedication.assistant.ui.reminder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartmedication.assistant.data.net.BackendConnectivity
import com.smartmedication.assistant.data.repo.DoseActions
import com.smartmedication.assistant.data.repo.PlanFormRepository
import com.smartmedication.assistant.domain.DoseStatus
import com.smartmedication.assistant.domain.TodayPlanner
import com.smartmedication.assistant.domain.model.LocalDoseRecord
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.ui.components.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * 服药提醒页的状态。
 *
 * 按钮动作的结果单独一条流，和"计划内容"分开：内容加载失败与"稍后提醒"保存失败
 * 是两回事，不能共用一个错误位。
 */
sealed interface ActionState {
    data object Idle : ActionState

    /**
     * 正在做一件**要等**的事。
     *
     * ⚠️ **带一句给老人看的说明**：判网（探后端）是阻塞的，最坏要等 1.5 秒。
     * 老人点了「已服用」之后如果界面毫无变化，会以为**没点着**——
     * 于是连点，或者干脆去找别的地方。
     *
     * 光一个转圈也不够：老人不知道是在「检查网络」还是在「记录服药」。
     *
     * @param message 说清**在做什么**，不是「请稍候」那种空话。
     */
    data class Working(val message: String) : ActionState

    /** 点「已服用」而且**有网** → 该进拍照核对页了。 */
    data object OpenVerify : ActionState

    data class Done(val message: String) : ActionState
    data class Failed(val message: String) : ActionState
}

/**
 * 服药提醒页的 ViewModel。
 *
 * 计划内容来自**本地库**（断网也能看）。
 *
 * **两个不变量**（改这块之前先读完，改回去就是在制造假终态）：
 *
 * 1. **失败态优先**。本地库读不出来时（读计划失败、读记录失败），
 *    界面必须停在「加载失败」，**直到用户点「重试」**。
 *    失败写在 [_localError] 里，**不写**在 [_plan] 里：
 *    写在 [_plan] 里的话，后来的 `load()` 会把它盖回内容态——
 *    而内容是拿（可能是空的）记录算出来的，于是又显示成「待完成」，
 *    那是**假终态**（老人会以为还没吃，可能因此再吃一次）。
 * 2. **重试要重新订阅记录流**。记录流失败之后那条 collect **已经结束了**，
 *    不会自己复活；不重新订阅，`_records` 就停在失败前的旧值（多半是空列表），
 *    状态算出来还是「待完成」——同样是假终态。
 *    所以 `retry()` 除了清错误，还得 bump 一下 [reload] 让它重新订阅。
 *
 * ⚠️ **「已服用」按有没有网分两条路**：
 * - **有网** → 进拍照核对页，核对通过才写记录（照片是防误服最可靠的一道闸）；
 * - **断网** → **直接确认**（记成「未核对」）并提示用户。
 *   断网不能把老人卡在「吃不了药」上——本地库是权威，
 *   记录先落本地，等有网了再同步上去。
 *
 * 这一页只负责**发起**；核对与写记录在核对页做（见
 * [com.smartmedication.assistant.ui.verify.VerifyImageViewModel]），
 * 断网那条路则由 [DoseActions] 直接写本地库。
 */
class ReminderViewModel(
    private val planRepository: PlanFormRepository,
    /** 写记录 + 撤通知 + 动闹钟：真实现要 Context，JVM 里换掉它。 */
    private val doseActions: DoseActions,
    /**
     * 能不能连上后端：决定「已服用」是进核对页还是直接确认。
     *
     * 判据只有「后端连不连得上」这一条——**不问系统有没有网络**：
     * 走 `adb reverse` 隧道时系统可能一个网络都没有，
     * 但后端照样连得上（同步正常、记录照常上传）。
     */
    private val backendConnectivity: BackendConnectivity,
    /** 稍后提醒的时长（分钟）——设置页可改。 */
    private val snoozeMinutesProvider: suspend () -> Int,
    /** 本地库里的服药记录：算这条计划今天的状态用。 */
    records: Flow<List<LocalDoseRecord>>,
) : ViewModel() {

    /** 当前提醒的**本地**计划 id。 */
    private var currentPlanLocalId: Long = 0L

    /** 当前计划，snooze 排闹钟时用来带药名。 */
    private var currentPlan: LocalPlan? = null

    /**
     * 计划内容（**不含错误**）。
     *
     * 错误不写在这里，见 [_localError]。
     */
    private val _plan = MutableStateFlow<UiState<LocalPlan>>(UiState.Loading)

    /**
     * 本地库读不出来时的错误文案；null = 没出错。
     *
     * **为什么要单开一个位**（不变量的由来）：失败态必须**优先于**后来读到的内容。
     * 记录流失败之后，计划的读往往还是成功的（或者晚到一步）——
     * 失败如果只是写进 `_plan`，那个后来的 `load()` 会把它盖回内容态，
     * 而状态是拿（可能是空的）记录算的 → 又变成「待完成」= 假终态。
     *
     * 所以失败单独记在这里：**只有用户点「重试」才清**。
     *
     * ⚠️ **带 retryable**：读盘失败可以重试（重试一次可能就好了），
     * 而「找不到这条服药计划」**重试多少次都没用**——
     * 界面若还给它一颗「重试」，老人点了毫无反应，
     * 以为 App 坏了（比没有那颗按钮更糟）。
     */
    private val _localError = MutableStateFlow<LocalError?>(null)

    /**
     * 一次失败：文案 + 「再试一次有没有可能成功」。
     *
     * 单独一个类型而不是两个流：文案与 retryable **必须一起出现**——
     * 分开记就会出现「文案说找不到，但 retryable 是 true」的错配。
     */
    private data class LocalError(val message: String, val retryable: Boolean)

    /**
     * 对外的计划状态：**本地库读不出来时，失败态优先**。
     *
     * [_plan] 里是什么内容不归它管——只要 [_localError] 有值，
     * 这一页就显示失败，不显示任何内容（更不显示「待完成」）。
     */
    val plan: StateFlow<UiState<LocalPlan>> =
        combine(_plan, _localError) { planState, error ->
            if (error != null) UiState.Error(error.message, error.retryable) else planState
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UiState.Loading,
        )

    private val _action = MutableStateFlow<ActionState>(ActionState.Idle)
    val action: StateFlow<ActionState> = _action.asStateFlow()

    /** 稍后提醒的分钟数（用户在设置里可改）。 */
    private val _snoozeMinutes = MutableStateFlow(DEFAULT_SNOOZE_MINUTES)
    val snoozeMinutes: StateFlow<Int> = _snoozeMinutes.asStateFlow()

    /** 当前计划（给状态计算用）。 */
    private val _current = MutableStateFlow<LocalPlan?>(null)

    /** 本地库里的记录。 */
    private val _records = MutableStateFlow<List<LocalDoseRecord>>(emptyList())

    /**
     * 这条计划今天的状态。
     *
     * 核对页完成后退回提醒页时，靠它显示「已完成」——
     * 不刷新的话还挂着「待完成」，那是在骗老人。
     */
    val status: StateFlow<DoseStatus> = combine(_current, _records) { plan, records ->
        if (plan == null) {
            DoseStatus.PENDING
        } else {
            // 传 `now`（而不是"今天的日期"）：漏服判定要的是**时刻**——
            // 过了计划时刻 + 宽限期还没确认，这一顿显示「待确认」。
            // 用户隔了两小时才点通知进来，就是要看到"还没确认"。
            TodayPlanner.statusOf(plan, records, LocalDateTime.now())
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DoseStatus.PENDING,
    )

    /**
     * 重新订阅记录流的触发器。
     *
     * 记录流失败之后那条 collect **已经结束了**，光重读计划救不回来——
     * `_records` 还停在失败前的旧值（多半是空列表），
     * 状态就会拿空记录算出「待完成」。所以 `retry()` 要 bump 它。
     */
    private val reload = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            _snoozeMinutes.value = snoozeMinutesProvider()
        }
        viewModelScope.launch {
            // **collectLatest 而不是 collect**：reload 一变就取消上一次订阅、
            // 重新订阅一次。用 collect 的话是顺序执行——上一次订阅还活着的时候
            // 根本轮不到新的（失败的订阅结束了才轮得到）。
            reload.collectLatest {
                try {
                    records.collect { _records.value = it }
                } catch (e: CancellationException) {
                    // 取消不是失败：reload 变了、或者 ViewModel 被清掉时走这里，
                    // 原样抛出去。
                    throw e
                } catch (e: Exception) {
                    // 本地库读盘失败（DataStore 抛 IOException）。
                    // 不能崩，也不能装作"没有记录"——那会让这一顿显示成"待完成"，
                    // 老人可能因此再吃一次药。失败态优先，一直挂到用户点「重试」。
                    _localError.value = LocalError("读取服药记录失败", retryable = true)
                }
            }
        }
    }

    fun load(planLocalId: Long) {
        currentPlanLocalId = planLocalId
        _plan.value = UiState.Loading
        viewModelScope.launch {
            val plan = try {
                planRepository.plan(planLocalId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 本地库读盘失败（DataStore 抛 IOException）。
                // 不能让它变成未捕获异常——崩了就没法重试了。
                // 失败写进 _localError（失败态优先），不写 _plan。
                _localError.value = LocalError("读取服药计划失败", retryable = true)
                return@launch
            }
            if (plan == null) {
                // ⚠️ **不可重试**：这条计划不在本地库里了（多半是被删了，
                // 而通知栏里那条通知还挂着）。
                // 再读一百次还是「找不到」——
                // 给一颗永远失败的重试按钮，老人点了会以为 App 坏了。
                _localError.value = LocalError("找不到这条服药计划", retryable = false)
                return@launch
            }
            currentPlan = plan
            _current.value = plan
            _plan.value = UiState.Ready(plan)
        }
    }

    /**
     * 重新读一次计划（**回到前台**时调）。
     *
     * 核对页完成后退回提醒页：这一顿已经「已完成」了，
     * 不刷新的话还挂着「待完成」——那是**假终态**。
     *
     * **不闪「加载中」**：内容还在，只是状态变了。
     */
    fun refresh() {
        viewModelScope.launch {
            val plan = try {
                planRepository.plan(currentPlanLocalId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 刷新失败不改界面：内容是之前真读出来的，还是对的；
                // 换成错误页反而把老人正在看的内容抢走。
                null
            }
            if (plan == null) return@launch
            currentPlan = plan
            _current.value = plan
            _plan.value = UiState.Ready(plan)
        }
    }

    /**
     * 重试：清失败态 + 重新订阅记录流 + 重读计划。
     *
     * 三件事一起做，缺一不可：
     * 1. **清掉失败态**——不清就永远停在错误页；
     * 2. **让记录流重新订阅**（bump [reload]）——失败后那条 collect 已经结束了，
     *    不重新订阅就还是拿旧记录算状态 → 「待完成」= 假终态；
     * 3. **重读计划**。
     */
    fun retry() {
        _localError.value = null
        reload.value = reload.value + 1
        load(currentPlanLocalId)
    }

    /**
     * 点「已服用」。
     *
     * **有网** → [ActionState.OpenVerify]：进拍照核对页，
     * 核对通过才写记录——照片是防误服最可靠的一道闸，有网就没理由跳过。
     *
     * **断网** → 直接确认（`verified = false`，如实记成「未核对」），
     * 并给一句提示。断网不能把老人卡在「吃不了药」上：
     * 本地库是权威，记录先落本地，有网了再同步上去。
     *
     * ⚠️ **判网是阻塞的**（系统没网时要探一次后端）→ 整段放进协程里，
     * 别卡住主线程：老人点一下按钮界面就冻住，等于告诉他「App 死了」。
     */
    fun takeDose() {
        if (_action.value is ActionState.Working) return
        val plan = currentPlan
        if (plan == null) {
            // 没加载到计划就不猜：宁可让用户点重试，也不能记到错的计划头上。
            _action.value = ActionState.Failed("还没加载好，请稍后再试")
            return
        }
        runActionState(workingMessage = "正在检查是否连得上服务器…") {
            if (backendConnectivity.canReach()) {
                ActionState.OpenVerify
            } else {
                // 临写之前**再读一次**计划：它可能刚被删掉了。
                // 给一条不存在的计划记「已服用」，那条记录会永远卡在「待同步」里
                // ——后端按 plan_id 认计划，会回「服药计划不存在」。
                val fresh = planRepository.plan(currentPlanLocalId)
                    ?: error("这条服药计划已经不在了")
                doseActions.confirmTaken(fresh, verified = false)
                // 这句会原样显示给老人：说清楚"记下了，但这次没有照片核对"。
                // ⚠️ **说的是「无法连接到服务器」**，不是「无网络」——
                // 后端不在与手机没网是两回事，别把后者说成前者。
                ActionState.Done("已记录；无法连接到服务器，未拍照核对")
            }
        }
    }

    /**
     * 稍后提醒。
     *
     * 状态保持"待完成"（"稍后提醒"不是"延迟完成"），
     * 闹钟按**本机时钟**排：`now + 延迟`。
     */
    fun snooze() = runAction(workingMessage = "正在安排稍后提醒…") {
        // 文案是**给老人看的**：这句会原样显示出来，
        // 别写"还没有加载到计划"那种给开发者看的话。
        val plan = currentPlan ?: error("还没加载好，请稍后再试")
        val minutes = _snoozeMinutes.value
        // 排闹钟用**本机时钟**：后端返回的 next_reminder_time 是服务端本地时间的
        // 裸字符串，按本机时区解释会差一个时区（后端 UTC + 手机 CST → 差 8 小时）。
        // 延迟是相对量，"本机 now + 延迟"最稳。
        //
        // ⚠️ **稍后提醒顶替这一顿的每日闹钟**（实现在 [DoseActions.snooze] 里）：
        // 排 snooze 时会撤掉每日闹钟，并把下一个服药日的闹钟排回来。
        // 否则 07:55 点「10 分钟后提醒」→ 08:00 每日闹钟响 → 08:05 snooze 又响 →
        // **同一顿药两次通知**，老人可能因此**吃两次药**。
        doseActions.snooze(
            plan = plan,
            delayMinutes = minutes,
            triggerAt = System.currentTimeMillis() + minutes * 60_000L,
        )
        "将在 $minutes 分钟后再次提醒"
    }

    private fun runAction(
        workingMessage: String = "正在处理…",
        block: suspend () -> String,
    ) {
        runActionState(workingMessage) { ActionState.Done(block()) }
    }

    /**
     * 跑一个动作：**Working → Done / Failed**。
     *
     * 「Working」那一位是必须的：判网（探后端）是阻塞的，
     * 老人点下去之后到出结果之间要有个「在忙」的姿态，
     * 不然按钮看着像没点着。
     *
     * @param workingMessage 在忙时给老人看的说明（说清**在做什么**）。
     */
    private fun runActionState(
        workingMessage: String = "正在处理…",
        block: suspend () -> ActionState,
    ) {
        if (_action.value is ActionState.Working) return
        _action.value = ActionState.Working(workingMessage)
        viewModelScope.launch {
            _action.value = try {
                block()
            } catch (e: Exception) {
                ActionState.Failed(e.message ?: "操作失败，请稍后重试")
            }
        }
    }

    /** 动作结果播报完毕后复位，避免旋转屏幕后重复弹 SnackBar。 */
    fun consumeAction() {
        _action.value = ActionState.Idle
    }

    companion object {
        const val DEFAULT_SNOOZE_MINUTES = 10
    }
}
