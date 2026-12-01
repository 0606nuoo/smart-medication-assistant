"""AI 服务的配置读取。

配置只从环境变量读，仓库里没有任何 .env 约定，也绝不保存 API key。

地址、密钥、模型名**三者全部必填**：仓库里不留任何默认地址或默认模型名。
缺任何一项都算「未配置」——不配就不该有请求打出去，哪怕那个地址看起来
很无害（不配地址却配了密钥，旧版本会静默打到厂商的默认地址）。
"""

import math
import os
from dataclasses import dataclass
from typing import Mapping, Optional


DEFAULT_TIMEOUT_SECONDS = 45.0


@dataclass(frozen=True)
class AiConfig:
    """一次识别请求用到的全部配置。"""

    base_url: str = ""
    api_key: str = ""
    model: str = ""
    timeout_seconds: float = DEFAULT_TIMEOUT_SECONDS
    # 非空时强制走假实现，仅供测试使用；
    # 取值 echo / different / mismatch / extra / short / unknown / wrongname
    # （见 ai/mock_recognizer.py）。
    mock_mode: str = ""

    @property
    def configured(self) -> bool:
        """地址、密钥、模型名三者齐全才算可用。

        这是「什么算未配置」的**唯一判据**——识别器工厂与真实实现的护栏
        都只看它，免得两处说法走样。
        """
        return bool(self.base_url and self.api_key and self.model)


def load_config(env: Optional[Mapping[str, str]] = None) -> AiConfig:
    """从环境变量读取配置。env 为空时读 os.environ，便于测试注入。"""
    source: Mapping[str, str] = os.environ if env is None else env

    timeout_seconds = DEFAULT_TIMEOUT_SECONDS
    raw_timeout = (source.get("SMA_AI_TIMEOUT_SECONDS") or "").strip()
    if raw_timeout:
        try:
            parsed = float(raw_timeout)
        except ValueError:
            # 配了非法超时值就退回默认值，不要让整个服务起不来。
            parsed = None
        # ⚠️ **不只要能解析，还要是正数且有限**：
        # - 负数/0：不是「超时短一点」，是配错了，urlopen 会立刻失败或直接抛；
        # - nan：拿它比大小永远为假 → 超时判断形同虚设，请求能挂到天荒地老；
        # - inf：无限等待 → 老人那一顿永远等不到结果。
        # 这三种 `float()` 都能解析成功，光靠 except ValueError 兜不住。
        if parsed is None or not math.isfinite(parsed) or parsed <= 0:
            parsed = None
        if parsed is not None:
            timeout_seconds = parsed

    return AiConfig(
        base_url=(source.get("SMA_AI_BASE_URL") or "").strip(),
        api_key=(source.get("SMA_AI_API_KEY") or "").strip(),
        model=(source.get("SMA_AI_MODEL") or "").strip(),
        timeout_seconds=timeout_seconds,
        mock_mode=(source.get("SMA_AI_MOCK") or "").strip(),
    )
