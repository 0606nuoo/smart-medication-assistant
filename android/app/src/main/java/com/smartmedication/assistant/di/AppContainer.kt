package com.smartmedication.assistant.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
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
import okhttp3.OkHttpClient
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 手工依赖容器。
 *
 * 不用 Hilt：整个 App 的依赖注入点就三四个，手写更少构建期魔法，
 * 也更好懂——这个容器就是"谁依赖谁"的一张完整地图。
 */
class AppContainer(context: Context) {

    private val httpClient: OkHttpClient = ApiClient.defaultHttpClient()

    val apiClient: ApiClient = ApiClient(httpClient)

    val todayRepository: TodayRepository = TodayRepository(apiClient)

    val recordsRepository: RecordsRepository = RecordsRepository(apiClient)

    val planRepository: PlanRepository = PlanRepository(apiClient)

    val recordRepository: RecordRepository = RecordRepository(apiClient)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /**
     * 应用级提示条的消息通道。
     *
     * 提示条要挂在**最外层** Scaffold 上：页面一被 pop 掉，它自己身上的
     * SnackbarHost 也就跟着没了，"已服用"这句话老人根本看不到。
     */
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun notify(message: String) {
        _messages.tryEmit(message)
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
            PlanListViewModel(container.planRepository)

        modelClass.isAssignableFrom(PlanFormViewModel::class.java) ->
            PlanFormViewModel(container.planRepository)

        modelClass.isAssignableFrom(ReminderViewModel::class.java) ->
            ReminderViewModel(container.planRepository, container.recordRepository)

        else -> throw IllegalArgumentException("未知的 ViewModel：${modelClass.name}")
    } as T
}
