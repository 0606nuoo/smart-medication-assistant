# 文档索引

这个仓库的文档分成三类：**契约**（对外的接口形状）、**设计**（为什么这么做）、
**历史**（当初为什么那么做）。

## 契约

| 文档 | 内容 | 什么时候看它 |
|---|---|---|
| [`api_design.md`](api_design.md) | 后端接口契约：端点、字段、状态语义、AI 判定规则 | 写客户端 DTO、改后端接口、或想知道某个字段为什么长这样 |

> **契约以实现为准**。`api_design.md` 与 `backend/main.py` 有两处已知不一致
> （`/plans/today` 的 `next_plan.medicines` 不带 `note`；`/records` 的 `time`
> 是 `HH:mm` 而非完整时间戳），客户端按**实现**建模。见根目录
> [`AGENTS.md`](../AGENTS.md) 的「修改前先看」。

## 设计

| 文档 | 内容 | 什么时候看它 |
|---|---|---|
| [`android_client_design.md`](android_client_design.md) | 原生客户端设计：本地优先、数据流、闹钟状态机、权限、视觉规范 | 动客户端架构、闹钟、同步逻辑 |
| [`page_design.md`](page_design.md) | 页面设计：面向老人的设计原则、每个页面的结构与状态 | 改界面、改文案、改交互 |

## 历史

| 位置 | 内容 |
|---|---|
| [`archive/`](archive/) | 已不再描述现状、但值得保留的历史文档（第一版需求基线等） |
| [`superpowers/`](superpowers/) | superpowers 工具的 spec / plan 工作区——**设计过程本身**，不是产品文档 |

## 仓库级说明

| 文档 | 内容 | 什么时候看它 |
|---|---|---|
| [`../AGENTS.md`](../AGENTS.md) | 仓库的"给 agent 的说明书"：开发命令、**关键陷阱**、本机环境注意事项 | **动手前先读**——那里记着每个坑的成因 |
| [`../CONTRIBUTING.md`](../CONTRIBUTING.md) | 上手指引：环境准备、测试命令、提交与分支规范 | 第一次参与这个仓库 |
| [`../README.md`](../README.md) | 项目简介、架构速览、快速开始 | 想快速了解这是什么 |
