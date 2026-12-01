"""两个提示词：识别（建计划时）与判定（核对时）。

提示词写死几条硬要求：只吐 JSON、不诊断、不给用药建议，
以及——**拿不准就给 null，不许硬猜**。
"""


from typing import Optional, Sequence

from ai.schemas import PlanSnapshot


IDENTIFY_OUTPUT_FORMAT = (
    '{"name":"阿司匹林肠溶片","appearance":"白色圆形片，一面刻有字母",'
    '"description":"铝塑板包装，白色圆形片","count":1,"confidence":0.95}'
)

COMPARE_OUTPUT_FORMAT = (
    '{"items":[{"index":0,"is_same_drug":true,"read_name":"阿司匹林肠溶片",'
    '"count":1,"confidence":0.96,"note":"包装与药板一致"}],'
    '"has_extra_medicine":false,"extra_name":""}'
)


def build_identify_prompt() -> str:
    """识别提示词：一张照片 → 药名 + 外观描述 + 片数 + 置信度。"""
    lines = [
        "你是一个药片照片识别助手。请识别照片里的药物，并严格按照要求只输出 JSON。",
        "",
        "硬性要求：",
        "1. 读出包装上印着的中文药名，**原样照抄**，不要改写、不要补充规格或厂家。",
        "2. **照片上确实没有药名时（散装药片、标签看不清），name 留空字符串 \"\"**——"
        "**不要用「白色圆形片」这类描述短语冒充药名**。"
        "空 name 的含义是「没认出药名」，客户端会据此提示用户重拍；"
        "填一个像药名的短语会让客户端误判成「认错了药名」，把路堵死。",
        "3. appearance 填颜色、形状、刻字等外观描述；"
        "description 填一句话的整体描述（包装形态等）。",
        "4. count 填照片里数出的片数。",
        "5. 认不准时 confidence 给真实的低分，绝不编造药名。",
        "6. 只输出 JSON，不要输出解释、建议或诊断，也不要说该吃什么药。",
        "",
        "输出格式：",
        IDENTIFY_OUTPUT_FORMAT,
    ]
    return "\n".join(lines)


def build_compare_prompt(plan: PlanSnapshot,
                         reference_indices: Optional[Sequence[int]] = None) -> str:
    """判定提示词：当前照片 + 各味药的参考照片 → 是不是同一种药。

    **图片顺序必须写清楚**：第一张是本次要吃的药的照片，
    其后是各味药的参考照片。

    [reference_indices] 是**实际会发过去**的参考照片下标（与 plan.medicines 对齐）。
    某一味药没有参考照片时它就不会出现在图片里，这时编号必须按实际发送的来算——
    否则提示词会把第 1 张参考照片说成别的药，模型就会判错药。
    """
    if reference_indices is None:
        indices = list(range(len(plan.medicines)))
    else:
        indices = [index for index in reference_indices
                   if 0 <= index < len(plan.medicines)]

    lines = [
        "你是一个药片照片比对助手。请判断每味药的**参考照片**与**本次照片**里的是不是同一种药，"
        "并严格按照要求只输出 JSON。",
        "",
        "图片顺序（很重要）：",
        "1. 第一张是**本次要吃的药**的照片；",
    ]

    if indices:
        for position, index in enumerate(indices, start=1):
            medicine = plan.medicines[index]
            lines.append(
                f"{position + 1}. 第 {position} 张参考照片对应计划里的"
                f"「{medicine.name}」（下标 {index}，本次需要 {medicine.count} 片）"
            )
    else:
        lines.append("2. （本次没有参考照片）")

    lines += [
        "",
        "硬性要求：",
        "1. **必须从本次照片上读出药名**：对每味药，读出**本次照片（第一张）**上"
        "属于这味药那部分的包装或药板上印着的药名，放进该项的 read_name 字段。"
        "照片上确实没有药名时 read_name 给空字符串 \"\"；模型说不准时给 null。"
        "read_name **只能是照片上实际印着的字**，即使它与计划里的药名不一致也必须照实读；"
        "**绝对不要抄计划里的药名**，不要把提示词中的计划药名当成照片上的读数。",
        "2. **拿不准就给 null，不许硬猜**：null 表示\"说不准\"，"
        "false 表示\"确定不是同一种药\"，两者含义完全不同，不要混用。",
        "3. confidence 给真实置信度：0 到 1 之间；拿不准就给低分。",
        "4. count 填本次照片里这一味药的片数；没找到就填 0。",
        "5. 只输出 JSON，不要输出解释、建议或诊断，也不要说该吃什么药。",
        "6. has_extra_medicine 必须**明确**给 true 或 false：照片里确实有不在任何"
        "参考图里的药才给 true，确认没有就给 false；"
        "拿不准就给 null（null 表示「说不准」，会被转成人工确认，"
        "**不会**被当成「一致」）。",
        "",
        "输出格式：",
        COMPARE_OUTPUT_FORMAT,
        "is_same_drug 只能是 true、false 或 null；index 是该味药在计划里的下标（从 0 开始），"
        "和上面图片说明里的下标一致；has_extra_medicine 只能是 true、false 或 null。",
    ]
    return "\n".join(lines)
