"""AI 模块的纯函数测试：图对图判定、提示词、配置与识别器切换。

不碰网络、不碰数据库，全部离线运行。
"""


import json
import os
import unittest
from unittest.mock import patch
from urllib.error import HTTPError, URLError

import ai.config
from ai.compare import LOW_CONFIDENCE_THRESHOLD, compare
from ai.config import AiConfig, load_config
from ai.errors import AiRequestError, AiResponseError, AiUnavailableError
from ai.mock_recognizer import MockRecognizer
from ai.prompt import build_compare_prompt, build_identify_prompt
from ai.recognizer import UnavailableRecognizer, get_recognizer
from ai.schemas import (
    IdentifiedMedicine,
    MedicineVerdict,
    PlanMedicine,
    PlanSnapshot,
    VerifyJudgement,
)
from ai.vlm_recognizer import (
    VlmRecognizer,
    _image_media_type,
    MAX_RESPONSE_BYTES,
    urllib_transport,
)


LOW_CONFIDENCE_SENTENCE = "存在无法可靠识别的药片，请人工确认。"

# 测试用的假地址与假模型名。example.invalid 是 RFC 2606 的保留域名，
# 永远解析不到——测试不碰网络，用它当地址最安全。
TEST_BASE_URL = "https://example.invalid/v1"
TEST_MODEL = "Test-Model"


def make_config(**overrides):
    """造一份三项齐全的配置；测试要「缺某项」时用 overrides 置空。"""
    values = {
        "base_url": TEST_BASE_URL,
        "api_key": "test-key",
        "model": TEST_MODEL,
    }
    values.update(overrides)
    return AiConfig(**values)


def make_plan(*medicines):
    """造一个只含药物列表的服药计划快照。"""
    return PlanSnapshot(
        title="晚间服药",
        time="20:00",
        medicines=tuple(medicines),
    )


def verdict(index, is_same_drug, count=1, confidence=0.95, note="",
            appearance=None, read_name=None):
    """造一条判定。is_same_drug 是三态：True / False / None（说不准）。"""
    return MedicineVerdict(
        index=index,
        is_same_drug=is_same_drug,
        count=count,
        confidence=confidence,
        note=note,
        appearance=appearance,
        read_name=read_name,
    )


def judgement(*verdicts, references=None, has_extra=False, extra_name=""):
    """造一次判定结果。references 缺省时用全部 verdict 的下标。

    `has_extra` 缺省是 False，意思是「模型**明确说**没有计划外的药」——
    这条用例只关心别的维度。要测「模型**没说**」那条路径，就显式传 None。
    """
    indices = tuple(v.index for v in verdicts) if references is None else tuple(references)
    return VerifyJudgement(
        verdicts=tuple(verdicts),
        reference_indices=indices,
        has_extra_medicine=has_extra,
        extra_name=extra_name,
    )


class CompareTests(unittest.TestCase):
    """图对图核对的规则表，逐条钉住。"""

    def test_全部通过时判一致(self):
        plan = make_plan(
            PlanMedicine("阿司匹林肠溶片", 1),
            PlanMedicine("维生素C片", 2),
        )
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="阿司匹林肠溶片"),
            verdict(1, True, count=2, read_name="维生素C片"),
        ))

        self.assertTrue(result.matched)
        self.assertEqual(result.differences, ())
        self.assertFalse(result.needs_manual_confirmation)
        self.assertEqual(result.result_message, "检测结果与当前服药计划一致")
        self.assertEqual([item.matched_name for item in result.detected],
                         ["阿司匹林肠溶片", "维生素C片"])

    def test_散装药片也能判一致(self):
        """新路线下散装药片**可以**判一致——图对图由模型直接判定身份。

        上一版「散装药片路线永远不判一致」的前提（认不出药名 → 无法认定身份）
        已经不存在了，那套规则整体作废。
        """
        plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1, "白色圆形片"))
        result = compare(plan, judgement(
            verdict(0, True, count=1, note="颜色形状一致",
                    read_name="阿司匹林肠溶片"),
        ))

        self.assertTrue(result.matched)
        self.assertEqual(result.differences, ())
        self.assertEqual(result.detected[0].matched_name, "阿司匹林肠溶片")

    def test_数量不符时给数量不一致(self):
        plan = make_plan(PlanMedicine("A类药物", 2))
        result = compare(plan, judgement(verdict(
            0, True, count=1, read_name="A类药物"
        )))

        self.assertFalse(result.matched)
        self.assertEqual(len(result.differences), 1)
        difference = result.differences[0]
        self.assertEqual(difference.name, "A类药物")
        self.assertEqual(difference.expected, 2)
        self.assertEqual(difference.detected, 1)
        self.assertEqual(difference.reason, "count_mismatch")
        self.assertEqual(result.result_message,
                         "「A类药物」数量与计划不一致，请重新核对。")
        # 没通过就不能填 matched_name——界面靠它画 ✓ 还是 ✗。
        self.assertIsNone(result.detected[0].matched_name)

    def test_不是同一种药时算没拍到(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(verdict(
            0, False, count=0, read_name="A类药物"
        )))

        self.assertFalse(result.matched)
        self.assertEqual(len(result.differences), 1)
        difference = result.differences[0]
        self.assertEqual(difference.name, "A类药物")
        self.assertEqual(difference.expected, 1)
        self.assertEqual(difference.detected, 0)
        self.assertEqual(difference.reason, "missing")
        self.assertIsNone(result.detected[0].matched_name)

    def test_说不准时只提示人工确认(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(verdict(
            0, None, count=0, confidence=0.9, read_name="A类药物"
        )))

        self.assertFalse(result.matched)
        self.assertTrue(result.needs_manual_confirmation)
        # **说不准不是「不一致」**：不进 differences。
        self.assertEqual(result.differences, ())
        self.assertIn("无法确定参考照片与本次照片是不是同一种药，请人工确认。",
                      result.result_message)
        self.assertIsNone(result.detected[0].matched_name)

    def test_置信度不够时不硬判(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(
            verdict(0, True, count=1, confidence=LOW_CONFIDENCE_THRESHOLD - 0.01,
                    read_name="A类药物"),
        ))

        self.assertFalse(result.matched)
        self.assertTrue(result.needs_manual_confirmation)
        self.assertIn(LOW_CONFIDENCE_SENTENCE, result.result_message)
        self.assertEqual(result.differences, ())
        self.assertIsNone(result.detected[0].matched_name)

    def test_低置信度且不是同一种药时也不下不一致的结论(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(
            verdict(0, False, count=0, confidence=0.3, read_name="A类药物"),
        ))

        self.assertFalse(result.matched)
        self.assertTrue(result.needs_manual_confirmation)
        self.assertEqual(result.differences, ())
        self.assertIn(LOW_CONFIDENCE_SENTENCE, result.result_message)

    def test_没有参考照片的药不参与判定(self):
        plan = make_plan(
            PlanMedicine("A类药物", 1),
            PlanMedicine("B类药物", 1),
        )
        # 只有第 0 味有参考照片。
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="A类药物"),
            references=(0,),
        ))

        self.assertFalse(result.matched)
        self.assertTrue(result.needs_manual_confirmation)
        self.assertIn("计划中的「B类药物」没有参考照片，无法核对，请人工确认。",
                      result.result_message)
        self.assertEqual(len(result.detected), 2)
        self.assertEqual(result.detected[1].count, 0)
        self.assertIsNone(result.detected[1].matched_name)

    def test_有参考照片但缺判定时转人工确认(self):
        plan = make_plan(
            PlanMedicine("A类药物", 1),
            PlanMedicine("B类药物", 1),
        )
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="A类药物"),
            references=(0, 1),
        ))

        self.assertFalse(result.matched)
        self.assertTrue(result.needs_manual_confirmation)
        self.assertIn("计划中的「B类药物」缺少本次的判定结果，无法核对，请人工确认。",
                      result.result_message)

    def test_照片里有计划外的药(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="A类药物"),
            has_extra=True,
            extra_name="益生菌",
        ))

        self.assertFalse(result.matched)
        self.assertEqual(len(result.differences), 1)
        difference = result.differences[0]
        self.assertEqual(difference.name, "益生菌")
        self.assertEqual(difference.expected, 0)
        self.assertEqual(difference.detected, 1)
        self.assertEqual(difference.reason, "extra")

    def test_没有计划外的药名时用兜底名字(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="A类药物"),
            has_extra=True,
        ))

        self.assertEqual(result.differences[0].name, "计划外的药片")
        self.assertEqual(result.differences[0].reason, "extra")

    def test_模型没说有没有计划外的药时转人工确认(self):
        """**这个 bug 的钉子**。

        模型没给 `has_extra_medicine`（或给的是认不出的值）时，它**从来没说过**
        「没有多余的药」——它只是没说。
        当成「没有」就会凭空造出一个「一致」，那是本项目最要防的假保证。
        """
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="A类药物"),
            has_extra=None,
        ))

        self.assertFalse(result.matched, "模型没说就不能判一致")
        self.assertTrue(result.needs_manual_confirmation)
        # **不**下「不一致」的结论：模型没说有，就不能说有。
        self.assertEqual(result.differences, ())
        self.assertIn("无法确定照片里有没有计划外的药片，请人工确认。",
                      result.result_message)

    def test_明确没有计划外的药时不算差异(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="A类药物"),
            has_extra=False,
        ))

        self.assertEqual(result.differences, ())
        self.assertFalse(result.needs_manual_confirmation)
        self.assertTrue(result.matched)

    def test_明确有计划外的药时给多余差异(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="A类药物"),
            has_extra=True,
            extra_name="益生菌",
        ))

        self.assertFalse(result.matched)
        self.assertEqual(len(result.differences), 1)
        self.assertEqual(result.differences[0].reason, "extra")
        self.assertEqual(result.differences[0].name, "益生菌")

    def test_药名不一致时整次核对直接失败(self):
        plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1))
        result = compare(plan, judgement(verdict(
            0, True, count=1, read_name="布洛芬缓释胶囊"
        )))

        self.assertFalse(result.matched)
        self.assertFalse(result.needs_manual_confirmation)
        self.assertEqual(result.differences, ())
        self.assertIsNotNone(result.fatal_error)
        self.assertIn("照片上的药名是「布洛芬缓释胶囊」", result.fatal_error)
        self.assertIn("与计划的「阿司匹林肠溶片」不一致", result.fatal_error)
        self.assertEqual(result.result_message, result.fatal_error)

    def test_照片上没有药名时整次核对直接失败(self):
        plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1))
        result = compare(plan, judgement(verdict(
            0, True, count=1, read_name=""
        )))

        self.assertFalse(result.matched)
        self.assertFalse(result.needs_manual_confirmation)
        self.assertEqual(result.differences, ())
        self.assertIsNotNone(result.fatal_error)
        self.assertIn("照片上看不清药名", result.fatal_error)

    def test_模型没说药名时转人工确认(self):
        plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1))
        result = compare(plan, judgement(verdict(
            0, True, count=1, read_name=None
        )))

        self.assertFalse(result.matched)
        self.assertTrue(result.needs_manual_confirmation)
        self.assertIsNone(result.fatal_error)
        self.assertEqual(result.differences, ())
        self.assertIn("请人工确认", result.result_message)

    def test_detected_里是计划里的药名(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        result = compare(plan, judgement(verdict(
            0, True, count=1, read_name="A类药物"
        )))

        self.assertEqual(result.detected[0].name, "A类药物")
        self.assertEqual(result.detected[0].source, "reference")

    def test_没有参考照片的药不被药名硬失败误伤(self):
        """没参考照片的药**压根没有判定**（judge 不返回它的 verdict）。

        它本来就要转人工确认（「没有参考照片，无法核对」），
        药名前提不该把它变成「硬失败」——那两件事的严重程度不一样：
        硬失败说的是「这不是那味药」，而没有参考照片只是「核不了」。
        """
        plan = make_plan(
            PlanMedicine("阿司匹林肠溶片", 1),
            PlanMedicine("维生素C片", 2),
        )
        # 只有第 0 味有参考照片（第 1 味没有）。
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="阿司匹林肠溶片"),
            references=(0,),
        ))

        self.assertIsNone(result.fatal_error, "没有参考照片不该变成硬失败")
        self.assertTrue("没参考照片那味该转人工确认", result.needs_manual_confirmation)
        self.assertIn("没有参考照片", result.result_message)

    def test_模型多返回无参考照片的下标时也不判硬失败(self):
        """模型要是多返回了一个**没有参考照片**的下标 ——

        那一味药本来就该「没有参考照片，无法核对，请人工确认」。
        拿它去判「药名硬不符」是把「核不了」说成了「不是这味药」，
        两件事的严重程度不一样。
        """
        plan = make_plan(
            PlanMedicine("阿司匹林肠溶片", 1),
            PlanMedicine("维生素C片", 2),
        )
        # 第 1 味**没有**参考照片（references 里只有 0），
        # 但模型却返回了它的判定，而且药名还对不上。
        result = compare(plan, judgement(
            verdict(0, True, count=1, read_name="阿司匹林肠溶片"),
            verdict(1, True, count=2, read_name="完全不同的药名"),
            references=(0,),
        ))

        self.assertIsNone(
            result.fatal_error,
            "没有参考照片的药不该被判成药名硬不符",
        )
        self.assertTrue(result.needs_manual_confirmation)
        self.assertIn("没有参考照片", result.result_message)


class PromptTests(unittest.TestCase):
    def test_判定提示词写清了图片顺序(self):
        prompt = build_compare_prompt(make_plan(
            PlanMedicine("A类药物", 1),
            PlanMedicine("B类药物", 2),
        ))

        self.assertIn("第一张是**本次要吃的药**的照片", prompt)
        self.assertIn("A类药物", prompt)
        self.assertIn("B类药物", prompt)
        # 参考图的编号必须和图片顺序对得上。
        self.assertIn("第 1 张参考照片", prompt)
        self.assertIn("第 2 张参考照片", prompt)
        self.assertIn("null", prompt)
        self.assertIn("is_same_drug", prompt)
        self.assertIn("read_name", prompt)
        self.assertIn("不要抄计划里的药名", prompt)
        self.assertIn("照片上实际印着的字", prompt)

    def test_识别提示词要求只输出json(self):
        prompt = build_identify_prompt()

        self.assertIn("只输出 JSON", prompt)
        self.assertIn("appearance", prompt)
        self.assertIn("description", prompt)
        self.assertIn("count", prompt)
        self.assertIn("confidence", prompt)

    def test_识别提示词要求读不出药名时留空(self):
        """**不许用描述短语冒充药名**。

        新语义下「没认出药名」= `name` 是空串，客户端据此提示重拍。
        要是模型填了「白色圆形片」这种描述短语，客户端会把它当成
        「读到了一个叫白色圆形片的药」，跟用户手输的药名一比
        就报「不一致」——把「没认出来」说成了「认错了」，路就堵死了。
        """
        prompt = build_identify_prompt()

        self.assertIn("name 留空字符串", prompt)
        self.assertIn("不要用", prompt)
        self.assertIn("白色圆形片", prompt)

    def test_缺参考照片时编号按实际发送的算(self):
        """第 0 味药没有参考照片时，第 1 张参考照片其实是第 1 味药的。

        编号说错，模型就会把 A 类药的参考图当成 B 类药的——判错药。
        """
        prompt = build_compare_prompt(
            make_plan(
                PlanMedicine("A类药物", 1),
                PlanMedicine("B类药物", 2),
            ),
            reference_indices=[1],
        )

        self.assertIn("第 1 张参考照片对应计划里的「B类药物」（下标 1", prompt)
        self.assertNotIn("A类药物", prompt)


class ConfigTests(unittest.TestCase):
    def test_没有环境变量时没有任何默认值(self):
        """地址、密钥、模型名三者都没配时，全是空串——仓库里不留默认值。"""
        config = load_config({})
        self.assertEqual(config.base_url, "")
        self.assertEqual(config.model, "")
        self.assertEqual(config.api_key, "")
        self.assertEqual(config.mock_mode, "")
        self.assertEqual(config.timeout_seconds, 45)
        self.assertFalse(config.configured)

    def test_仓库里没有默认地址与默认模型(self):
        """钉住兜底默认值已被删掉——防止有人再把厂商地址加回来。"""
        self.assertFalse(hasattr(ai.config, "DEFAULT_BASE_URL"))
        self.assertFalse(hasattr(ai.config, "DEFAULT_MODEL"))

    def test_environment_is_read(self):
        config = load_config({
            "SMA_AI_BASE_URL": TEST_BASE_URL,
            "SMA_AI_API_KEY": "key-from-env",
            "SMA_AI_MODEL": "Some-Model",
            "SMA_AI_TIMEOUT_SECONDS": "12",
            "SMA_AI_MOCK": "echo",
        })
        self.assertEqual(config.base_url, TEST_BASE_URL)
        self.assertEqual(config.api_key, "key-from-env")
        self.assertEqual(config.model, "Some-Model")
        self.assertEqual(config.timeout_seconds, 12)
        self.assertEqual(config.mock_mode, "echo")
        self.assertTrue(config.configured)

    def test_invalid_timeout_falls_back_to_default(self):
        config = load_config({"SMA_AI_TIMEOUT_SECONDS": "not-a-number"})
        self.assertEqual(config.timeout_seconds, 45)

    def test_负数超时退回默认值(self):
        """负数不是「超时短一点」，是配错了——不能拿它去调 urlopen。"""
        config = load_config({"SMA_AI_TIMEOUT_SECONDS": "-5"})
        self.assertEqual(config.timeout_seconds, 45)

    def test_零超时退回默认值(self):
        """0 秒 = 立刻超时 = 每次请求都失败。配它的人大概想的是「不超时」。"""
        config = load_config({"SMA_AI_TIMEOUT_SECONDS": "0"})
        self.assertEqual(config.timeout_seconds, 45)

    def test_nan超时退回默认值(self):
        """float("nan") 能解析成功，但拿它比大小永远为假 → 超时判断形同虚设。"""
        config = load_config({"SMA_AI_TIMEOUT_SECONDS": "nan"})
        self.assertEqual(config.timeout_seconds, 45)

    def test_inf超时退回默认值(self):
        """无限大的超时 = 永远等下去，老人那一顿就永远等不到结果。"""
        config = load_config({"SMA_AI_TIMEOUT_SECONDS": "inf"})
        self.assertEqual(config.timeout_seconds, 45)

    def test_缺地址时算未配置(self):
        config = load_config({"SMA_AI_API_KEY": "k", "SMA_AI_MODEL": "m"})
        self.assertFalse(config.configured)

    def test_缺密钥时算未配置(self):
        config = load_config({"SMA_AI_BASE_URL": TEST_BASE_URL, "SMA_AI_MODEL": "m"})
        self.assertFalse(config.configured)

    def test_缺模型名时算未配置(self):
        config = load_config({"SMA_AI_BASE_URL": TEST_BASE_URL, "SMA_AI_API_KEY": "k"})
        self.assertFalse(config.configured)

    def test_只配一个变量也算未配置(self):
        cases = {
            "只有地址": {"SMA_AI_BASE_URL": TEST_BASE_URL},
            "只有密钥": {"SMA_AI_API_KEY": "k"},
            "只有模型名": {"SMA_AI_MODEL": "m"},
        }
        for label, env in cases.items():
            with self.subTest(label):
                self.assertFalse(load_config(env).configured)

    def test_空白值按没配算(self):
        """纯空白的值 strip 后是空串，等同于没配。"""
        config = load_config({
            "SMA_AI_BASE_URL": "   ",
            "SMA_AI_API_KEY": "k",
            "SMA_AI_MODEL": "m",
        })
        self.assertEqual(config.base_url, "")
        self.assertFalse(config.configured)


class RecognizerFactoryTests(unittest.TestCase):
    def test_mock_mode_wins(self):
        """mock 优先于「三者齐不齐全」——它是测试专用的开关。"""
        with patch.dict(os.environ, {"SMA_AI_MOCK": "echo", "SMA_AI_API_KEY": "x"}):
            self.assertIsInstance(get_recognizer(), MockRecognizer)

    def test_三者齐全才用真实识别器(self):
        with patch.dict(os.environ, {
            "SMA_AI_MOCK": "",
            "SMA_AI_BASE_URL": TEST_BASE_URL,
            "SMA_AI_API_KEY": "not-a-real-key",
            "SMA_AI_MODEL": TEST_MODEL,
        }):
            recognizer = get_recognizer()
        self.assertIsInstance(recognizer, VlmRecognizer)

    def test_without_key_recognizer_is_unavailable(self):
        with patch.dict(os.environ, {"SMA_AI_MOCK": "", "SMA_AI_API_KEY": ""}):
            recognizer = get_recognizer()
        self.assertIsInstance(recognizer, UnavailableRecognizer)
        with self.assertRaises(AiUnavailableError):
            recognizer.identify(b"photo")
        with self.assertRaises(AiUnavailableError):
            recognizer.judge(b"photo", [], make_plan(PlanMedicine("A类药物", 1)))

    def test_只配密钥时不可用(self):
        """配了密钥却不配地址/模型名 → 未配置。

        旧版本会静默打到厂商的默认地址；现在一律当未配置。
        """
        with patch.dict(os.environ, {
            "SMA_AI_MOCK": "",
            "SMA_AI_BASE_URL": "",
            "SMA_AI_API_KEY": "k",
            "SMA_AI_MODEL": "",
        }):
            recognizer = get_recognizer()
        self.assertIsInstance(recognizer, UnavailableRecognizer)

    def test_真实实现配置不齐时直接报错(self):
        """三种缺项都要直接报错——**绝不能退化成 mock**。"""
        cases = {
            "缺地址": AiConfig(api_key="k", model=TEST_MODEL),
            "缺密钥": AiConfig(base_url=TEST_BASE_URL, model=TEST_MODEL),
            "缺模型名": AiConfig(base_url=TEST_BASE_URL, api_key="k"),
        }
        for label, config in cases.items():
            with self.subTest(label):
                with self.assertRaises(AiUnavailableError):
                    VlmRecognizer(config)


class MockRecognizerTests(unittest.TestCase):
    def setUp(self):
        self.plan = make_plan(
            PlanMedicine("A类药物", 1),
            PlanMedicine("B类药物", 2),
        )

    def test_echo_judge_marks_everything_same(self):
        result = MockRecognizer("echo").judge(
            b"photo", [(0, b"a"), (1, b"b")], self.plan
        )

        self.assertEqual(result.reference_indices, (0, 1))
        self.assertEqual([v.is_same_drug for v in result.verdicts], [True, True])
        self.assertEqual([v.count for v in result.verdicts], [1, 2])

    def test_short_mode_drops_last_verdict(self):
        result = MockRecognizer("short").judge(
            b"photo", [(0, b"a"), (1, b"b")], self.plan
        )

        self.assertEqual(len(result.verdicts), 1)
        self.assertEqual(result.reference_indices, (0, 1))

    def test_unknown_mode_is_unsure(self):
        result = MockRecognizer("unknown").judge(
            b"photo", [(0, b"a")], self.plan
        )

        self.assertEqual([v.is_same_drug for v in result.verdicts], [None])
        self.assertLess(result.verdicts[0].confidence, LOW_CONFIDENCE_THRESHOLD)
        # ⚠️ has_extra_medicine 也是三态：unknown 模式给的是 **None**（说不准），
        # 不是 False（明确没有）——否则又是凭空造出来的「一致」。
        self.assertIsNone(result.has_extra_medicine)

    def test_extra_mode_reports_extra_medicine(self):
        """extra 模式：明确说照片里有计划外的药。"""
        result = MockRecognizer("extra").judge(
            b"photo", [(0, b"a"), (1, b"b")], self.plan
        )

        self.assertIs(result.has_extra_medicine, True)
        self.assertEqual(result.extra_name, "维生素C片")
        # 其余判定照旧是「同一种药且数量照计划」。
        self.assertEqual([v.is_same_drug for v in result.verdicts], [True, True])

    def test_echo_mode_says_there_is_no_extra_medicine(self):
        """echo 模式**明确**没有计划外的药（False，不是 None）。"""
        result = MockRecognizer("echo").judge(
            b"photo", [(0, b"a")], self.plan
        )

        self.assertIs(result.has_extra_medicine, False)

    def test_unknown_mode_read_name_is_unsure(self):
        result = MockRecognizer("unknown").judge(
            b"photo", [(0, b"a")], self.plan
        )

        self.assertIsNone(result.verdicts[0].read_name)

    def test_wrongname_mode_reads_a_different_name(self):
        result = MockRecognizer("wrongname").judge(
            b"photo", [(0, b"a")], self.plan
        )

        verdict = result.verdicts[0]
        self.assertTrue(verdict.is_same_drug)
        self.assertGreaterEqual(verdict.confidence, LOW_CONFIDENCE_THRESHOLD)
        self.assertNotEqual(verdict.read_name, self.plan.medicines[0].name)

    def test_echo_mode_reads_the_plan_name(self):
        result = MockRecognizer("echo").judge(
            b"photo", [(0, b"a"), (1, b"b")], self.plan
        )

        self.assertEqual(
            [v.read_name for v in result.verdicts],
            ["A类药物", "B类药物"],
        )

    def test_unknown_identify_name_is_empty(self):
        identified = MockRecognizer("unknown").identify(b"photo")

        self.assertEqual(identified.name, "")

    def test_identify_returns_something_editable(self):
        identified = MockRecognizer("echo").identify(b"photo")

        self.assertEqual(identified.name, "阿司匹林肠溶片")
        self.assertTrue(identified.appearance)
        self.assertGreater(identified.confidence, 0.5)

    def test_empty_image_is_rejected(self):
        with self.assertRaises(AiRequestError):
            MockRecognizer("echo").identify(b"")
        with self.assertRaises(AiRequestError):
            MockRecognizer("echo").judge(b"", [(0, b"a")], self.plan)


class VlmRecognizerTests(unittest.TestCase):
    def setUp(self):
        self.plan = make_plan(
            PlanMedicine("A类药物", 1),
            PlanMedicine("B类药物", 2),
        )
        self.requests = []

    def transport(self, payload):
        """假传输层：记录请求并返回指定内容。"""
        def send(url, headers, body, timeout):
            self.requests.append((url, headers, body, timeout))
            return json.dumps(payload).encode("utf-8")
        return send

    def test_识别请求的形状与解析(self):
        transport = self.transport({
            "output_text": json.dumps({
                "name": "阿司匹林肠溶片",
                "appearance": "白色圆形片",
                "description": "铝塑板包装",
                "count": 2,
                "confidence": "0.96",
            }, ensure_ascii=False),
        })
        recognizer = VlmRecognizer(make_config(), transport)

        result = recognizer.identify(b"photo")

        url, headers, body, timeout = self.requests[0]
        self.assertEqual(url, TEST_BASE_URL + "/responses")
        self.assertEqual(headers["Authorization"], "Bearer test-key")
        payload = json.loads(body.decode("utf-8"))
        self.assertEqual(payload["model"], TEST_MODEL)
        # reasoning.effort 必须锁 low。
        self.assertEqual(payload["reasoning"], {"effort": "low"})
        content = payload["input"][0]["content"]
        self.assertEqual(content[0]["type"], "input_text")
        self.assertEqual(content[1]["type"], "input_image")

        self.assertEqual(result.name, "阿司匹林肠溶片")
        self.assertEqual(result.appearance, "白色圆形片")
        self.assertEqual(result.description, "铝塑板包装")
        self.assertEqual(result.count, 2)
        # 字符串形式的置信度也要认。
        self.assertAlmostEqual(result.confidence, 0.96)

    def test_判定请求一次带上全部图片(self):
        transport = self.transport({
            "output_text": json.dumps({
                "items": [
                    {"index": 0, "is_same_drug": True, "count": 1, "confidence": 0.96},
                    {"index": 1, "is_same_drug": None, "count": 0, "confidence": 0.5},
                ],
                "has_extra_medicine": False,
                "extra_name": "",
            }, ensure_ascii=False),
        })
        recognizer = VlmRecognizer(make_config(), transport)

        result = recognizer.judge(
            b"current", [(0, b"ref0"), (1, b"ref1")], self.plan
        )

        # **一次调用**：当前照片 + 两张参考照片 = 三张图。
        payload = json.loads(self.requests[0][2].decode("utf-8"))
        content = payload["input"][0]["content"]
        images = [part for part in content if part["type"] == "input_image"]
        self.assertEqual(len(images), 3)

        self.assertEqual(result.reference_indices, (0, 1))
        self.assertEqual(len(result.verdicts), 2)
        self.assertIs(result.verdicts[0].is_same_drug, True)
        # **null 必须保留成 None**，不能当成 False。
        self.assertIsNone(result.verdicts[1].is_same_drug)

    def test_判定结果保留药名三态(self):
        transport = self.transport({
            "output_text": json.dumps({
                "items": [
                    {"index": 0, "is_same_drug": True, "read_name": "阿司匹林肠溶片",
                     "count": 1, "confidence": 0.96},
                    {"index": 1, "is_same_drug": True, "read_name": "",
                     "count": 1, "confidence": 0.96},
                    {"index": 2, "is_same_drug": True, "read_name": None,
                     "count": 1, "confidence": 0.96},
                ],
            }, ensure_ascii=False),
        })
        recognizer = VlmRecognizer(make_config(), transport)

        result = recognizer.judge(
            b"current", [(0, b"ref0"), (1, b"ref1"), (2, b"ref2")], self.plan
        )

        self.assertEqual(result.verdicts[0].read_name, "阿司匹林肠溶片")
        self.assertEqual(result.verdicts[1].read_name, "")
        self.assertIsNone(result.verdicts[2].read_name)

    def test_代码围栏被剥掉(self):
        fenced = (
            "```json\n"
            "{\"items\": [{\"index\": 0, \"is_same_drug\": true, \"count\": 1, "
            "\"confidence\": 0.9}]}\n"
            "```"
        )
        transport = self.transport({"output_text": fenced})
        recognizer = VlmRecognizer(make_config(), transport)

        result = recognizer.judge(b"current", [(0, b"ref0")], self.plan)

        self.assertEqual(len(result.verdicts), 1)
        self.assertIs(result.verdicts[0].is_same_drug, True)

    def test_缺字段当零分(self):
        transport = self.transport({
            "output_text": json.dumps({"items": [{"index": 0}]}, ensure_ascii=False),
        })
        recognizer = VlmRecognizer(make_config(), transport)

        result = recognizer.judge(b"current", [(0, b"ref0")], self.plan)

        self.assertEqual(result.verdicts[0].confidence, 0.0)
        # 缺 is_same_drug → 说不准（None），不是 False。
        self.assertIsNone(result.verdicts[0].is_same_drug)

    def test_模型没给有没有计划外的药时是说不准(self):
        """**这个 bug 的钉子**（解析侧）。

        模型**漏掉** `has_extra_medicine` 字段时，解析结果必须是 None（说不准），
        **不能**是 False（明确没有）——后者会凭空造出一个「一致」。
        """
        transport = self.transport({
            "output_text": json.dumps({
                "items": [
                    {"index": 0, "is_same_drug": True, "count": 1, "confidence": 0.96},
                ],
                # **故意不给** has_extra_medicine。
            }, ensure_ascii=False),
        })
        recognizer = VlmRecognizer(make_config(), transport)

        result = recognizer.judge(b"current", [(0, b"ref0")], self.plan)

        self.assertIsNone(result.has_extra_medicine)

    def test_有没有计划外的药只认明确的值(self):
        """只认明确的 true/false；「maybe」这类认不出的、以及数字，一律当 None。

        ⚠️ 数字不算 bool：模型返回 1 说明它没按格式来，
        不该由我们替它猜成 True——猜错了就是一句假保证。
        """
        def parse(value_marker):
            payload = {
                "items": [
                    {"index": 0, "is_same_drug": True, "count": 1, "confidence": 0.96},
                ],
                "has_extra_medicine": value_marker,
            }
            transport = self.transport({
                "output_text": json.dumps(payload, ensure_ascii=False),
            })
            recognizer = VlmRecognizer(make_config(), transport)
            return recognizer.judge(b"current", [(0, b"ref0")], self.plan)

        self.assertIs(parse(True).has_extra_medicine, True)
        self.assertIs(parse(False).has_extra_medicine, False)
        # 字符串形式也认。
        self.assertIs(parse("true").has_extra_medicine, True)
        self.assertIs(parse("false").has_extra_medicine, False)
        # 认不出 → None。
        self.assertIsNone(parse("maybe").has_extra_medicine)
        self.assertIsNone(parse("").has_extra_medicine)
        # 数字不算 bool。
        self.assertIsNone(parse(1).has_extra_medicine)
        self.assertIsNone(parse(0).has_extra_medicine)

    def test_解析失败抛异常(self):
        recognizer = VlmRecognizer(make_config(),
                                   self.transport({"output_text": "不是 JSON"}))
        with self.assertRaises(AiResponseError):
            recognizer.judge(b"current", [(0, b"ref0")], self.plan)

    def test_缺输出抛异常(self):
        recognizer = VlmRecognizer(make_config(),
                                   self.transport({"nothing": "here"}))
        with self.assertRaises(AiResponseError):
            recognizer.identify(b"photo")

    def test_图片类型按魔数判断(self):
        """data URI 里的类型必须是真的——写死 JPEG 会让模型按 JPEG 去解 PNG。"""
        self.assertEqual("image/jpeg", _image_media_type(b"\xff\xd8\xff\xe0photo"))
        self.assertEqual("image/png", _image_media_type(b"\x89PNG\r\n\x1a\nphoto"))
        self.assertEqual("image/gif", _image_media_type(b"GIF89aphoto"))
        self.assertEqual("image/webp", _image_media_type(b"RIFF\x00\x00\x00\x00WEBPVP8 "))
        # 认不出来就当 JPEG（客户端压缩出来的就是 JPEG）
        self.assertEqual("image/jpeg", _image_media_type(b"not-an-image"))

    def test_空图片被拒(self):
        recognizer = VlmRecognizer(make_config(),
                                   self.transport({"output_text": "{}"}))
        with self.assertRaises(AiRequestError):
            recognizer.identify(b"")
        with self.assertRaises(AiRequestError):
            recognizer.judge(b"", [(0, b"ref0")], self.plan)

    def test_超时真的传给了传输层(self):
        """SMA_AI_TIMEOUT_SECONDS 必须真的到达 urlopen。

        以前只是把 timeout 取出来，没断言它等于什么——
        配置写错了也没人知道。
        """
        transport = self.transport({"output_text": "{}"})
        recognizer = VlmRecognizer(
            make_config(timeout_seconds=12.5), transport
        )

        recognizer.identify(b"photo")

        self.assertEqual(self.requests[0][3], 12.5)

    def test_环境变量里的超时会传到传输层(self):
        with patch.dict(os.environ, {
            "SMA_AI_BASE_URL": TEST_BASE_URL,
            "SMA_AI_API_KEY": "test-key",
            "SMA_AI_MODEL": TEST_MODEL,
            "SMA_AI_MOCK": "",
            "SMA_AI_TIMEOUT_SECONDS": "9",
        }):
            config = load_config()
        transport = self.transport({"output_text": "{}"})
        recognizer = VlmRecognizer(config, transport)

        recognizer.identify(b"photo")

        self.assertEqual(self.requests[0][3], 9)

    def test_传输层遇到HTTP错误时抛AiRequestError(self):
        """真实传输层的错误路径此前**一次都没跑过**——全都注入了假 transport。

        只报状态码，**不报响应体**：响应体里可能有识别结果（健康数据）。
        """
        error = HTTPError(
            TEST_BASE_URL + "/responses", 503, "Service Unavailable",
            {}, None,
        )
        with patch("ai.vlm_recognizer.urlopen", side_effect=error):
            with self.assertRaises(AiRequestError) as caught:
                urllib_transport("https://example.invalid/v1", {}, b"body", 5.0)
        self.assertIn("503", str(caught.exception))
        self.assertNotIn("Service Unavailable", str(caught.exception))

    def test_传输层连不上时抛AiRequestError(self):
        with patch("ai.vlm_recognizer.urlopen", side_effect=URLError("no route")):
            with self.assertRaises(AiRequestError):
                urllib_transport("https://example.invalid/v1", {}, b"body", 5.0)

    def test_响应体超过上限时拒掉(self):
        """超大响应要被拒——不然一个异常服务能回几百 MB，
        `read()` 整个读进内存 → 手机被 OOM 杀掉（老人只看到「App 闪退」）。"""
        oversized = b"x" * (MAX_RESPONSE_BYTES + 1)

        class _FakeResponse:
            def __init__(self, payload):
                self._payload = payload

            def read(self, size=-1):
                # 模拟 urlopen 的 read(size)：只给 size 那么多。
                return self._payload[:size] if size >= 0 else self._payload

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

        with patch(
            "ai.vlm_recognizer.urlopen",
            return_value=_FakeResponse(oversized),
        ):
            with self.assertRaises(AiResponseError):
                urllib_transport(TEST_BASE_URL, {}, b"body", 5.0)

    def test_正常大小的响应照常返回(self):
        class _FakeResponse:
            def __init__(self, payload):
                self._payload = payload

            def read(self, size=-1):
                return self._payload[:size] if size >= 0 else self._payload

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

        with patch(
            "ai.vlm_recognizer.urlopen",
            return_value=_FakeResponse(b'{"ok":true}'),
        ):
            payload = urllib_transport(TEST_BASE_URL, {}, b"body", 5.0)

        self.assertEqual(b'{"ok":true}', payload)

    def test_传输层的错误消息里没有key(self):
        """异常消息会一路带到日志与接口回显里——不许带 key。"""
        error = HTTPError(
            TEST_BASE_URL + "/responses", 401, "Unauthorized",
            {}, None,
        )
        with patch("ai.vlm_recognizer.urlopen", side_effect=error):
            with self.assertRaises(AiRequestError) as caught:
                urllib_transport(
                    "https://example.invalid/v1",
                    {"Authorization": "Bearer secret-key"},
                    b"body", 5.0,
                )
        self.assertNotIn("secret-key", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
