"""AI 模块的异常类型。

异常消息里不许出现 API key、请求体、图片字节、计划内容或识别结果——
那些都是健康数据，日志与接口回显都不许带出去。
"""


class AiError(Exception):
    """AI 模块所有异常的基类。"""


class AiUnavailableError(AiError):
    """识别服务不可用：没有配置 API key 等。"""


class AiRequestError(AiError):
    """请求识别服务失败：网络不通、超时、服务端返回错误状态等。"""


class AiResponseError(AiError):
    """识别结果无法解析：模型返回的内容不是预期的 JSON 结构。"""
