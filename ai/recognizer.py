"""识别器的接口与工厂。

切换规则（优先级固定）：
1. SMA_AI_MOCK 非空 -> MockRecognizer(mode)（测试专用）；
2. 否则 SMA_AI_API_KEY 非空 -> VlmRecognizer(config)；
3. 否则 -> UnavailableRecognizer，路由回业务失败「AI 识别服务未配置」。

真实实现在 key 缺失时必须直接抛 AiUnavailableError，**绝不能退化成 mock**。
"""

from typing import Optional

from ai.config import AiConfig, load_config
from ai.errors import AiUnavailableError
from ai.mock_recognizer import MockRecognizer
from ai.schemas import PlanSnapshot, RecognitionResult
from ai.vlm_recognizer import VlmRecognizer

try:  # pragma: no cover - 协议只在类型检查时起作用
    from typing import Protocol, runtime_checkable

    @runtime_checkable
    class PillRecognizer(Protocol):
        """识别器的统一接口。"""

        def recognize(self, image_bytes: bytes, plan: PlanSnapshot) -> RecognitionResult:
            """识别图片里的药片。"""
            ...

except ImportError:  # pragma: no cover - Python 3.7 及更早没有 Protocol
    class PillRecognizer:  # type: ignore[no-redef]
        """识别器的统一接口（没有 typing.Protocol 时的退化版本）。"""

        def recognize(self, image_bytes: bytes, plan: PlanSnapshot) -> RecognitionResult:
            raise NotImplementedError


class UnavailableRecognizer:
    """没有配置识别服务时的占位实现：调用即报错，不做任何猜测。"""

    def recognize(self, image_bytes: bytes, plan: PlanSnapshot) -> RecognitionResult:
        raise AiUnavailableError("AI 识别服务未配置")


def get_recognizer(config: Optional[AiConfig] = None) -> PillRecognizer:
    """按当前环境变量返回一个识别器。

    每次请求都调用一次（不是模块级单例），测试才能在同一个进程里随时
    用 patch.dict(os.environ, ...) 在 mock 与未配置之间切换。
    """
    current = config if config is not None else load_config()
    if current.mock_mode:
        return MockRecognizer(current.mock_mode)
    if current.api_key:
        return VlmRecognizer(current)
    return UnavailableRecognizer()
