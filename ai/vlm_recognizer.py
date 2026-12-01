"""真实云端多模态实现。

用标准库 urllib.request 发请求，不引入 httpx / requests；
HTTPError / URLError 一律包成 AiRequestError，错误消息里不许带 key、不许带请求体。

两个能力：
- identify()：一张图；
- judge()：当前照片 + N 张参考照片，**一次调用**（不要每味药调一次——
  N+1 次调用会让核对页等上一分钟）。
"""


import base64
import json
from typing import Callable, Dict, List, Optional, Sequence, Tuple
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

from ai.config import AiConfig
from ai.errors import AiRequestError, AiResponseError, AiUnavailableError
from ai.prompt import build_compare_prompt, build_identify_prompt
from ai.schemas import (
    IdentifiedMedicine,
    MedicineVerdict,
    PlanSnapshot,
    VerifyJudgement,
)


# 可注入的传输层：url、请求头、请求体、超时 -> 响应字节。
Transport = Callable[[str, Dict[str, str], bytes, float], bytes]


# 模型响应的体积上限。
#
# 正常响应是**几 KB** 的 JSON；1MB 已经是离谱的量级。
# ⚠️ **必须有上限**：不设限的话，一个异常（或恶意）的服务可以回一个
# 几百 MB 的响应 → `response.read()` 把它整个读进内存 → 手机直接被 OOM 杀掉
# （而老人看到的只是「App 闪退」）。
MAX_RESPONSE_BYTES = 1024 * 1024


def urllib_transport(url: str, headers: Dict[str, str], body: bytes,
                     timeout: float) -> bytes:
    """默认传输层：用 urllib.request 发 POST 请求。"""
    request = Request(url, data=body, headers=headers, method="POST")
    try:
        with urlopen(request, timeout=timeout) as response:
            # ⚠️ **只读上限 + 1 字节**：读多了才知道超没超，
            # 而 `read()` 不带参数会把整个响应读进内存。
            payload = response.read(MAX_RESPONSE_BYTES + 1)
            if len(payload) > MAX_RESPONSE_BYTES:
                raise AiResponseError("识别服务返回内容过大")
            return payload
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


def _image_media_type(image_bytes: bytes) -> str:
    """按魔数判断图片类型——不信客户端说的，也不一律当 JPEG。

    后端收到什么字节就是什么字节：客户端压缩出来的是 JPEG，所以平时碰巧对；
    传进来的是 PNG 时，data URI 里的类型就是**假的**——模型按 JPEG 去解一张 PNG，
    识别质量会莫名其妙地掉，而且**没人看得出来为什么**。
    """
    if image_bytes.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if image_bytes.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if image_bytes[:6] in (b"GIF87a", b"GIF89a"):
        return "image/gif"
    if image_bytes.startswith(b"RIFF") and image_bytes[8:12] == b"WEBP":
        return "image/webp"
    # 认不出来就当 JPEG（客户端压缩出来的就是 JPEG）
    return "image/jpeg"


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


def _as_read_name(value) -> Optional[str]:
    """解析本次照片上读到的药名，保留三态。

    None 是模型没说；空字符串是照片上确实没有药名；非空字符串是实际读数。
    不能把空串折叠成 None，否则「没药名」会被误当成「说不准」。
    """
    if value is None:
        return None
    if not isinstance(value, str):
        return None
    return value.strip()


def _as_tristate(value) -> Optional[bool]:
    """三态：True / False / None（说不准）。

    **null 必须真的保留成 None**，不能当成 False——
    「说不准」与「确定不是同一种药」是两件事，混起来就是硬判。
    """
    if value is None:
        return None
    if isinstance(value, bool):
        return value
    if isinstance(value, str):
        text = value.strip().lower()
        if text in ("true", "yes", "1"):
            return True
        if text in ("false", "no", "0"):
            return False
        return None
    if isinstance(value, (int, float)):
        return bool(value)
    return None


def _as_optional_bool(value) -> Optional[bool]:
    """三态布尔：只认**明确的** true/false，认不出就是 None。

    绝不能 fail-open 成 False——「模型没说有没有多余的药」不等于
    「没有多余的药」，后者会凭空造出一个「一致」。

    ⚠️ **数字不算 bool**：模型返回 1/0 说明它没按格式来，
    不该由我们替它猜成 True/False——猜错了就是一句假保证。
    """
    if isinstance(value, bool):
        return value
    if isinstance(value, str):
        text = value.strip().lower()
        if text in ("true", "yes"):
            return True
        if text in ("false", "no"):
            return False
        return None
    return None


class VlmRecognizer:
    """调用云端多模态模型。"""

    def __init__(self, config: AiConfig, transport: Optional[Transport] = None):
        if not config.configured:
            # 真实实现在配置不齐时必须直接报错，绝不能退化成 mock。
            # 判据与工厂是同一个（AiConfig.configured），免得两处说法走样。
            raise AiUnavailableError("AI 识别服务未配置")
        self._config = config
        self._transport = transport or urllib_transport

    # ---------- 识别 ----------

    def identify(self, image_bytes: bytes) -> IdentifiedMedicine:
        if not image_bytes:
            raise AiRequestError("图片为空")

        data = self._call(
            build_identify_prompt(),
            [image_bytes],
        )
        return IdentifiedMedicine(
            name=_as_optional_text(data.get("name")) or "",
            appearance=_as_optional_text(data.get("appearance")) or "",
            description=_as_optional_text(data.get("description")) or "",
            count=_as_int(data.get("count")),
            confidence=_as_float(data.get("confidence")),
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

        # 图片顺序：第一张是当前照片，其后按 references 的顺序是各味药的参考照片。
        images = [image_bytes] + [bytes_ for _, bytes_ in references]
        # 提示词里的图片编号必须和实际发过去的图片对得上，所以这里传实际的下标。
        data = self._call(
            build_compare_prompt(plan, [index for index, _ in references]),
            images,
        )

        items = data.get("items")
        if not isinstance(items, list):
            raise AiResponseError("识别结果无法解析")

        verdicts = []
        for item in items:
            if not isinstance(item, dict):
                continue
            verdicts.append(MedicineVerdict(
                index=_as_int(item.get("index")),
                is_same_drug=_as_tristate(item.get("is_same_drug")),
                count=_as_int(item.get("count")),
                confidence=_as_float(item.get("confidence")),
                note=_as_optional_text(item.get("note")) or "",
                appearance=_as_optional_text(item.get("appearance")),
                read_name=_as_read_name(item.get("read_name")),
            ))

        return VerifyJudgement(
            verdicts=tuple(verdicts),
            reference_indices=tuple(index for index, _ in references),
            # 模型**没说**就是 None（说不准），不是 False（明确没有）。
            has_extra_medicine=_as_optional_bool(data.get("has_extra_medicine")),
            extra_name=_as_optional_text(data.get("extra_name")) or "",
        )

    # ---------- 内部 ----------

    def _call(self, prompt: str, images: Sequence[bytes]) -> Dict:
        """发一次请求，解析模型返回的 JSON。"""
        content = [{"type": "input_text", "text": prompt}]
        for image_bytes in images:
            content.append({
                "type": "input_image",
                # 类型按**魔数**判断，不写死：写死的话传 PNG 时会拿 JPEG 的头去解 PNG。
                "image_url": f"data:{_image_media_type(image_bytes)};base64," +
                            base64.b64encode(image_bytes).decode("ascii"),
            })

        # 线格式已实测可用，不要改：input 里一段文字 + 若干段 base64 图片。
        payload = {
            "model": self._config.model,
            # reasoning.effort 必须锁 low：max 会烧掉 16k tokens，low 约 600 tokens。
            "reasoning": {"effort": "low"},
            "input": [{"role": "user", "content": content}],
        }
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers = {
            "Authorization": f"Bearer {self._config.api_key}",
            "Content-Type": "application/json",
        }
        url = self._config.base_url.rstrip("/") + "/responses"
        raw = self._transport(url, headers, body, self._config.timeout_seconds)
        return self._parse_json(raw)

    def _parse_json(self, raw: bytes) -> Dict:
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
        return data
