"""识别提示词。

提示词把计划里的药名与外观描述当作**参考**给模型，同时写死三条硬要求，
保证模型只吐 JSON、不诊断、不给用药建议。
"""

from ai.schemas import PlanSnapshot


OUTPUT_FORMAT = (
    '{"items":[{"name":"阿司匹林肠溶片","count":1,"confidence":0.95,'
    '"source":"package","appearance":"白色圆形片"}]}'
)


def build_prompt(plan: PlanSnapshot) -> str:
    """生成中文提示词。"""
    lines = [
        "你是一个药片照片识别助手。请识别照片里的药片种类与数量，并严格按照要求只输出 JSON。",
        "",
        "参考的服药计划（只作参考，不确定时不要强行对应）：",
    ]

    if plan.medicines:
        for index, medicine in enumerate(plan.medicines, start=1):
            appearance = medicine.appearance.strip()
            detail = f"外观描述：{appearance}" if appearance else "外观描述：未填写"
            lines.append(
                f"{index}. {medicine.name}（本次需要 {medicine.count} 片，{detail}）"
            )
    else:
        lines.append("（本次没有参考计划）")

    lines += [
        "",
        "硬性要求：",
        '1. 拍到药盒或药板时，读出包装上的中文药名，source 填 "package"；'
        '拍到散装药片时只描述颜色、形状、刻字，source 填 "appearance"，'
        'name 填这段外观描述（例如"白色圆形片"），不要猜药名。',
        '2. 无法可靠识别时，name 填 "unknown"，confidence 填真实的低分，绝不编造药名。',
        "3. 只输出 JSON，不要输出解释、建议或诊断，也不要说该吃什么药。",
        "",
        "输出格式：",
        OUTPUT_FORMAT,
        'source 只能是 "package" 或 "appearance"；appearance 填识别到的外观描述原文，'
        "没有就填空字符串。",
    ]
    return "\n".join(lines)
