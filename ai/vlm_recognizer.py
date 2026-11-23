"""真实云端多模态识别实现。

用标准库 urllib.request 发请求，不引入 httpx / requests；
HTTPError / URLError 一律包成 AiRequestError，错误消息里不许带 key、不许带请求体。
"""

import base64
import json
from typing import Callable, Dict, List, Optional
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

from ai.config import AiConfig
from ai.errors import AiRequestError, AiResponseError, AiUnavailableError
from ai.prompt import build_prompt
from ai.schemas import DetectedItem, PlanSnapshot, RecognitionResult


# 可注入的传输层：url、请求头、请求体、超时 -> 响应字节。
Transport = Callable[[str, Dict[str, str], bytes, float], bytes]


def urllib_transport(url: str, headers: Dict[str, str], body: bytes,
                     timeout: float) -> bytes:
    """默认传输层：用 urllib.request 发 POST 请求。"""
    request = Request(url, data=body, headers=headers, method="POST")
    try:
        with urlopen(request, timeout=timeout) as response:
            return response.read()
    except HTTPError as error:
        # 只报状态码，不报响应体——响应体里可能有识别结果（健康数据）。
        raise AiRequestError(f"识别服务返回错误状态 {error.code}") from None
    except URLError:
        raise AiRequestError("识别服务连接失败") from None
    except OSError:
        raise AiRequestError("识别服务连接失败") from None


def _strip_code_fence(text: str) -> str:
    """剥掉模型可能带上的 ``` 代码围栏。"""
    stripped = text.strip()
    if not stripped.startswith("```"):
        return stripped
    lines = stripped.splitlines()
    if lines and lines[0].strip().startswith("```"):
        lines = lines[1:]
    if lines and lines[-1].strip().startswith("```"):
        lines = lines[:-1]
    return "\n".join(lines).strip()


def _extract_output_text(envelope) -> Optional[str]:
    """从响应里取出纯文本：先找顶层 output_text，再找 output[].content[].text。"""
    if not isinstance(envelope, dict):
        return None
    text = envelope.get("output_text")
    if isinstance(text, str) and text.strip():
        return text
    output = envelope.get("output")
    if isinstance(output, list):
        parts: List[str] = []
        for entry in output:
            if not isinstance(entry, dict):
                continue
            content = entry.get("content")
            if not isinstance(content, list):
                continue
            for item in content:
                if isinstance(item, dict) and isinstance(item.get("text"), str):
                    parts.append(item["text"])
        if parts:
            return "".join(parts)
    return None


def _as_float(value) -> float:
    """把置信度转成 float；字符串数字也认，认不出就是 0.0（安全侧）。"""
    if isinstance(value, bool):
        return 0.0
    if isinstance(value, (int, float)):
        return float(value)
    if isinstance(value, str):
        try:
            return float(value.strip())
        except ValueError:
            return 0.0
    return 0.0


def _as_int(value) -> int:
    """把数量转成 int；认不出就是 0（不瞎猜片数）。"""
    if isinstance(value, bool):
        return 0
    if isinstance(value, int):
        return value
    if isinstance(value, float):
        return int(value)
    if isinstance(value, str):
        try:
            return int(value.strip())
        except ValueError:
            return 0
    return 0


def _as_optional_text(value) -> Optional[str]:
    """取一段非空文本，空值一律当没有。"""
    if not isinstance(value, str):
        return None
    text = value.strip()
    return text or None


def _parse_item(raw: Dict) -> DetectedItem:
    """解析模型给出的一个识别项；缺字段按「认不出」处理。"""
    name = _as_optional_text(raw.get("name")) or ""
    count = _as_int(raw.get("count"))
    confidence = _as_float(raw.get("confidence"))
    source = _as_optional_text(raw.get("source"))
    if source is not None:
        source = source.lower()
    appearance = _as_optional_text(raw.get("appearance"))
    return DetectedItem(
        name=name,
        count=count,
        confidence=confidence,
        source=source,
        appearance=appearance,
    )


class VlmRecognizer:
    """调用云端多模态模型识别药片。"""

    def __init__(self, config: AiConfig, transport: Optional[Transport] = None):
        if not config.api_key:
            # 真实实现在 key 缺失时必须直接报错，绝不能退化成 mock。
            raise AiUnavailableError("AI 识别服务未配置")
        self._config = config
        self._transport = transport or urllib_transport

    def recognize(self, image_bytes: bytes, plan: PlanSnapshot) -> RecognitionResult:
        if not image_bytes:
            raise AiRequestError("图片为空")

        # 线格式已实测可用，不要改：input 里一段文字 + 一段 base64 图片。
        # 客户端压缩后的照片是 JPEG，所以这里固定用 image/jpeg。
        payload = {
            "model": self._config.model,
            # reasoning.effort 必须锁 low：max 会烧掉 16k tokens，low 约 600 tokens。
            "reasoning": {"effort": "low"},
            "input": [{
                "role": "user",
                "content": [
                    {"type": "input_text", "text": build_prompt(plan)},
                    {"type": "input_image",
                     "image_url": "data:image/jpeg;base64," +
                                 base64.b64encode(image_bytes).decode("ascii")},
                ],
            }],
        }
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers = {
            "Authorization": f"Bearer {self._config.api_key}",
            "Content-Type": "application/json",
        }
        url = self._config.base_url.rstrip("/") + "/responses"
        raw = self._transport(url, headers, body, self._config.timeout_seconds)
        return self._parse(raw)

    def _parse(self, raw: bytes) -> RecognitionResult:
        """解析模型响应；解析不出来就报错，绝不编造结果。"""
        try:
            envelope = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, ValueError):
            raise AiResponseError("识别结果无法解析") from None

        text = _extract_output_text(envelope)
        if not text:
            raise AiResponseError("识别结果无法解析")

        text = _strip_code_fence(text)
        try:
            data = json.loads(text)
        except ValueError:
            raise AiResponseError("识别结果无法解析") from None
        if not isinstance(data, dict):
            raise AiResponseError("识别结果无法解析")

        items = data.get("items")
        if not isinstance(items, list):
            raise AiResponseError("识别结果无法解析")

        return RecognitionResult(items=tuple(
            _parse_item(item) for item in items if isinstance(item, dict)
        ))
