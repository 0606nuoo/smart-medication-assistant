package com.smartmedication.assistant

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlinx.coroutines.flow.MutableStateFlow
import com.smartmedication.assistant.alarm.AlarmContracts
import com.smartmedication.assistant.ui.navigation.SmaApp
import com.smartmedication.assistant.ui.theme.SmaTheme

class MainActivity : ComponentActivity() {

    /**
     * 要打开的计划的**本地 id**。
     *
     * 点通知进来时，系统通知里带着 localId；Activity 已经是前台时走 `onNewIntent`。
     * 用一个 StateFlow 传给 Compose，界面才知道该跳到哪个提醒页。
     */
    private val openPlanLocalId = MutableStateFlow(NO_PLAN)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        openPlanLocalId.value =
            intent?.getLongExtra(AlarmContracts.EXTRA_OPEN_PLAN_LOCAL_ID, NO_PLAN) ?: NO_PLAN
        val container = (application as SmaApplication).container
        setContent {
            SmaTheme {
                SmaApp(
                    container = container,
                    openPlanLocalId = openPlanLocalId,
                    onPlanOpened = { openPlanLocalId.value = NO_PLAN },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openPlanLocalId.value =
            intent.getLongExtra(AlarmContracts.EXTRA_OPEN_PLAN_LOCAL_ID, NO_PLAN)
    }

    companion object {
        const val NO_PLAN = -1L
    }
}
