"""图对图核对的比对算法。

**纯函数**：不碰网络、文件、时钟与随机数，同样的输入永远得到同样的输出。

这一版的规则（上一版的「子串包含只用来配对」「散装药片路线永远不判一致」
那套整体作废——旧路线没了）：

- **数量核对**自动：照片里有几片 vs 计划要几片；
- **身份认定**只看一件事：模型直接判定「参考照片与本次照片是同一种药」，
  而且置信度够（≥ 0.60）。
- **「模型没说」不等于「没有」**：凡是要给出肯定结论的字段，
  模型必须**明确表态**；表态缺失（None）一律转人工确认。

宁可要人工确认，也不能给一个错误的「一致」结论——
假保证（让老人以为这堆药就是对的）比多一句确认危险得多。
"""


from typing import Dict, List, Optional, Sequence

from ai.schemas import (
    CompareResult,
    DetectedItem,
    Difference,
    PlanSnapshot,
    VerifyJudgement,
)


# 置信度低于这个值就算「认不准」，不许硬判。
LOW_CONFIDENCE_THRESHOLD = 0.6

# 差异的原因。
REASON_MISSING = "missing"
REASON_EXTRA = "extra"
REASON_COUNT_MISMATCH = "count_mismatch"

# 这一轮走的是「图对图」路线。
SOURCE_REFERENCE = "reference"

# 低置信度时的固定措辞，一个字都不能改。
LOW_CONFIDENCE_MESSAGE = "存在无法可靠识别的药片，请人工确认。"


def _difference_message(difference: Difference) -> str:
    """一条差异给老人看的话。"""
    if difference.reason == REASON_COUNT_MISMATCH:
        return f"「{difference.name}」数量与计划不一致，请重新核对。"
    if difference.reason == REASON_MISSING:
        return f"计划里的「{difference.name}」在本次照片里没找到，请重新核对。"
    return f"照片里有计划外的药片（{difference.name}），请重新核对。"


def compare(plan: PlanSnapshot, judgement: VerifyJudgement) -> CompareResult:
    """把图对图判定与服药计划比对，得出核对结论。

    逐条规则（对应接口文档第 9 章）：

    1. 没有参考照片 → 该味药不参与判定，转人工确认；
    2. 有参考照片但没有该下标的判定 → 转人工确认；
    3. is_same_drug 是 None（说不准）→ 转人工确认，**不下「不一致」的结论**；
    4. confidence < 0.60 → 转人工确认，不硬判；
    5. is_same_drug 是 False → missing；
    6. is_same_drug 是 True → 片数相等即通过，否则 count_mismatch；
    7. has_extra_medicine 是 True → extra；是 False → 明确没有，不加差异；
       是 None（模型没说）→ 转人工确认，**不加 extra**（模型没说有，就不能说有）。
    """
    verdicts_by_index: Dict[int, object] = {
        verdict.index: verdict for verdict in judgement.verdicts
    }
    reference_indices = set(judgement.reference_indices)

    detected: List[DetectedItem] = []
    differences: List[Difference] = []
    manual_reasons: List[str] = []
    low_confidence = False

    for index, medicine in enumerate(plan.medicines):
        if index not in reference_indices:
            # 没有参考照片：这味药压根没法核对，不参与判定，也不给结论。
            manual_reasons.append(
                f"计划中的「{medicine.name}」没有参考照片，无法核对，请人工确认。"
            )
            detected.append(DetectedItem(
                name=medicine.name,
                count=0,
                confidence=0.0,
                source=SOURCE_REFERENCE,
                appearance=None,
                matched_name=None,
            ))
            continue

        verdict = verdicts_by_index.get(index)
        if verdict is None:
            manual_reasons.append(
                f"计划中的「{medicine.name}」缺少本次的判定结果，无法核对，请人工确认。"
            )
            detected.append(DetectedItem(
                name=medicine.name,
                count=0,
                confidence=0.0,
                source=SOURCE_REFERENCE,
                appearance=None,
                matched_name=None,
            ))
            continue

        confident = verdict.confidence >= LOW_CONFIDENCE_THRESHOLD
        if not confident:
            low_confidence = True

        if verdict.is_same_drug is None:
            # **说不准**：只提示人工确认，不下「不一致」的结论。
            manual_reasons.append(
                "无法确定参考照片与本次照片是不是同一种药，请人工确认。"
            )
            detected.append(DetectedItem(
                name=medicine.name,
                count=verdict.count,
                confidence=verdict.confidence,
                source=SOURCE_REFERENCE,
                appearance=verdict.appearance,
                matched_name=None,
            ))
            continue

        if verdict.is_same_drug is False:
            if not confident:
                # 置信度不够，连「不是」都不下——只人工确认。
                detected.append(DetectedItem(
                    name=medicine.name,
                    count=verdict.count,
                    confidence=verdict.confidence,
                    source=SOURCE_REFERENCE,
                    appearance=verdict.appearance,
                    matched_name=None,
                ))
                continue
            differences.append(Difference(
                name=medicine.name,
                expected=medicine.count,
                detected=0,
                reason=REASON_MISSING,
            ))
            detected.append(DetectedItem(
                name=medicine.name,
                count=verdict.count,
                confidence=verdict.confidence,
                source=SOURCE_REFERENCE,
                appearance=verdict.appearance,
                matched_name=None,
            ))
            continue

        # is_same_drug 是 True：再比数量。
        if not confident:
            detected.append(DetectedItem(
                name=medicine.name,
                count=verdict.count,
                confidence=verdict.confidence,
                source=SOURCE_REFERENCE,
                appearance=verdict.appearance,
                matched_name=None,
            ))
            continue

        if verdict.count == medicine.count:
            detected.append(DetectedItem(
                name=medicine.name,
                count=verdict.count,
                confidence=verdict.confidence,
                source=SOURCE_REFERENCE,
                appearance=verdict.appearance,
                matched_name=medicine.name,
            ))
        else:
            differences.append(Difference(
                name=medicine.name,
                expected=medicine.count,
                detected=verdict.count,
                reason=REASON_COUNT_MISMATCH,
            ))
            detected.append(DetectedItem(
                name=medicine.name,
                count=verdict.count,
                confidence=verdict.confidence,
                source=SOURCE_REFERENCE,
                appearance=verdict.appearance,
                matched_name=None,
            ))

    if judgement.has_extra_medicine is True:
        differences.append(Difference(
            name=judgement.extra_name or "计划外的药片",
            expected=0,
            detected=1,
            reason=REASON_EXTRA,
        ))
    elif judgement.has_extra_medicine is None:
        # **模型没说**有没有计划外的药。
        #
        # ⚠️ 这**不是**「明确没有」——模型从来没说过没有，它只是没说。
        # 当成「没有」就会凭空造出一个「一致」，那是本项目最要防的假保证。
        # 所以：转人工确认，且**不**下「不一致」的结论（模型没说有，就不能说有）。
        manual_reasons.append(
            "无法确定照片里有没有计划外的药片，请人工确认。"
        )

    needs_manual_confirmation = bool(manual_reasons) or low_confidence
    matched = not differences and not needs_manual_confirmation

    parts: List[str] = []
    if low_confidence:
        parts.append(LOW_CONFIDENCE_MESSAGE)
    parts.extend(manual_reasons)
    parts.extend(_difference_message(difference) for difference in differences)
    if not parts:
        parts.append("检测结果与当前服药计划一致")

    return CompareResult(
        matched=matched,
        detected=tuple(detected),
        differences=tuple(differences),
        result_message="".join(parts),
        needs_manual_confirmation=needs_manual_confirmation,
    )
