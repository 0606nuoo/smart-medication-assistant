"""测试专用的假实现。

完全确定性：同样的输入永远得到同样的输出，不读图片内容。
两个能力都要有，测试要能靠它覆盖各种分支。
"""


from typing import Sequence, Tuple

from ai.errors import AiRequestError
from ai.schemas import (
    IdentifiedMedicine,
    MedicineVerdict,
    PlanSnapshot,
    VerifyJudgement,
)


class MockRecognizer:
    """按模式返回固定结果。

    mode 取值：
    * echo（默认）：识别给出一味像样的药；判定全部是同一种药且数量照计划；
    * different：判定全部**不是**同一种药（→ differences 里的 missing）；
    * mismatch：判定是同一种药但片数比计划多一片（→ differences 里的 count_mismatch）；
    * extra：判定全部是同一种药，但**明确说**照片里有计划外的药
      （→ differences 里的 extra）；
    * short：判定少给最后一项（那味药缺判定 → 人工确认）；
    * unknown：识别给不出药名；判定全部「说不准」且置信度低；
    * wrongname：图对图判定认为同一种药，但读到的药名与计划不一致。

    ⚠️ unknown 模式的 is_same_drug 必须**真的**是 None（三态里的「说不准」）。
    写成 False 就把「没把握」误报成「确定不是同一种药」——那是事实错误，
    老人会以为药不对，而其实只是 AI 没把握。

    ⚠️ has_extra_medicine 同样是**三态**：
    * echo/different/mismatch/short：**明确**没有计划外的药（False）；
    * unknown：**说不准**（None）——模型没说，就不能说没有；
    * extra：**明确有**（True）。
    """

    def __init__(self, mode: str = "echo"):
        self.mode = (mode or "echo").strip().lower() or "echo"

    # ---------- 识别 ----------

    def identify(self, image_bytes: bytes) -> IdentifiedMedicine:
        if not image_bytes:
            raise AiRequestError("图片为空")

        if self.mode == "unknown":
            return IdentifiedMedicine(
                name="",
                appearance="",
                description="",
                count=1,
                confidence=0.3,
            )

        count = 0 if self.mode == "short" else 1
        return IdentifiedMedicine(
            name="阿司匹林肠溶片",
            appearance="白色圆形片，一面刻有字母",
            description="铝塑板包装，白色圆形片",
            count=count,
            confidence=0.95,
        )

    # ---------- 判定 ----------

    def judge(
        self,
        image_bytes: bytes,
        references: Sequence[Tuple[int, bytes]],
        plan: PlanSnapshot,
    ) -> VerifyJudgement:
        if not image_bytes:
            raise AiRequestError("图片为空")

        indices = tuple(index for index, _ in references)

        if self.mode == "unknown":
            # 说不准：is_same_drug 是 None（第三态），不是 False。
            return VerifyJudgement(
                verdicts=tuple(
                    MedicineVerdict(
                        index=index,
                        is_same_drug=None,
                        count=0,
                        confidence=0.4,
                        note="说不准",
                        read_name=None,
                    )
                    for index in indices
                ),
                reference_indices=indices,
                # 模型**没说**有没有计划外的药 → 说不准（None），不是「没有」。
                has_extra_medicine=None,
            )

        if self.mode == "different":
            # 确定不是同一种药：本次照片里根本没找到这味药。
            return VerifyJudgement(
                verdicts=tuple(
                    MedicineVerdict(
                        index=index,
                        is_same_drug=False,
                        count=0,
                        confidence=0.9,
                        note="照片里没有这种药",
                        read_name=self._expected_name(plan, index),
                    )
                    for index in indices
                ),
                reference_indices=indices,
                has_extra_medicine=False,
            )

        if self.mode == "mismatch":
            # 是同一种药，但片数比计划多一片。
            return VerifyJudgement(
                verdicts=tuple(
                    MedicineVerdict(
                        index=index,
                        is_same_drug=True,
                        count=self._expected_count(plan, index) + 1,
                        confidence=0.9,
                        note="多了一片",
                        read_name=self._expected_name(plan, index),
                    )
                    for index in indices
                ),
                reference_indices=indices,
                has_extra_medicine=False,
            )

        if self.mode == "extra":
            # 明确说照片里有计划外的药（→ differences 里的 extra）。
            return VerifyJudgement(
                verdicts=tuple(
                    MedicineVerdict(
                        index=index,
                        is_same_drug=True,
                        count=self._expected_count(plan, index),
                        confidence=0.95,
                        note="包装一致",
                        read_name=self._expected_name(plan, index),
                    )
                    for index in indices
                ),
                reference_indices=indices,
                has_extra_medicine=True,
                extra_name="维生素C片",
            )

        if self.mode == "short":
            # 少给最后一项判定 → 那味药「缺少判定结果」→ 人工确认。
            trimmed = indices[:-1]
            return VerifyJudgement(
                verdicts=tuple(
                    MedicineVerdict(
                        index=index,
                        is_same_drug=True,
                        count=self._expected_count(plan, index),
                        confidence=0.95,
                        note="包装一致",
                        read_name=self._expected_name(plan, index),
                    )
                    for index in trimmed
                ),
                reference_indices=indices,
                has_extra_medicine=False,
            )

        if self.mode == "wrongname":
            # 图对图认为同一种药，但照片上读到的药名与计划不一致。
            # 这条模式专门覆盖「药名不符 → 整次核对直接失败」。
            return VerifyJudgement(
                verdicts=tuple(
                    MedicineVerdict(
                        index=index,
                        is_same_drug=True,
                        count=self._expected_count(plan, index),
                        confidence=0.95,
                        note="包装一致",
                        read_name=self._wrong_name(plan, index),
                    )
                    for index in indices
                ),
                reference_indices=indices,
                has_extra_medicine=False,
            )

        return VerifyJudgement(
            verdicts=tuple(
                MedicineVerdict(
                    index=index,
                    is_same_drug=True,
                    count=self._expected_count(plan, index),
                    confidence=0.95,
                    note="包装一致",
                    read_name=self._expected_name(plan, index),
                )
                for index in indices
            ),
            reference_indices=indices,
            # **明确**没有计划外的药。
            has_extra_medicine=False,
        )

    @staticmethod
    def _expected_name(plan: PlanSnapshot, index: int) -> str:
        if 0 <= index < len(plan.medicines):
            return plan.medicines[index].name
        return ""

    @staticmethod
    def _wrong_name(plan: PlanSnapshot, index: int) -> str:
        expected = MockRecognizer._expected_name(plan, index)
        wrong = "完全不同的药名"
        return wrong if wrong != expected else "另一种药片"

    @staticmethod
    def _expected_count(plan: PlanSnapshot, index: int) -> int:
        if 0 <= index < len(plan.medicines):
            return plan.medicines[index].count
        return 0
