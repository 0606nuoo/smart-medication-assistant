"""AI 模块内部使用的数据结构。

这些类型只在模块内部流转，不直接出现在接口响应里。
"""

from dataclasses import dataclass, field
from typing import Optional, Tuple


@dataclass(frozen=True)
class PlanMedicine:
    """计划中的一味药。appearance 为空字符串表示没填外观描述。"""

    name: str
    count: int = 1
    appearance: str = ""


@dataclass(frozen=True)
class PlanSnapshot:
    """一次核对用的服药计划快照。"""

    title: str = ""
    time: str = ""
    medicines: Tuple[PlanMedicine, ...] = field(default_factory=tuple)


@dataclass(frozen=True)
class DetectedItem:
    """识别到的一类药片。matched_name 是它匹配上的计划药名，没匹配上为空。"""

    name: str
    count: int = 0
    confidence: float = 0.0
    # package 表示从药盒/药板上读到了药名，appearance 表示只读到了外观描述。
    source: Optional[str] = None
    appearance: Optional[str] = None
    matched_name: Optional[str] = None


@dataclass(frozen=True)
class RecognitionResult:
    """一次识别的全部结果。"""

    items: Tuple[DetectedItem, ...] = field(default_factory=tuple)
