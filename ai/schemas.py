"""AI 模块内部使用的数据结构。

这些类型只在模块内部流转，不直接出现在接口响应里。

模块现在有**两个**能力：

- **识别**（建计划时）：一张照片 → 药名 + 外观描述 + 片数 + 置信度；
- **判定**（核对时）：当前照片 + N 张参考照片 + 计划 → 每味药的「是不是同一种药」。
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


# ---------- 识别（建计划时） ----------


@dataclass(frozen=True)
class IdentifiedMedicine:
    """从一张照片里识别出的一味药。

    **识别只是替用户省打字**：name 可能认错，客户端必须允许用户改。
    照片才是核对时的证据。
    """

    name: str = ""
    appearance: str = ""
    description: str = ""
    count: int = 0
    confidence: float = 0.0


# ---------- 判定（核对时） ----------


@dataclass(frozen=True)
class MedicineVerdict:
    """模型对**一味药**的判定。

    [is_same_drug] 是**三态**，必须真正区分开：

    - True：参考照片与本次照片里的是同一种药；
    - False：不是同一种药；
    - None：**说不准**（三态里的第三态，不许用 0/1/"" 之类的假值代替）。

    说不准时**不下「不一致」的结论**，只提示人工确认。
    """

    index: int
    is_same_drug: Optional[bool]
    count: int = 0
    confidence: float = 0.0
    note: str = ""
    appearance: Optional[str] = None
    read_name: Optional[str] = None
    """本次照片（第一张）上读到的药名。

    三态必须真正区分开：

    - None：模型没说（说不准），转人工确认；
    - ""：模型读了，但照片上没有药名，核对直接失败；
    - 非空字符串：实际读到的药名，必须与计划里的药名一致。
    """


@dataclass(frozen=True)
class VerifyJudgement:
    """一次图对图判定的全部结果。"""

    verdicts: Tuple[MedicineVerdict, ...] = field(default_factory=tuple)
    """哪些下标**有**参考照片。没有参考照片的药不参与判定。"""
    reference_indices: Tuple[int, ...] = field(default_factory=tuple)
    """
    照片里有没有计划外的药。

    **三态**：True（明确有）/ False（明确没有）/ **None（模型没说或说不清）**。

    None **不是** False——把「没说」当成「没有」会凭空造出一个「一致」：
    模型从来没说过「没有多余的药」，它只是没说。按「没有」处理等于
    **凭空虚构一个肯定结论**，那正是本项目最要防的假保证。
    """
    has_extra_medicine: Optional[bool] = None
    extra_name: str = ""


# ---------- 比对结果 ----------


@dataclass(frozen=True)
class DetectedItem:
    """核对结果里的一味药。

    [name] 是**计划里的**药名（界面显示「这次该吃什么」），
    [matched_name] 只有这一项完全通过时才填计划里的药名，界面靠它画 ✓ 还是 ✗。
    """

    name: str
    count: int = 0
    confidence: float = 0.0
    # reference 表示这次走的是「图对图」路线。
    source: Optional[str] = None
    appearance: Optional[str] = None
    matched_name: Optional[str] = None


@dataclass(frozen=True)
class Difference:
    """与计划的差异。reason 取值 missing / extra / count_mismatch。"""

    name: str
    expected: int
    detected: int
    reason: str


@dataclass(frozen=True)
class CompareResult:
    """一次核对的结果。"""

    matched: bool
    detected: Tuple[DetectedItem, ...]
    differences: Tuple[Difference, ...]
    result_message: str
    needs_manual_confirmation: bool
    fatal_error: Optional[str] = None
    """药名前提失败的硬错误；它不是「说不准」，也不是差异条目。"""
