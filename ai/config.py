"""AI 服务的配置读取。

配置只从环境变量读，仓库里没有任何 .env 约定，也绝不保存 API key。
"""

import os
from dataclasses import dataclass
from typing import Mapping, Optional


DEFAULT_BASE_URL = "https://api.minimax.cn/v1"
DEFAULT_MODEL = "MiniMax-M3.1-Flash"
DEFAULT_TIMEOUT_SECONDS = 45.0


@dataclass(frozen=True)
class AiConfig:
    """一次识别请求用到的全部配置。"""

    base_url: str = DEFAULT_BASE_URL
    api_key: str = ""
    model: str = DEFAULT_MODEL
    timeout_seconds: float = DEFAULT_TIMEOUT_SECONDS
    # 非空时强制走假实现，仅供测试使用；
    # 取值 echo / different / mismatch / extra / short / unknown（见 ai/mock_recognizer.py）。
    mock_mode: str = ""

    @property
    def enabled(self) -> bool:
        """配置了 API key 才算可用；空 key 时识别器一律不可用，绝不退化成 mock。"""
        return bool(self.api_key)


def load_config(env: Optional[Mapping[str, str]] = None) -> AiConfig:
    """从环境变量读取配置。env 为空时读 os.environ，便于测试注入。"""
    source: Mapping[str, str] = os.environ if env is None else env

    timeout_seconds = DEFAULT_TIMEOUT_SECONDS
    raw_timeout = (source.get("SMA_AI_TIMEOUT_SECONDS") or "").strip()
    if raw_timeout:
        try:
            timeout_seconds = float(raw_timeout)
        except ValueError:
            # 配了非法超时值就退回默认值，不要让整个服务起不来。
            timeout_seconds = DEFAULT_TIMEOUT_SECONDS

    return AiConfig(
        base_url=(source.get("SMA_AI_BASE_URL") or "").strip() or DEFAULT_BASE_URL,
        api_key=(source.get("SMA_AI_API_KEY") or "").strip(),
        model=(source.get("SMA_AI_MODEL") or "").strip() or DEFAULT_MODEL,
        timeout_seconds=timeout_seconds,
        mock_mode=(source.get("SMA_AI_MOCK") or "").strip(),
    )
