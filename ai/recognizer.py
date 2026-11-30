"""AI 能力的接口与工厂。

模块现在有**两个**能力：

- identify()：建计划时，拿一张照片识别药名与外观（只是替用户省打字）；
- judge()：核对时，把当前照片与各味药的参考照片一起给模型，
  由模型直接判定「是不是同一种药」。

切换规则（优先级固定）：
1. SMA_AI_MOCK 非空 -> MockRecognizer(mode)（测试专用）；
2. 否则地址/密钥/模型名三者齐全 -> VlmRecognizer(config)；
3. 否则 -> UnavailableRecognizer，路由回业务失败「AI 识别服务未配置」。

真实实现在配置不齐时必须直接抛 AiUnavailableError，**绝不能退化成 mock**。
"""


from typing import Optional, Sequence, Tuple

from ai.config import AiConfig, load_config
from ai.errors import AiUnavailableError
from ai.mock_recognizer import MockRecognizer
from ai.schemas import IdentifiedMedicine, PlanSnapshot, VerifyJudgement
from ai.vlm_recognizer import VlmRecognizer

try:  # pragma: no cover - 协议只在类型检查时起作用
    from typing import Protocol, runtime_checkable

    @runtime_checkable
    class AiService(Protocol):
        """AI 能力的统一接口。"""

        def identify(self, image_bytes: bytes) -> IdentifiedMedicine:
            """识别一张照片里的药物。"""
            ...

        def judge(
            self,
            image_bytes: bytes,
            references: Sequence[Tuple[int, bytes]],
            plan: PlanSnapshot,
        ) -> VerifyJudgement:
            """判定当前照片与各味药的参考照片是不是同一种药。

            references 里每一项是 (下标, 图片字节)，下标与 plan.medicines 对齐。
            """
            ...

except ImportError:  # pragma: no cover - Python 3.7 及更早没有 Protocol
    class AiService:  # type: ignore[no-redef]
        """AI 能力的统一接口（没有 typing.Protocol 时的退化版本）。"""

        def identify(self, image_bytes: bytes) -> IdentifiedMedicine:
            raise NotImplementedError

        def judge(self, image_bytes, references, plan) -> VerifyJudgement:
            raise NotImplementedError


class UnavailableRecognizer:
    """没有配置识别服务时的占位实现：调用即报错，不做任何猜测。"""

    def identify(self, image_bytes: bytes) -> IdentifiedMedicine:
        raise AiUnavailableError("AI 识别服务未配置")

    def judge(self, image_bytes, references, plan) -> VerifyJudgement:
        raise AiUnavailableError("AI 识别服务未配置")


def get_recognizer(config: Optional[AiConfig] = None) -> AiService:
    """按当前环境变量返回一个 AI 实现。

    每次请求都调用一次（不是模块级单例），测试才能在同一个进程里随时
    用 patch.dict(os.environ, ...) 在 mock 与未配置之间切换。
    """
    current = config if config is not None else load_config()
    if current.mock_mode:
        return MockRecognizer(current.mock_mode)
    if current.configured:
        # 唯一判据：地址、密钥、模型名三者齐全（见 AiConfig.configured）。
        return VlmRecognizer(current)
    return UnavailableRecognizer()
