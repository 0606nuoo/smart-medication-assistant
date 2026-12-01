package com.smartmedication.assistant.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.smartmedication.assistant.alarm.ReminderScheduler
import com.smartmedication.assistant.alarm.ReminderSync
import com.smartmedication.assistant.alarm.NotificationHelper
import com.smartmedication.assistant.data.local.LocalStore
import com.smartmedication.assistant.data.media.MedicinePhotoStore
import com.smartmedication.assistant.data.media.ContentResolverPhotoBytesReader
import com.smartmedication.assistant.data.media.PhotoBytesReader
import com.smartmedication.assistant.config.ApiConfig
import com.smartmedication.assistant.data.net.BackendConnectivity
import com.smartmedication.assistant.data.net.BackendReachability
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.data.repo.DoseActions
import com.smartmedication.assistant.data.repo.PlanRepository
import com.smartmedication.assistant.data.repo.ApiIdentifyRepository
import com.smartmedication.assistant.data.repo.IdentifyRepository
import com.smartmedication.assistant.data.repo.RecordRepository
import com.smartmedication.assistant.data.repo.RecordsRepository
import com.smartmedication.assistant.data.repo.VerifyRepository
import com.smartmedication.assistant.data.repo.confirmDose
import com.smartmedication.assistant.data.repo.toAlarmSnapshot
import com.smartmedication.assistant.data.sync.SyncEngine
import com.smartmedication.assistant.ui.home.HomeViewModel
import com.smartmedication.assistant.ui.plans.PlanFormViewModel
import com.smartmedication.assistant.ui.plans.PlanListViewModel
import com.smartmedication.assistant.ui.records.RecordsViewModel
import com.smartmedication.assistant.ui.reminder.ReminderViewModel
import com.smartmedication.assistant.ui.settings.SettingsViewModel
import com.smartmedication.assistant.ui.verify.VerifyImageViewModel
import com.smartmedication.assistant.ui.verify.MedicationCompleter
import com.smartmedication.assistant.domain.model.LocalPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import okhttp3.OkHttpClient

/**
 * 手工依赖容器。
 *
 * 不用 Hilt：整个 App 的依赖注入点就三四个，手写更少构建期魔法，
 * 也更好懂——这个容器就是"谁依赖谁"的一张完整地图。
 *
 * **一个存储一个主人**：`LocalStore` 与 `SettingsStore` 只在这里创建。
 * DataStore 的单写者保证是按文件的（多建对象不会写坏文件），
 * 但"两处各自维护状态"是真的 bug，所以别那么写。
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    /** 应用级作用域：后台同步、闹钟重排都用它。 */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient: OkHttpClient = ApiClient.defaultHttpClient()

    val apiClient: ApiClient = ApiClient(httpClient)

    /**
     * **本地库**：计划与记录的事实来源。
     *
     * ⚠️ **scope 传的是 `appScope`（IO 调度器）**：整库 JSON 解码是重活，
     * 在主线程做会掉帧——老人点一次「已服用」，界面就卡一下。
     */
    val localStore: LocalStore = LocalStore(appContext, appScope)

    /** 本地设置与闹钟状态。 */
    val settingsStore: SettingsStore = SettingsStore(appContext)

    /** 闹钟调度器。 */
    val reminderScheduler: ReminderScheduler = ReminderScheduler(appContext, settingsStore)

    /** 同步引擎：本地 ↔ 远端镜像。导入的计划也要重排闹钟，否则不会响。 */
    val syncEngine: SyncEngine = SyncEngine(apiClient, localStore, appScope) {
        rescheduleAlarms()
    }

    val planRepository: PlanRepository = PlanRepository(localStore) { onLocalPlansChanged() }

    val recordsRepository: RecordsRepository = RecordsRepository(localStore)

    val recordRepository: RecordRepository =
        RecordRepository(localStore) { syncEngine.requestSync() }

    /**
     * 参考照片的文件仓库。
     *
     * **一个存储一个主人**：只在容器里创建，界面不要自己 new。
     * 存 `filesDir/medicine_photos/`（不是 cacheDir——系统会清 cacheDir，
     * 参考图丢了就再也核不了）。
     */
    val medicinePhotoStore: MedicinePhotoStore = MedicinePhotoStore(appContext)

    /**
     * 拍照核对。
     *
     * 复用**同一个** [apiClient]：另建一个就是两套连接池，
     * 上传超时与关闭也得分两处管。
     *
     * ⚠️ 必须声明在 [medicinePhotoStore] **之后**——Kotlin 的属性按声明顺序初始化，
     * 写在前面会注入到还没初始化的对象（null）。
     */
    val verifyRepository: VerifyRepository =
        VerifyRepository(planRepository, apiClient, medicinePhotoStore)

    /**
     * 读照片字节。
     *
     * **由容器创建**：ContentResolver 要 Context，
     * 界面层不许自己 new 一个（那就把"谁持有 Context"搞乱了）。
     */
    val photoBytesReader: PhotoBytesReader =
        ContentResolverPhotoBytesReader(appContext.contentResolver)

    /**
     * AI 识别药物（**建计划时**用）。
     *
     * 与拍照核对是**两件事、两个端点**——别把两者混成一个。
     */
    val identifyRepository: IdentifyRepository = ApiIdentifyRepository(apiClient)

    /**
     * 能不能连上后端。
     *
     * 提醒页的「已服用」靠它决定：进拍照核对页，还是连不上只能直接确认。
     * **只在容器里创建**——界面不许自己 new 一个。
     *
     * ⚠️ **判据只有这一条**：能不能连上**后端**。
     * 不问「系统有没有网络」——走 `adb reverse` 隧道时系统可以一个网络都没有，
     * 而后端照样连得上（那时判成「无网络」就会跳过拍照核对，
     * 防误服那道闸白没了）。
     */
    val backendConnectivity: BackendConnectivity =
        BackendReachability(ApiConfig.BASE_URL)

    /**
     * 服药动作（确认服用 / 稍后提醒）。
     *
     * 写记录、撤通知、撤稍后提醒、标记今天已处理——四件事必须**一起**做才对，
     * 顺序由 [confirmDose] 定死，所以收在一个实现里，界面只管调 [DoseActions]。
     *
     * 提醒页的 [DoseActions] 与拍照核对页的 [MedicationCompleter]
     * 用的是**同一个实例**——两个接口的 `confirmTaken` 签名一样，
     * 两条路径的收尾也就必然是同一套，不会各排各的顺序。
     */
    private val appDoseActions = AppDoseActions(
        records = recordRepository,
        scheduler = reminderScheduler,
        dismissReminder = { planLocalId -> dismissReminder(planLocalId) },
    )

    /** 提醒页的服药动作。 */
    val doseActions: DoseActions = appDoseActions

    /** 拍照核对页的服药动作（与提醒页共用同一个实例）。 */
    val medicationCompleter: MedicationCompleter = appDoseActions

    /** 撤掉通知栏里那条服药提醒（这一顿已经处理完了）。 */
    fun dismissReminder(planLocalId: Long) {
        NotificationHelper.cancelReminder(appContext, planLocalId)
    }

    /**
     * 应用级提示条的消息通道。
     *
     * 提示条要挂在**最外层** Scaffold 上：页面一被 pop 掉，它自己身上的
     * SnackbarHost 也就跟着没了，"已服用"这句话老人根本看不到。
     *
     * 用 Channel 而不是 SharedFlow：SharedFlow 的缓冲区满了会**静默丢弃**新消息，
     * 而提示条恰恰不能丢。
     *
     * ⚠️ **容量有限，不是 UNLIMITED**：
     * 老人连点三行（时间窗外），三条提示会排着队一条条弹 ——
     * 后两条弹出来时，第一条早过了，堆在一屏上更看不清。
     * 容量小 = **只留最新那条**：正在弹的那条播完，换成最新的那条。
     */
    private val messageChannel = Channel<String>(capacity = Channel.BUFFERED)
    val messages: Flow<String> = messageChannel.receiveAsFlow()

    fun notify(message: String) {
        // 满了就把最旧的那条挤掉，保证**最新**的那条一定送到。
        // ⚠️ 不能直接 trySend 就完事：满了它会**丢消息**
        // （那正是这里不用 SharedFlow 的原因——提示条恰恰不能丢）。
        while (!messageChannel.trySend(message).isSuccess) {
            messageChannel.tryReceive()
        }
    }

    /**
     * 按**本地库**重排闹钟。
     *
     * 计划变了就必须重排——否则"改了时间还按老时间响"、
     * "删了计划还在响"都是必然的。闹钟链路里没有网络。
     */
    suspend fun rescheduleAlarms() {
        ReminderSync.rescheduleFromLocal(reminderScheduler, localStore)
    }

    /**
     * 本地计划变了：**先重排闹钟，再请求同步**。
     *
     * 顺序有讲究：闹钟是"到点必响"的承诺，网络同步可以晚一点。
     */
    suspend fun onLocalPlansChanged() {
        rescheduleAlarms()
        syncEngine.requestSync()
    }

    /** 请求一次同步（去抖）。 */
    fun requestSync() {
        syncEngine.requestSync()
    }
}

/**
 * ViewModel 工厂。Compose 里用 `viewModel(factory = ...)` 取实例，
 * 每个导航目的地各有一份自己的 ViewModel（切 tab 不会丢状态）。
 */
class SmaViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(HomeViewModel::class.java) ->
            HomeViewModel(
                plans = container.localStore.plans,
                records = container.localStore.records,
                syncStatus = container.syncEngine.status,
                // 闹钟状态：首页用它算「今天已经响过提醒」的那些计划，
                // 好让那一行无视时钟一律进得去。
                alarmState = container.settingsStore.alarmStateFlow(),
            )

        modelClass.isAssignableFrom(RecordsViewModel::class.java) ->
            RecordsViewModel(container.recordsRepository)

        modelClass.isAssignableFrom(PlanListViewModel::class.java) ->
            PlanListViewModel(container.planRepository)

        modelClass.isAssignableFrom(PlanFormViewModel::class.java) ->
            PlanFormViewModel(
                repository = container.planRepository,
                identifyRepository = container.identifyRepository,
                photoReader = container.photoBytesReader,
                photoStore = container.medicinePhotoStore,
            )

        modelClass.isAssignableFrom(ReminderViewModel::class.java) ->
            ReminderViewModel(
                planRepository = container.planRepository,
                doseActions = container.doseActions,
                backendConnectivity = container.backendConnectivity,
                // 设置里的「稍后提醒时长」：用窄接口问，界面不直接碰 SettingsStore。
                snoozeMinutesProvider = { container.settingsStore.snoozeMinutes() },
                records = container.localStore.records,
            )

        modelClass.isAssignableFrom(SettingsViewModel::class.java) ->
            SettingsViewModel(
                settingsStore = container.settingsStore,
                reminderScheduler = container.reminderScheduler,
                syncStatus = container.syncEngine.status,
                syncNow = { container.syncEngine.syncOnce() },
            )

        modelClass.isAssignableFrom(VerifyImageViewModel::class.java) ->
            VerifyImageViewModel(
                planProvider = container.planRepository::plan,
                verifyRepository = container.verifyRepository,
                photoReader = container.photoBytesReader,
                completer = container.medicationCompleter,
                photoStore = container.medicinePhotoStore,
            )

        else -> throw IllegalArgumentException("未知的 ViewModel：${modelClass.name}")
    } as T
}

/**
 * 真的记录仓库与闹钟调度器 → 界面要的那两个窄接口。
 *
 * **一个存储一个主人**：这些对象都只在 [AppContainer] 里创建。
 *
 * 四步的顺序由 [confirmDose] 定死；提醒页（[DoseActions]）与
 * 拍照核对页（[MedicationCompleter]）共用这一个实例，两条路径同一套收尾。
 */
private class AppDoseActions(
    private val records: RecordRepository,
    private val scheduler: ReminderScheduler,
    private val dismissReminder: (Long) -> Unit,
) : DoseActions, MedicationCompleter {

    override suspend fun confirmTaken(plan: LocalPlan, verified: Boolean) {
        confirmDose(
            writeRecord = { records.confirm(plan, verified = verified) },
            dismissNotification = { dismissReminder(plan.localId) },
            cancelSnoozeAlarm = { scheduler.cancelSnooze(plan.localId) },
            markHandledToday = { scheduler.markHandledToday(plan.toAlarmSnapshot()) },
        )
    }

    override suspend fun snooze(plan: LocalPlan, delayMinutes: Int, triggerAt: Long) {
        // ⚠️ **推延时刻要落盘**（`snoozeUntil = triggerAt`）：
        // 首页靠它显示「下一次服药 08:10」，重启后也靠它重建那次稍后提醒。
        records.snooze(plan, delayMinutes, snoozeUntil = triggerAt)
        // ⚠️ **顶替，不是追加**：scheduleSnooze 内部会撤掉这一顿的每日闹钟，
        // 再把下一个服药日的闹钟排回来——否则同一顿药会响两次。
        scheduler.scheduleSnooze(plan.toAlarmSnapshot(), triggerAt)
    }
}
