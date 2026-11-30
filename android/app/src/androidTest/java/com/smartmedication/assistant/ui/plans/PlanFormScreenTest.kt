package com.smartmedication.assistant.ui.plans

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.smartmedication.assistant.data.media.CompressedImage
import com.smartmedication.assistant.data.media.MedicinePhotoStore
import com.smartmedication.assistant.data.media.PhotoBytesReader
import com.smartmedication.assistant.data.repo.IdentifyRepository
import com.smartmedication.assistant.data.repo.PlanFormRepository
import com.smartmedication.assistant.domain.model.IdentifyResult
import com.smartmedication.assistant.domain.model.LocalMedicine
import com.smartmedication.assistant.domain.model.LocalPlan
import com.smartmedication.assistant.domain.model.RepeatRule
import com.smartmedication.assistant.ui.theme.SmaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 计划表单的界面测试。
 *
 * 钉住最要紧的一条：**有药名但没照片时不能保存**——
 * 照片是核对的基准，没图就无从核对，界面必须说清楚而不是悄悄放过。
 */
@RunWith(AndroidJUnit4::class)
class PlanFormScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun viewModel(): PlanFormViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photoDir = File(context.cacheDir, "plan-form-test-photos")
        return PlanFormViewModel(
            repository = FakePlanFormRepository(),
            identifyRepository = FakeIdentifyRepository(),
            photoReader = FakePhotoBytesReader(),
            photoStore = MedicinePhotoStore(photoDir),
        )
    }

    @Test
    fun 计划表单里有药名但没照片时保存报错() {
        val viewModel = viewModel()
        viewModel.onTitleChange("早间服药")
        viewModel.onMedicineChange(0) { it.copy(name = "阿司匹林") }
        var notified: String? = null

        composeRule.setContent {
            SmaTheme {
                PlanFormScreen(
                    viewModel = viewModel,
                    onBack = {},
                    planLocalId = null,
                    onSaved = {},
                    onNotify = { notified = it },
                )
            }
        }

        // 表单是竖向滚动的，「保存计划」在屏外：
        // 不先滚过去就点，点击落在视口外，按钮根本没被按到。
        composeRule.onNodeWithText("保存计划").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("请给每种药物拍一张照片", notified)
    }

    @Test
    fun 识别药物子流程打开后能看到拍照与相册按钮() {
        val viewModel = viewModel()
        viewModel.openIdentify(null)

        composeRule.setContent {
            SmaTheme {
                PlanFormScreen(
                    viewModel = viewModel,
                    onBack = {},
                    planLocalId = null,
                    onSaved = {},
                    onNotify = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText("拍照").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("从相册选择").onFirst().assertIsDisplayed()
        // 隐私透明告知。
        composeRule.onAllNodesWithText("照片会发送到服务器识别").onFirst().assertIsDisplayed()
    }

    @Test
    fun 识别药物子流程里的拍照与相册按钮都不小于64dp() {
        val viewModel = viewModel()
        viewModel.openIdentify(null)

        composeRule.setContent {
            SmaTheme {
                PlanFormScreen(
                    viewModel = viewModel,
                    onBack = {},
                    planLocalId = null,
                    onSaved = {},
                    onNotify = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNode(hasText("拍照") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
        composeRule.onNode(hasText("从相册选择") and hasClickAction())
            .assertHeightIsAtLeast(64.dp)
    }

    // ---------- 假实现 ----------

    private class FakePlanFormRepository : PlanFormRepository {
        override suspend fun plan(localId: Long): LocalPlan? = null

        override suspend fun createPlan(
            title: String,
            time: String,
            medicines: List<LocalMedicine>,
            repeat: RepeatRule,
        ): Long = 1L

        override suspend fun updatePlan(
            localId: Long,
            title: String,
            time: String,
            medicines: List<LocalMedicine>,
            repeat: RepeatRule,
        ) = Unit
    }

    private class FakeIdentifyRepository : IdentifyRepository {
        override suspend fun identify(image: CompressedImage): IdentifyResult = IdentifyResult(
            name = "阿司匹林肠溶片",
            appearance = "白色圆形片",
            count = 1,
            confidence = 0.96,
        )
    }

    private class FakePhotoBytesReader : PhotoBytesReader {
        override suspend fun read(uri: Uri): ByteArray = byteArrayOf(1, 2, 3)
    }
}
