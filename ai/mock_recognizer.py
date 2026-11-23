"""测试专用的假识别器。

完全确定性：同样的输入永远得到同样的输出，不读图片内容。
"""

from ai.errors import AiRequestError
from ai.schemas import DetectedItem, PlanSnapshot, RecognitionResult


class MockRecognizer:
    """按模式返回固定结果。

    mode 取值：
    * echo（默认）：按计划原样返回，每项 confidence=0.95、source="package"；
    * short：少返回最后一项，制造数量不一致 / 没拍到；
    * unknown：返回一项名字是 unknown 的低置信度结果。
    """

    def __init__(self, mode: str = "echo"):
        self.mode = (mode or "echo").strip().lower() or "echo"

    def recognize(self, image_bytes: bytes, plan: PlanSnapshot) -> RecognitionResult:
        if not image_bytes:
            raise AiRequestError("图片为空")

        if self.mode == "unknown":
            return RecognitionResult(items=(
                DetectedItem(name="unknown", count=1, confidence=0.4),
            ))

        medicines = list(plan.medicines)
        if self.mode == "short" and len(medicines) > 1:
            # 少返回最后一项，用来制造数量不一致。
            medicines = medicines[:-1]

        return RecognitionResult(items=tuple(
            DetectedItem(name=medicine.name, count=medicine.count, confidence=0.95,
                         source="package")
            for medicine in medicines
        ))
