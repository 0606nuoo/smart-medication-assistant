"""AI 模块的纯函数测试：比对算法、提示词、配置与识别器切换。

这里不碰网络、不碰数据库，全部离线运行。
"""

import json
import os
import unittest
from unittest.mock import patch

from ai.compare import (
    APPEARANCE_MATCH_THRESHOLD,
    LOW_CONFIDENCE_THRESHOLD,
    NAME_RELATION_IDENTICAL,
    NAME_RELATION_RELATED,
    NAME_RELATION_UNRELATED,
    compare,
    establishes_identity,
    name_match_score,
    name_relation,
    normalize_appearance,
    normalize_name,
)
from ai.config import AiConfig, load_config
from ai.errors import AiRequestError, AiResponseError, AiUnavailableError
from ai.mock_recognizer import MockRecognizer
from ai.prompt import build_prompt
from ai.recognizer import UnavailableRecognizer, get_recognizer
from ai.schemas import DetectedItem, PlanMedicine, PlanSnapshot, RecognitionResult
from ai.vlm_recognizer import VlmRecognizer


LOW_CONFIDENCE_SENTENCE = "存在无法可靠识别的药片，请人工确认。"


def make_plan(*medicines):
    """造一个只含药物列表的服药计划快照。"""
    return PlanSnapshot(
        title="晚间服药",
        time="20:00",
        medicines=tuple(medicines),
    )


class CompareTests(unittest.TestCase):
    def test_matching_plan_is_consistent(self):
        plan = make_plan(
            PlanMedicine("阿司匹林肠溶片", 1),
            PlanMedicine("维生素C片", 2),
        )
        recognized = RecognitionResult(items=(
            DetectedItem(name="阿司匹林肠溶片", count=1, confidence=0.96,
                         source="package"),
            DetectedItem(name="维生素C片", count=2, confidence=0.93, source="package"),
        ))

        outcome = compare(plan, recognized)

        self.assertTrue(outcome.matched)
        self.assertEqual(outcome.differences, ())
        self.assertFalse(outcome.needs_manual_confirmation)
        self.assertEqual(outcome.result_message, "检测结果与当前服药计划一致")
        self.assertEqual([item.matched_name for item in outcome.detected],
                         ["阿司匹林肠溶片", "维生素C片"])

    def test_count_mismatch_is_reported(self):
        plan = make_plan(PlanMedicine("A类药物", 2))
        recognized = RecognitionResult(items=(
            DetectedItem(name="A类药物", count=1, confidence=0.91, source="package"),
        ))

        outcome = compare(plan, recognized)

        self.assertFalse(outcome.matched)
        self.assertEqual(len(outcome.differences), 1)
        difference = outcome.differences[0]
        self.assertEqual(difference.name, "A类药物")
        self.assertEqual(difference.expected, 2)
        self.assertEqual(difference.detected, 1)
        self.assertEqual(difference.reason, "count_mismatch")
        self.assertEqual(outcome.result_message,
                         "A类药物数量与计划不一致，请重新核对")

    def test_plan_medicine_not_photographed_is_missing(self):
        plan = make_plan(
            PlanMedicine("A类药物", 1),
            PlanMedicine("B类药物", 2),
        )
        recognized = RecognitionResult(items=(
            DetectedItem(name="A类药物", count=1, confidence=0.9, source="package"),
        ))

        outcome = compare(plan, recognized)

        self.assertFalse(outcome.matched)
        self.assertEqual(len(outcome.differences), 1)
        difference = outcome.differences[0]
        self.assertEqual(difference.name, "B类药物")
        self.assertEqual(difference.expected, 2)
        self.assertEqual(difference.detected, 0)
        self.assertEqual(difference.reason, "missing")

    def test_detected_medicine_outside_plan_is_extra(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        recognized = RecognitionResult(items=(
            DetectedItem(name="A类药物", count=1, confidence=0.9, source="package"),
            DetectedItem(name="C类药物", count=1, confidence=0.8, source="package"),
        ))

        outcome = compare(plan, recognized)

        self.assertFalse(outcome.matched)
        self.assertEqual(len(outcome.differences), 1)
        difference = outcome.differences[0]
        self.assertEqual(difference.name, "C类药物")
        self.assertEqual(difference.expected, 0)
        self.assertEqual(difference.detected, 1)
        self.assertEqual(difference.reason, "extra")

    def test_low_confidence_item_never_matches(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        recognized = RecognitionResult(items=(
            DetectedItem(name="unknown", count=1, confidence=0.4),
        ))

        outcome = compare(plan, recognized)

        self.assertFalse(outcome.matched)
        self.assertTrue(outcome.needs_manual_confirmation)
        self.assertIn(LOW_CONFIDENCE_SENTENCE, outcome.result_message)
        # 认不出的项不进差异：不能把「认不出」说成「没拍到」。
        self.assertEqual(outcome.differences, ())

    def test_confidence_below_threshold_is_low_confidence(self):
        plan = make_plan(PlanMedicine("A类药物", 1))
        recognized = RecognitionResult(items=(
            DetectedItem(name="A类药物", count=1,
                         confidence=LOW_CONFIDENCE_THRESHOLD - 0.01,
                         source="package"),
        ))

        outcome = compare(plan, recognized)

        self.assertFalse(outcome.matched)
        self.assertTrue(outcome.needs_manual_confirmation)
        self.assertIn(LOW_CONFIDENCE_SENTENCE, outcome.result_message)

    def test_scattered_pill_matches_by_appearance(self):
        """散装药片：外观与数量对得上，但**认不出药名**，不能判「一致」。

        外观再像也不能证明它就是这味药（白片长得都差不多），
        判成一致就是给老人一个假保证。所以配对照旧（好去比数量），
        但一定要人工确认。
        """
        plan = make_plan(
            PlanMedicine("阿司匹林肠溶片", 1, "白色圆形片，一面刻有字母"),
        )
        recognized = RecognitionResult(items=(
            DetectedItem(name="白色圆形片", count=1, confidence=0.88,
                         source="appearance", appearance="白色圆形片"),
        ))

        outcome = compare(plan, recognized)

        # 配上了：能指出这是计划里的哪一味药。
        self.assertEqual(outcome.detected[0].matched_name, "阿司匹林肠溶片")
        # 数量一致 → 没有差异。
        self.assertEqual(outcome.differences, ())
        # 但身份没认定 → 不能说一致，必须人工确认。
        self.assertFalse(outcome.matched)
        self.assertTrue(outcome.needs_manual_confirmation)
        self.assertIn("认不出药名", outcome.result_message)
        self.assertIn("请人工确认", outcome.result_message)

    def test_package_route_with_exact_name_can_match(self):
        """药盒路线：读到药名且完全一致 → 这才认得出身份，可以判一致。"""
        plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1))
        recognized = RecognitionResult(items=(
            DetectedItem(name="阿司匹林肠溶片", count=1, confidence=0.96,
                         source="package"),
        ))

        outcome = compare(plan, recognized)

        self.assertTrue(outcome.matched)
        self.assertFalse(outcome.needs_manual_confirmation)
        self.assertEqual(outcome.differences, ())
        self.assertEqual(outcome.result_message, "检测结果与当前服药计划一致")

    def test_missing_appearance_is_not_guessed(self):
        plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1, ""))
        recognized = RecognitionResult(items=(
            DetectedItem(name="白色圆形片", count=1, confidence=0.88,
                         source="appearance", appearance="白色圆形片"),
        ))

        outcome = compare(plan, recognized)

        self.assertFalse(outcome.matched)
        self.assertTrue(outcome.needs_manual_confirmation)
        self.assertIn("没有填写外观描述", outcome.result_message)
        # 没填外观描述就不伪造差异。
        self.assertEqual(outcome.differences, ())

    def test_empty_recognition_asks_for_new_photo(self):
        plan = make_plan(PlanMedicine("A类药物", 1))

        outcome = compare(plan, RecognitionResult(items=()))

        self.assertFalse(outcome.matched)
        self.assertIn("请重新拍照", outcome.result_message)
        self.assertEqual(len(outcome.differences), 1)
        self.assertEqual(outcome.differences[0].reason, "missing")
        self.assertEqual(outcome.differences[0].detected, 0)

    def test_normalization_ignores_spaces_and_case(self):
        self.assertEqual(normalize_name("  Aspirin   肠溶片 "), "aspirin肠溶片")
        self.assertEqual(normalize_name("维生素Ｃ片"), "维生素c片")
        self.assertEqual(normalize_appearance("白色圆形片， 一面刻有字母"),
                         "白色圆形片一面刻有字母")

        plan = make_plan(PlanMedicine("Aspirin 肠溶片", 1))
        recognized = RecognitionResult(items=(
            DetectedItem(name="aspirin肠溶片", count=1, confidence=0.9,
                         source="package"),
        ))
        outcome = compare(plan, recognized)
        self.assertTrue(outcome.matched)
        self.assertEqual(name_match_score("Aspirin 肠溶片", "aspirin肠溶片"), 1.0)

    def test_partial_name_is_contained_match(self):
        """药名只是包含关系（阿司匹林 ⊂ 阿司匹林肠溶片）→ 不能认定身份。

        这两个是**不同的产品**（肠溶、缓释、规格都可能不同），
        拿子串包含当身份依据，等于告诉老人「这就是你要吃的药」——
        假保证比多一句确认危险得多。所以：配对照旧（好去比数量），
        但必须人工确认。
        """
        plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1))
        recognized = RecognitionResult(items=(
            DetectedItem(name="阿司匹林", count=1, confidence=0.9, source="package"),
        ))
        outcome = compare(plan, recognized)
        # 配上了，能指出对应计划里的哪一味。
        self.assertEqual(outcome.detected[0].matched_name, "阿司匹林肠溶片")
        # 数量一致 → 没有差异。
        self.assertEqual(outcome.differences, ())
        # 但身份没认定 → 不能判一致。
        self.assertFalse(outcome.matched)
        self.assertTrue(outcome.needs_manual_confirmation)
        self.assertIn("剂型或规格可能不同", outcome.result_message)
        self.assertIn("请人工确认", outcome.result_message)

    def test_contained_name_of_different_drug_is_not_identity(self):
        """同族不同药：阿莫西林 ⊂ 阿莫西林克拉维酸钾——抗生素配伍都不同。"""
        plan = make_plan(PlanMedicine("阿莫西林克拉维酸钾", 1))
        recognized = RecognitionResult(items=(
            DetectedItem(name="阿莫西林", count=1, confidence=0.93, source="package"),
        ))
        outcome = compare(plan, recognized)
        self.assertFalse(outcome.matched)
        self.assertTrue(outcome.needs_manual_confirmation)
        self.assertEqual(outcome.differences, ())

    def test_name_relation_classifies_three_cases(self):
        self.assertEqual(
            name_relation("阿司匹林肠溶片", "阿司匹林肠溶片"),
            NAME_RELATION_IDENTICAL,
        )
        # 归一化之后完全相同，也算 identical。
        self.assertEqual(
            name_relation(" Aspirin 肠溶片 ", "aspirin肠溶片"),
            NAME_RELATION_IDENTICAL,
        )
        self.assertEqual(
            name_relation("阿司匹林肠溶片", "阿司匹林"),
            NAME_RELATION_RELATED,
        )
        self.assertEqual(
            name_relation("阿司匹林", "维生素C片"),
            NAME_RELATION_UNRELATED,
        )

    def test_appearance_source_never_establishes_identity(self):
        """散装药片路线：哪怕名字碰巧与计划里的药名一字不差，也不认定身份。

        散装药片压根没有药名可读，`name` 装的是外观描述。
        外观描述碰巧等于某个药名是巧合，不能当成「读到了药名」。
        """
        medicine = PlanMedicine("白色圆形片", 1)
        item = DetectedItem(name="白色圆形片", count=1, confidence=0.99,
                            source="appearance", appearance="白色圆形片")
        self.assertFalse(establishes_identity(medicine, item))

    def test_package_route_with_exact_name_establishes_identity(self):
        medicine = PlanMedicine("阿司匹林肠溶片", 1)
        item = DetectedItem(name="阿司匹林肠溶片", count=1, confidence=0.96,
                            source="package")
        self.assertTrue(establishes_identity(medicine, item))

    def test_appearance_similarity_threshold_is_respected(self):
        # 描述完全对不上时不允许硬判成命中。
        plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1, "白色圆形片一面刻有字母"))
        recognized = RecognitionResult(items=(
            DetectedItem(name="白色片状", count=1, confidence=0.9,
                         source="appearance", appearance="白色片状"),
        ))
        outcome = compare(plan, recognized)
        self.assertFalse(outcome.matched)
        self.assertGreater(APPEARANCE_MATCH_THRESHOLD, 0)


class MockRecognizerTests(unittest.TestCase):
    def setUp(self):
        self.plan = make_plan(
            PlanMedicine("A类药物", 1),
            PlanMedicine("B类药物", 2),
        )

    def test_echo_mode_is_deterministic(self):
        recognizer = MockRecognizer("echo")
        first = recognizer.recognize(b"\x89PNG", self.plan)
        second = recognizer.recognize(b"\x89PNG", self.plan)
        self.assertEqual(first, second)
        self.assertEqual([item.name for item in first.items], ["A类药物", "B类药物"])
        self.assertEqual([item.count for item in first.items], [1, 2])
        self.assertEqual([item.confidence for item in first.items], [0.95, 0.95])
        self.assertEqual([item.source for item in first.items], ["package", "package"])

    def test_short_mode_drops_last_medicine(self):
        result = MockRecognizer("short").recognize(b"\x89PNG", self.plan)
        self.assertEqual([item.name for item in result.items], ["A类药物"])

    def test_unknown_mode_returns_low_confidence_item(self):
        result = MockRecognizer("unknown").recognize(b"\x89PNG", self.plan)
        self.assertEqual(len(result.items), 1)
        self.assertEqual(result.items[0].name, "unknown")
        self.assertLess(result.items[0].confidence, LOW_CONFIDENCE_THRESHOLD)

    def test_empty_image_is_rejected(self):
        with self.assertRaises(AiRequestError):
            MockRecognizer("echo").recognize(b"", self.plan)


class RecognizerFactoryTests(unittest.TestCase):
    def test_mock_mode_wins(self):
        with patch.dict(os.environ, {"SMA_AI_MOCK": "echo", "SMA_AI_API_KEY": "x"}):
            self.assertIsInstance(get_recognizer(), MockRecognizer)

    def test_api_key_uses_real_recognizer(self):
        with patch.dict(os.environ, {"SMA_AI_MOCK": "", "SMA_AI_API_KEY": "not-a-real-key"}):
            recognizer = get_recognizer()
        self.assertIsInstance(recognizer, VlmRecognizer)

    def test_without_key_recognizer_is_unavailable(self):
        with patch.dict(os.environ, {"SMA_AI_MOCK": "", "SMA_AI_API_KEY": ""}):
            recognizer = get_recognizer()
        self.assertIsInstance(recognizer, UnavailableRecognizer)
        with self.assertRaises(AiUnavailableError):
            recognizer.recognize(b"\x89PNG", make_plan(PlanMedicine("A类药物", 1)))

    def test_real_recognizer_never_falls_back_to_mock(self):
        with self.assertRaises(AiUnavailableError):
            VlmRecognizer(AiConfig(api_key=""))


class ConfigTests(unittest.TestCase):
    def test_defaults(self):
        config = load_config({})
        self.assertEqual(config.base_url, "https://api.minimax.cn/v1")
        self.assertEqual(config.model, "MiniMax-M3.1-Flash")
        self.assertEqual(config.timeout_seconds, 45)
        self.assertEqual(config.api_key, "")
        self.assertEqual(config.mock_mode, "")
        self.assertFalse(config.enabled)

    def test_environment_is_read(self):
        config = load_config({
            "SMA_AI_BASE_URL": "https://example.invalid/v1",
            "SMA_AI_API_KEY": "key-from-env",
            "SMA_AI_MODEL": "Some-Model",
            "SMA_AI_TIMEOUT_SECONDS": "12",
            "SMA_AI_MOCK": "echo",
        })
        self.assertEqual(config.base_url, "https://example.invalid/v1")
        self.assertEqual(config.api_key, "key-from-env")
        self.assertEqual(config.model, "Some-Model")
        self.assertEqual(config.timeout_seconds, 12)
        self.assertEqual(config.mock_mode, "echo")
        self.assertTrue(config.enabled)

    def test_invalid_timeout_falls_back_to_default(self):
        config = load_config({"SMA_AI_TIMEOUT_SECONDS": "not-a-number"})
        self.assertEqual(config.timeout_seconds, 45)


class PromptTests(unittest.TestCase):
    def test_prompt_contains_reference_and_hard_rules(self):
        prompt = build_prompt(make_plan(
            PlanMedicine("阿司匹林肠溶片", 1, "白色圆形片"),
            PlanMedicine("维生素C片", 2, ""),
        ))
        self.assertIn("阿司匹林肠溶片", prompt)
        self.assertIn("白色圆形片", prompt)
        self.assertIn("package", prompt)
        self.assertIn("appearance", prompt)
        self.assertIn("unknown", prompt)
        self.assertIn('"items"', prompt)
        self.assertIn("不要输出解释、建议或诊断", prompt)


class VlmRecognizerTests(unittest.TestCase):
    def setUp(self):
        self.plan = make_plan(PlanMedicine("阿司匹林肠溶片", 1, "白色圆形片"))
        self.requests = []

    def transport(self, payload_text):
        """假传输层：记录请求并返回指定内容。"""
        def send(url, headers, body, timeout):
            self.requests.append((url, headers, body, timeout))
            return json.dumps(payload_text).encode("utf-8")
        return send

    def test_request_shape_and_parsing(self):
        transport = self.transport({
            "output_text": json.dumps({
                "items": [{"name": "阿司匹林肠溶片", "count": 1,
                            "confidence": "0.96", "source": "package",
                            "appearance": "白色圆形片"}],
            }, ensure_ascii=False),
        })
        recognizer = VlmRecognizer(AiConfig(api_key="test-key"), transport)

        result = recognizer.recognize(b"\xff\xd8photo", self.plan)

        url, headers, body, timeout = self.requests[0]
        self.assertEqual(url, "https://api.minimax.cn/v1/responses")
        self.assertEqual(headers["Authorization"], "Bearer test-key")
        self.assertEqual(timeout, 45)
        payload = json.loads(body.decode("utf-8"))
        self.assertEqual(payload["model"], "MiniMax-M3.1-Flash")
        # reasoning.effort 必须锁 low。
        self.assertEqual(payload["reasoning"], {"effort": "low"})
        content = payload["input"][0]["content"]
        self.assertEqual(content[0]["type"], "input_text")
        self.assertEqual(content[1]["type"], "input_image")
        self.assertTrue(content[1]["image_url"].startswith("data:image/jpeg;base64,"))

        self.assertEqual(len(result.items), 1)
        item = result.items[0]
        self.assertEqual(item.name, "阿司匹林肠溶片")
        self.assertEqual(item.count, 1)
        # 字符串形式的置信度也要认。
        self.assertAlmostEqual(item.confidence, 0.96)
        self.assertEqual(item.source, "package")
        self.assertEqual(item.appearance, "白色圆形片")

    def test_code_fence_and_output_content_fallback(self):
        fenced = (
            "```json\n"
            "{\"items\": [{\"name\": \"A类药物\", \"count\": 2, "
            "\"confidence\": 0.9}]}"
            "\n```"
        )
        payload = {
            "output": [{"content": [{"type": "output_text", "text": fenced}]}],
        }
        recognizer = VlmRecognizer(AiConfig(api_key="test-key"),
                                   self.transport(payload))

        result = recognizer.recognize(b"photo", self.plan)

        self.assertEqual(len(result.items), 1)
        self.assertEqual(result.items[0].name, "A类药物")
        self.assertEqual(result.items[0].count, 2)

    def test_missing_confidence_is_treated_as_zero(self):
        payload = {"output_text": json.dumps(
            {"items": [{"name": "A类药物", "count": 1}]}, ensure_ascii=False
        )}
        recognizer = VlmRecognizer(AiConfig(api_key="test-key"),
                                   self.transport(payload))

        result = recognizer.recognize(b"photo", self.plan)

        self.assertEqual(result.items[0].confidence, 0.0)

    def test_unparsable_response_raises(self):
        recognizer = VlmRecognizer(AiConfig(api_key="test-key"),
                                   self.transport({"output_text": "不是 JSON"}))
        with self.assertRaises(AiResponseError):
            recognizer.recognize(b"photo", self.plan)

    def test_missing_output_raises(self):
        recognizer = VlmRecognizer(AiConfig(api_key="test-key"),
                                   self.transport({"nothing": "here"}))
        with self.assertRaises(AiResponseError):
            recognizer.recognize(b"photo", self.plan)

    def test_empty_image_is_rejected(self):
        recognizer = VlmRecognizer(AiConfig(api_key="test-key"),
                                   self.transport({"output_text": "{}"}))
        with self.assertRaises(AiRequestError):
            recognizer.recognize(b"", self.plan)


if __name__ == "__main__":
    unittest.main()
