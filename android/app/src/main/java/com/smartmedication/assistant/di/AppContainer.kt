package com.smartmedication.assistant.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.smartmedication.assistant.alarm.ReminderScheduler
import com.smartmedication.assistant.alarm.ReminderSync
import com.smartmedication.assistant.data.prefs.SettingsStore
import com.smartmedication.assistant.data.remote.ApiClient
import com.smartmedication.assistant.data.repo.PlanRepository
import com.smartmedication.assistant.data.repo.RecordRepository
import com.smartmedication.assistant.data.repo.RecordsRepository
import com.smartmedication.assistant.data.repo.TodayRepository
import com.smartmedication.assistant.ui.home.HomeViewModel
import com.smartmedication.assistant.ui.plans.PlanFormViewModel
import com.smartmedication.assistant.ui.plans.PlanListViewModel
import com.smartmedication.assistant.ui.records.RecordsViewModel
import com.smartmedication.assistant.ui.reminder.ReminderViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import okhttp3.OkHttpClient

/**
 * 手工依赖容器。
 *
 * 不用 Hilt：整个 App 的依赖注入点就三四个，手写更少构建期魔法，
 * 也更好懂——这个容器就是"谁依赖谁"的一张完整地图。
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    private val httpClient: OkHttpClient = ApiClient.defaultHttpClient()

    val apiClient: ApiClient = ApiClient(httpClient)

    val todayRepository: TodayRepository = TodayRepository(apiClient)

    val recordsRepository: RecordsRepository = RecordsRepository(apiClient)

    val planRepository: PlanRepository = PlanRepository(apiClient)

    val recordRepository: RecordRepository = RecordRepository(apiClient)

    /** 本地设置与闹钟所需的本地状态。 */
    val settingsStore: SettingsStore = SettingsStore(appContext)

    /** 闹钟调度器。 */
    val reminderScheduler: ReminderScheduler = ReminderScheduler(appContext, settingsStore)

    /**
     * 应用级提示条的消息通道。
     *
     * 提示条要挂在**最外层** Scaffold 上：页面一被 pop 掉，它自己身上的
     * SnackbarHost 也就跟着没了，"已服用"这句话老人根本看不到。
     *
     * 用 Channel 而不是 SharedFlow：SharedFlow 的缓冲区满了会**静默丢弃**新消息，
     * 而提示条恰恰不能丢。
     */
    private val messageChannel = Channel<String>(Channel.UNLIMITED)
    val messages: Flow<String> = messageChannel.receiveAsFlow()

    fun notify(message: String) {
        messageChannel.trySend(message)
    }

    /**
     * 从后端拉计划并重排闹钟。
     *
     * 计划变了就必须重排——否则"改了时间还按老时间响"、
     * "删了计划还在响"都是必然的。
     */
    suspend fun syncReminders() {
        ReminderSync.sync(appContext, apiClient, settingsStore)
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
            HomeViewModel(container.todayRepository)

        modelClass.isAssignableFrom(RecordsViewModel::class.java) ->
            RecordsViewModel(container.recordsRepository)

        modelClass.isAssignableFrom(PlanListViewModel::class.java) ->
            PlanListViewModel(container.planRepository, container::syncReminders)

        modelClass.isAssignableFrom(PlanFormViewModel::class.java) ->
            PlanFormViewModel(container.planRepository, container::syncReminders)

        modelClass.isAssignableFrom(ReminderViewModel::class.java) ->
            ReminderViewModel(
                container.planRepository,
                container.recordRepository,
                container.reminderScheduler,
                container.settingsStore,
            )

        else -> throw IllegalArgumentException("未知的 ViewModel：${modelClass.name}")
    } as T
}
