"""识别结果与服药计划的比对算法。

这个模块是**纯函数**：不碰网络、文件、时钟与随机数，同样的输入永远得到同样的输出。
"""

import re
import unicodedata
from dataclasses import dataclass, replace
from typing import Dict, List, Optional, Sequence, Set, Tuple

from ai.schemas import DetectedItem, PlanMedicine, PlanSnapshot, RecognitionResult


# 置信度低于这个值就算「无法可靠识别」。
LOW_CONFIDENCE_THRESHOLD = 0.6
# 外观描述的相似度低于这个值就不算命中，宁可交给人工确认也不硬判。
APPEARANCE_MATCH_THRESHOLD = 0.5

# 名称完全一致的匹配得分。
NAME_EXACT_SCORE = 1.0
# 名称互相包含（长度 >= 2 字）的匹配得分。
#
# ⚠️ 这个得分只用来**配对**（好去比数量），**不构成身份认定**：
# 「阿司匹林」是「阿司匹林肠溶片」的前缀，但它们是不同产品（肠溶、缓释、规格都不同）；
# 「阿莫西林」是「阿莫西林克拉维酸钾」的前缀，更是不同的抗生素配伍。
# 用子串包含当身份依据，会给老人一个「这些就是我要吃的药」的假保证——
# 而假保证是这类工具最危险的失败模式。含包含关系的一律要人工确认。
NAME_CONTAINS_SCORE = 0.9
# 外观描述一方包含另一方的匹配得分。
#
# ⚠️ 同样只是**配对**用：外观再像也不能证明它就是这味药
# （白片长得都差不多）。散装药片路线一律要人工确认。
APPEARANCE_CONTAINS_SCORE = 0.8
# bigram 相似度折算后的得分下限（折算区间是 0.5 ~ 0.8）。
APPEARANCE_MIN_SCORE = 0.5

# 名称关系的三种取值。
NAME_RELATION_IDENTICAL = "identical"
NAME_RELATION_RELATED = "related"
NAME_RELATION_UNRELATED = "unrelated"


@dataclass(frozen=True)
class Difference:
    """与计划的差异。reason 取值 missing / extra / count_mismatch。"""

    name: str
    expected: int
    detected: int
    reason: str


@dataclass(frozen=True)
class CompareOutcome:
    """一次核对的结果。"""

    matched: bool
    detected: Tuple[DetectedItem, ...]
    differences: Tuple[Difference, ...]
    result_message: str
    needs_manual_confirmation: bool


def normalize_name(value: str) -> str:
    """归一化药名：去首尾空白与内部空白、全角转半角、统一小写。"""
    if not value:
        return ""
    text = unicodedata.normalize("NFKC", value)
    return re.sub(r"\s+", "", text).lower()


def normalize_appearance(value: str) -> str:
    """归一化外观描述：去标点与空白、全角转半角、统一小写。"""
    if not value:
        return ""
    text = unicodedata.normalize("NFKC", value)
    return re.sub(r"[^\w]", "", text).lower()


def _bigrams(text: str) -> Set[str]:
    """字符二元组；不足两个字时退化成单字集合。"""
    if len(text) < 2:
        return {text} if text else set()
    return {text[index:index + 2] for index in range(len(text) - 1)}


def _jaccard(left: str, right: str) -> float:
    """字符 bigram 的 Jaccard 相似度。"""
    left_grams = _bigrams(left)
    right_grams = _bigrams(right)
    if not left_grams or not right_grams:
        return 0.0
    union = left_grams | right_grams
    if not union:
        return 0.0
    return len(left_grams & right_grams) / len(union)


def name_relation(plan_name: str, detected_name: str) -> str:
    """判断两个药名是什么关系：完全相同 / 只是包含 / 无关。

    「只是包含」要单独拎出来：前缀相同常常是**不同的药**
    （阿司匹林 vs 阿司匹林肠溶片、阿莫西林 vs 阿莫西林克拉维酸钾），
    拿它当身份依据会给老人一个「这些就是我要吃的药」的假保证。
    """
    left = normalize_name(plan_name)
    right = normalize_name(detected_name)
    if not left or not right:
        return NAME_RELATION_UNRELATED
    if left == right:
        return NAME_RELATION_IDENTICAL
    if len(left) >= 2 and len(right) >= 2 and (left in right or right in left):
        return NAME_RELATION_RELATED
    return NAME_RELATION_UNRELATED


def name_match_score(plan_name: str, detected_name: str) -> float:
    """按药名计算配对得分：相等 1.0，互相包含（>= 2 字）0.9，否则 0。

    **得分高不等于认定是同一种药**——认定看 [establishes_identity]。
    """
    left = normalize_name(plan_name)
    right = normalize_name(detected_name)
    if not left or not right:
        return 0.0
    if left == right:
        return NAME_EXACT_SCORE
    if len(left) >= 2 and len(right) >= 2 and (left in right or right in left):
        return NAME_CONTAINS_SCORE
    return 0.0


def establishes_identity(medicine: PlanMedicine, item: DetectedItem) -> bool:
    """这一对能不能认定是**同一种药**。

    只有「**读到药名**（source 不是 appearance）**且药名完全一致**」才算认定：

    - 散装药片路线（`source == "appearance"`）压根没读到药名，
      外观再像也不能说它就是这味药——白片长得都差不多；
    - 药名只是互相包含也不行——那是不同产品的关系，剂型与规格都可能不一样。

    认不出来的，一律交给人工确认（`needs_manual_confirmation`）。
    """
    if (item.source or "").strip().lower() == "appearance":
        return False
    return name_relation(medicine.name, item.name) == NAME_RELATION_IDENTICAL


def appearance_match_score(plan_appearance: str, detected_appearance: Optional[str]) -> float:
    """按外观描述计算匹配得分（散装药片的主路径）。

    计划里没填外观描述时得分**恒为 0**——不许瞎猜，只能靠药名匹配。
    """
    if not plan_appearance or not plan_appearance.strip():
        return 0.0
    if not detected_appearance or not detected_appearance.strip():
        return 0.0
    left = normalize_appearance(plan_appearance)
    right = normalize_appearance(detected_appearance)
    if not left or not right:
        return 0.0
    if len(left) >= 2 and len(right) >= 2 and (left in right or right in left):
        return APPEARANCE_CONTAINS_SCORE
    similarity = _jaccard(left, right)
    if similarity < APPEARANCE_MATCH_THRESHOLD:
        # 相似度不够就不算命中，避免把不相干的药片硬对上。
        return 0.0
    # 把相似度折算到 0.5 ~ 0.8 之间：越像得分越接近 0.8。
    span = APPEARANCE_CONTAINS_SCORE - APPEARANCE_MIN_SCORE
    return APPEARANCE_MIN_SCORE + span * similarity


def is_reliable(item: DetectedItem) -> bool:
    """判断一项识别结果能不能当作可靠依据。

    置信度低于阈值、名字是 unknown（认不出）、数量不是正数，都算「无法可靠识别」。
    """
    if item.confidence < LOW_CONFIDENCE_THRESHOLD:
        return False
    if normalize_name(item.name) in ("", "unknown"):
        return False
    if item.count <= 0:
        return False
    return True


def _pair_score(medicine: PlanMedicine, item: DetectedItem) -> float:
    """计划里的一味药与一项识别结果之间的匹配得分。"""
    score = name_match_score(medicine.name, item.name)
    appearance = appearance_match_score(medicine.appearance, item.appearance)
    return max(score, appearance)


def _greedy_match(
    medicines: Sequence[PlanMedicine],
    items: Sequence[DetectedItem],
    item_indices: Sequence[int],
    used_plan_indices: Sequence[int] = (),
) -> List[Tuple[int, int, float]]:
    """贪心匹配：得分高的先配对，一对一。

    同分时按计划顺序、识别顺序决定，保证同样的输入得到同样的结果。
    """
    used_plan = set(used_plan_indices)
    candidates: List[Tuple[float, int, int]] = []
    for plan_index, medicine in enumerate(medicines):
        if plan_index in used_plan:
            continue
        for item_index in item_indices:
            score = _pair_score(medicine, items[item_index])
            if score <= 0:
                continue
            candidates.append((score, plan_index, item_index))

    candidates.sort(key=lambda row: (-row[0], row[1], row[2]))
    pairs: List[Tuple[int, int, float]] = []
    taken_plan = set(used_plan)
    taken_items: Set[int] = set()
    for score, plan_index, item_index in candidates:
        if plan_index in taken_plan or item_index in taken_items:
            continue
        taken_plan.add(plan_index)
        taken_items.add(item_index)
        pairs.append((plan_index, item_index, score))
    return pairs


def _difference_names(differences: Sequence[Difference]) -> str:
    """把差异里的药名拼成「、」分隔的一段。"""
    names: List[str] = []
    for difference in differences:
        if difference.name not in names:
            names.append(difference.name)
    return "、".join(names)


def _identity_hint(medicine: PlanMedicine, item: DetectedItem) -> str:
    """配上了、但认不出身份时，给老人看的一句说明。

    宁可说「请人工确认」，也不说「一致」——
    假保证（让他以为这堆药就是对的）比多一句确认危险得多。
    """
    if (item.source or "").strip().lower() == "appearance":
        return "散装药片只能看出外观与数量对得上，认不出药名，请人工确认是不是这味药。"
    relation = name_relation(medicine.name, item.name)
    if relation == NAME_RELATION_RELATED:
        return (f"「{medicine.name}」与「{item.name}」可能是同一种药，"
                f"但剂型或规格可能不同，请人工确认。")
    return f"「{item.name}」与计划里的「{medicine.name}」对不上，请人工确认。"


def compare(plan: PlanSnapshot, recognized: RecognitionResult) -> CompareOutcome:
    """把识别结果和服药计划比对，得出核对结论。

    规则要点：
    * 认不出（置信度低或名字是 unknown）的项一律不算「一致」，也不进差异；
    * 计划里没填外观描述时，散装药片无法自动比对，转人工确认而不是硬判；
    * 拍到的多于计划的算多，计划里有而没拍到的算少，数量对不上算数量不一致。
    """
    items = list(recognized.items)

    # 一片都没识别出来：全部按「没拍到」处理，并提示重新拍照。
    if not items:
        differences = tuple(
            Difference(name=medicine.name, expected=medicine.count, detected=0,
                       reason="missing")
            for medicine in plan.medicines
        )
        return CompareOutcome(
            matched=False,
            detected=(),
            differences=differences,
            result_message="没有识别到药片，请重新拍照。",
            needs_manual_confirmation=False,
        )

    reliable_indices = [index for index, item in enumerate(items) if is_reliable(item)]
    unreliable_indices = [index for index, item in enumerate(items)
                           if not is_reliable(item)]

    # 可靠项之间贪心匹配；不可靠项不进差异，只允许在没人认领时补一个 matched_name。
    pairs = _greedy_match(plan.medicines, items, reliable_indices)
    matched_plan_indices = {plan_index for plan_index, _, _ in pairs}
    matched_item_indices = {item_index for _, item_index, _ in pairs}
    weak_pairs = _greedy_match(
        plan.medicines, items, unreliable_indices, matched_plan_indices
    )

    matched_name_by_item: Dict[int, str] = {}
    for plan_index, item_index, _ in pairs:
        matched_name_by_item[item_index] = plan.medicines[plan_index].name
    for plan_index, item_index, _ in weak_pairs:
        matched_name_by_item.setdefault(item_index, plan.medicines[plan_index].name)
    claimed_plan_indices = matched_plan_indices | {
        plan_index for plan_index, _, _ in weak_pairs
    }

    differences: List[Difference] = []
    # 配上了但**认不出身份**的那些：外观吻合、或者药名只是包含关系。
    # 它们一律要人工确认——绝不据此说「与计划一致」。
    identity_hints: List[str] = []

    # 配上了但数量对不上。
    for plan_index, item_index, _ in pairs:
        medicine = plan.medicines[plan_index]
        item = items[item_index]
        if not establishes_identity(medicine, item):
            identity_hints.append(_identity_hint(medicine, item))
        if item.count != medicine.count:
            differences.append(Difference(
                name=medicine.name,
                expected=medicine.count,
                detected=item.count,
                reason="count_mismatch",
            ))

    # 本次是散装药片识别（只描述了外观）时，计划里没填外观描述的药没法自动比对，
    # 不伪造「没拍到」的差异，改为提示人工确认。
    appearance_recognized = any(
        (item.source or "").strip().lower() == "appearance" for item in items
    )
    unverified_plan_indices: List[int] = []
    for plan_index, medicine in enumerate(plan.medicines):
        if plan_index in claimed_plan_indices:
            continue
        if appearance_recognized and not medicine.appearance.strip():
            unverified_plan_indices.append(plan_index)
            continue
        if unreliable_indices:
            # 认不出 != 没有：这一轮有认不出的药片时，不生成「没拍到」的差异。
            continue
        differences.append(Difference(
            name=medicine.name,
            expected=medicine.count,
            detected=0,
            reason="missing",
        ))

    # 拍到了但计划里没有。散装药片认不出来时无法判断它是不是计划里那味药，
    # 这种情况下不伪造「多出来」的差异，交给人工确认。
    for item_index in reliable_indices:
        if item_index in matched_item_indices:
            continue
        item = items[item_index]
        is_appearance = (item.source or "").strip().lower() == "appearance"
        if unverified_plan_indices and is_appearance:
            continue
        differences.append(Difference(
            name=item.name,
            expected=0,
            detected=item.count,
            reason="extra",
        ))

    needs_manual_confirmation = (
        bool(unreliable_indices)
        or bool(unverified_plan_indices)
        or bool(identity_hints)
    )
    matched = not differences and not needs_manual_confirmation

    parts: List[str] = []
    if unreliable_indices:
        parts.append("存在无法可靠识别的药片，请人工确认。")
    if identity_hints:
        parts.append(identity_hints[0])
        if len(identity_hints) > 1:
            parts.append(f"另有 {len(identity_hints) - 1} 处需要人工确认。")
    if unverified_plan_indices:
        name = plan.medicines[unverified_plan_indices[0]].name
        parts.append(f"计划中的「{name}」没有填写外观描述，无法核对散装药片，请人工确认。")
    if differences:
        if parts:
            parts.append(f"另有 {len(differences)} 处与计划不一致，请人工核对。")
        else:
            parts.append(f"{_difference_names(differences)}数量与计划不一致，请重新核对")
    if not parts:
        parts.append("检测结果与当前服药计划一致")

    detected = tuple(
        replace(item, matched_name=matched_name_by_item.get(index))
        for index, item in enumerate(items)
    )

    return CompareOutcome(
        matched=matched,
        detected=detected,
        differences=tuple(differences),
        result_message="".join(parts),
        needs_manual_confirmation=needs_manual_confirmation,
    )
