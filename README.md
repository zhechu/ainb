<p align="center">
  <img src="https://img.shields.io/badge/Java-17-orange.svg" alt="Java">
  <img src="https://img.shields.io/badge/Spring%20Boot-3.5.15-brightgreen.svg" alt="Spring Boot">
  <img src="https://img.shields.io/badge/MyBatis%20Plus-3.5.16-blue.svg" alt="MyBatis Plus">
  <img src="https://img.shields.io/badge/Flowable-8.0.0-blue.svg" alt="Flowable">
  <img src="https://img.shields.io/badge/Spring%20AI-1.1.8-blueviolet.svg" alt="Spring AI">
  <img src="https://img.shields.io/badge/Vue-3.5.34-brightgreen.svg" alt="Vue">
  <img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="License">
</p>

<h1 align="center">启凌智搭 · 后端服务（ainb）</h1>

<p align="center">
  <b>AI 原生低代码平台</b><br>
  以 AI 为引擎，重新定义企业数字化；让最懂业务的人，自己把应用建出来。
</p>

<p align="center">
  <a href="https://demo.enlev.cn"><b>🔥 在线演示</b></a> &nbsp;|&nbsp;
  <a href="https://doc.enlev.cn"><b>📚 官方文档</b></a> &nbsp;|&nbsp;
  <a href="https://doc.enlev.cn/guide/"><b>使用手册</b></a> &nbsp;|&nbsp;
  <a href="https://doc.enlev.cn/develop/"><b>开发手册</b></a> &nbsp;|&nbsp;
  <b>前端仓库</b> ainb-ui-admin-vue3
</p>

![后台首页](.image/home.jpeg)

**启凌智搭**把「建一个企业内部应用」这件事，压缩成从一句话到一张能用的表单之间的距离：

> **在线建表** → **拖拽配表单** → **挂上菜单** → **自动派生权限** → **AI 助手直接用自然语言读写它** —— 全程不生成一行源码，运行时解释 JSON 产物。

传统低代码平台做到前四步就停了。启凌智搭多走了第五步：**AI 是平台的一等公民**，它读的是同一套权限体系，因此「AI 能看到的数据」和「这个人能看到的数据」永远一致 —— 不是靠提示词约束，是靠决策引擎拦。

---

## 🐶 新手必读

* **在线演示**：<https://demo.enlev.cn>（域名备案中，不影响访问）
* **官方文档**：<https://doc.enlev.cn> —— 使用手册 79 页 + 开发手册 40 页，含 316 张截图与演示账号
* **后端仓库**：`ainb`（本仓库），Java 17 + Spring Boot 3.5 + Maven 多模块单体
* **前端仓库**：`ainb-ui-admin-vue3`，Vue 3.5 + Vite 8 + TypeScript 6 + Element Plus
* **五分钟跑起来**：见下文 [🚀 快速开始](#-快速开始)

### 演示账号

平台是 SaaS 多租户 + 资源授权模型，**同一个页面在不同身份下长得不一样**。五个账号密码均为 `admin123`：

| 视角 | 账号 | 租户名称 | 角色 | 能看到什么 | 用来演示 |
| --- | --- | --- | --- | --- | --- |
| 超管 | `admin` | 启凌智搭 | 超级管理员 | 全部菜单 + 顶部租户切换 | 全功能全貌 |
| 租户管理员 | `docadmin` | 启凌智搭 | 文档-租户管理员 | 本租户全部菜单（94 个叶子页） | 真实权限路径下的管理操作 |
| 套餐受限租户 | `aoteman` | test | 租户管理员 | 「普通套餐」内的 31 个叶子页 | 套餐决定可见菜单、多租户隔离 |
| 普通员工 | `salesman01` | 启凌智搭 | 销售专员 | 审批中心等 8 个叶子页 | 菜单缺失、无权限提示 |
| 行级权限用户 | `docsales` | 启凌智搭 | 文档-行级权限销售 | 9 个叶子页 | 行级 / 列级 / 字段级权限效果 |

> 🔴 **用超管账号测不出任何权限问题**：超管在决策引擎前就短路放行了。验证权限相关的改动，请换 `docadmin` / `docsales` / `salesman01`。

![登录页](.image/login.jpeg)

---

## 🐯 平台简介

Java 后端单体，根 pom 聚合 **8 个一级模块**（`enlev-framework` 下再分 **15 个子模块**）、**143 个 `@RestController`**、约 **40 万行 Java**；**464 个测试类、5450 个测试方法**（2026-10-20 实测）。

在上游芋道底座之上，本仓库增加了三块**完全自研**的能力：

| 能力 | 一句话 | 代码位置 |
| --- | --- | --- |
| ★ **低代码运行时** | 在线建表 → 配表单 → 挂菜单 → 派生权限 → 运行时解释 JSON 产物，不生成源码 | `enlev-module-infra` |
| ★ **ABAC 三层权限** | 功能 / 行 / 字段三层各自独立判定，`sys_*` 7 张表 + 决策引擎 + 权限诊断 | `enlev-module-system` |
| ★ **Agent 模块** | 工具体系、ReAct 循环、Plan 预览确认、图式工作流引擎、权限网关、用量计量 | `enlev-module-agent` |

* **技术底座**：Spring Boot 3.5 多模块 + MySQL + MyBatis Plus + Redis / Redisson，JDK 17 编译目标（`eclipse-temurin:21-jre` 实测可跑）
* **多租户**：SaaS 多租户，租户套餐决定可见菜单，底层透明封装
* **低代码**：数据模型（在线 DDL）、表单设计与运行时、数据接口、门户设计、取号管理
* **权限**：Spring Security + Token + Redis，功能权限 / 行级权限 / 字段级权限三层独立判定，配**权限诊断页**把「配了但不生效」变成可查的排查路径
* **工作流**：Flowable 8，SIMPLE 仿钉钉设计器与 BPMN 设计器双轨，支持会签 / 或签 / 加签 / 退回 / 转办 / 委派
* **AI**：Spring AI 接入 OpenAI / Azure / Anthropic / DeepSeek / Ollama / 通义等主流模型，知识库 RAG、绘图、音乐、思维导图、写作，并暴露 MCP Server / Client
* **Agent**：自研智能体内核 —— 八类内置工具、ReAct 循环、写操作前 Plan 预览 + 人工确认（HITL）、图式工作流引擎、GraalJS 脚本沙箱、权限网关、用量配额
* **可观测**：Druid SQL 监控、Redis 监控、Java 监控、访问日志与错误日志、操作日志与登录日志
* **代码生成**：106 个 `.vm` 模板，一键生成 Java / Vue / SQL / 接口文档，支持单表、树表、主子表

> **上游与改名**：本仓库派生自 [ruoyi-vue-pro](https://gitee.com/zhijiantianya/ruoyi-vue-pro)（MIT，Copyright (c) 芋道源码），已整体改名 —— 包名 `cn.iocoder.yudao` → `cn.enlev.ainb`，构件前缀 `yudao-` → `enlev-`，产品名「启凌智搭」。仓库里残留的上游文档与 `yudao` 字样**只作参考，不要把命名改回去**。

---

## 🐳 项目关系

| 仓库 | 技术栈 | 说明 |
| --- | --- | --- |
| **ainb**（本仓库） | Java 17 + Spring Boot 3.5 + Maven | 后端服务，端口 48080，产物 `enlev-server.jar` |
| **ainb-ui-admin-vue3** | Vue 3.5 + Vite 8 + Element Plus | 管理后台前端，884 个 `.vue` + 597 个 `.ts` |
| **xpy-blog** | VitePress | 文档站，部署在 <https://doc.enlev.cn>，同时是 AI 助手内置知识库的语料来源 |

模块依赖是**单向**的：`agent → {ai, infra, bpm, system}`，且只调它们的 `api/` 包；没有任何模块反向依赖 agent（由 `AgentArchitectureTest#testOnlyDependOnApiLayer` 钉住）。agent 因此是严格的叶子模块 —— 这条约束不是洁癖，是因为**绕过 `api/` 直连 Service 就等于绕过行级权限**。

---

## 😎 开源协议

本项目采用比 Apache 2.0 更宽松的 **[MIT License](./LICENSE)** 开源协议：

① **个人与企业可 100% 免费使用**，可自由复制、修改、分发，也可用于商业用途，无需保留作者与 Copyright 信息。

② **代码全部开源**，不区分社区版与商业版 —— 低代码运行时、ABAC 三层权限、Agent 模块这三块自研能力，全在仓库里，没有加密 jar、没有授权服务器、没有「联系销售解锁」。

③ **架构可读**：模块边界由测试钉住（`AgentArchitectureTest`），约定由源码扫描式守卫钉住（`CommentLineRefBanTest`），踩过的坑写进 README 与手册，不靠口口相传。

本项目派生自上游开源项目，并内嵌第三方开源组件，完整归属见 [🙏 鸣谢](#-鸣谢) 与 [THIRD-PARTY-NOTICES.md](./THIRD-PARTY-NOTICES.md)。

---

## 🐼 内置功能

功能清单与[使用手册](https://doc.enlev.cn/guide/)的侧边栏严格一一对应，手册里每一页都有截图与多视角对照。

> * **★** 标记：本项目**自研**功能，上游没有对应物。
> * 无标记：继承自上游芋道底座，本项目做了适配与增强。

### 系统管理

|     | 功能 | 描述 |
| --- | --- | --- |
|     | 用户管理 | 用户是系统操作者，完成系统用户配置，左组织树 + 右用户表 |
|     | 组织管理 | 配置系统组织机构（公司、部门、小组），树形表格展现 |
|     | 岗位管理 | 配置系统用户所属担任职务 |
|     | 角色管理 | 角色菜单权限分配、数据范围划分、成员配置 |
| ★   | **角色资源授权** | 资源树勾选 + 批量授权 + 授权台账 + 生效结果回溯，是所有权限差异的唯一出处 |
| ★   | **权限资源** | 资源目录与明细设计（`DATASET` / `COLUMN` / `FIELD`），动作词表，槽位映射 |
| ★   | **权限规则** | 行级规则模板（如「仅自己的数据」），可复用于批量授权 |
| ★   | **权限诊断** | 「症状 → 根因 → 去哪查」的静默失效排查页，把不报错的权限问题变成可查 |
|     | 菜单管理 | 配置系统菜单、操作权限、按钮权限标识，Redis 缓存提升性能 |
|     | 租户管理 | 配置系统租户，支持 SaaS 场景下的多租户 |
|     | 租户套餐 | 自定义每个租户可见的菜单、操作、按钮权限 |
| ★   | 字典管理 | 字典分类与字典数据维护，支持导入导出与迁移包 |
|     | 地区管理 | 省份、城市、区镇三级地区，支持 IP 归属地查询 |
|     | 站内信 | 站内信模板与消息记录 |
|     | 通知公告 | 系统通知公告信息发布维护 |
|     | 操作日志 / 登录日志 | 系统操作与登录行为记录查询，含登录异常 |

### 基础设施

|     | 功能 | 描述 |
| --- | --- | --- |
|     | 配置管理 | 系统参数配置，内置与自定义混排 |
|     | 文件配置 / 文件列表 | 本地磁盘、数据库、S3 对象存储多种主配置，支持在线切换 |
|     | 定时任务 | Quartz 调度，任务编号二次确认、执行日志、失败详情 |
|     | 数据源配置 | 多数据源在线配置，配合 dynamic-datasource |
| ★   | **数据模型** | 在线建表与结构变更，DDL 执行日志可追溯到具体 SQL 与失败原因，支持导入已有表 |
| ★   | **数据查看** | 直接浏览物理表数据，支持合计行、多级分组表头、树形表格 |
| ★   | **数据接口** | 把一段 SQL / JSON / HTTP 变成可调用的取数端点，带在线测试面板与版本管理 |
| ★   | **取号管理** | 业务单据编号生成，重置周期与并发安全，带模拟取号测试与出号日志 |
|     | 代码生成器 | 106 个 `.vm` 模板，一键生成 Java / Vue / SQL / 接口文档，支持单表、树表、主子表 |
|     | 访问日志 / 错误日志 | API 访问与异常记录，可按结果码过滤 |
|     | 监控中心 | MySQL（Druid）、Redis、Java（Spring Boot Admin）三块监控 |

### 在线开发（低代码）★

|     | 功能 | 描述 |
| --- | --- | --- |
| ★   | **表单设计** | 表单列表 + 三态状态 + 线上版本 vN，发布 / 版本历史 / 回滚 / 复制 / 下线 |
| ★   | **表单设计器** | 分步设计器：基本信息、数据绑定、控件库拖拽、字段映射（可一键生成）、逻辑与扩展、列表设计、高级设置、设计期体检 |
| ★   | **表单运行时** | 解释 JSON 产物渲染真实页面：查询区、工具栏、合计列表、行内编辑 / 详情 / 打印、导入导出、左侧树筛选、标签页 |
| ★   | **门户设计** | 24 栏画布 + 四组控件库，属性面板三页签，门户预览按登录身份取数，版本管理与回滚 |
| ★   | **在线示例** | 控件与联动、表格呈现、校验体系、导入导出四组可跑的活样例 |

### 工作流程

|     | 功能 | 描述 |
| --- | --- | --- |
|     | 流程模型 | 四步向导：基本信息 → 表单设计 → 流程设计 → 更多设置；发布时 SIMPLE 树编译成 BPMN |
|     | 流程设计器 | **SIMPLE 仿钉钉设计器**与 **BPMN 设计器**双轨，节点间蓝色加号插入 |
|     | 审批节点 | 审批人设置 15 种方式、多人审批方式（会签 / 或签）、拒绝时行为、六个操作按钮可改名启用、逐字段设只读 / 可编辑 / 隐藏 |
|     | 流程表单 | 流程表单设计与预览，按真实填写态渲染 |
|     | 流程分类 / 用户分组 | 分类管理抽屉、分组成员多选 |
|     | 流程监听器 / 表达式 | 执行监听器（开始 / 结束）、任务监听器（创建 / 指派 / 完成 / 删除 / 更新 / 超时）、JUEL 表达式 |
|     | 审批中心 | 发起流程、我的流程、待办任务、已办任务、抄送我的、请假查询 |
|     | 流程实例 / 任务 | 实例取消（原因必填）、任务转办 / 委派 / 加签 / 退回，审批意见 + 附件 |

### AI 与 Agent

|     | 功能 | 描述 |
| --- | --- | --- |
|     | API 密钥 / 模型配置 | 密钥列打码，模型在线连通性测试（耗时、token 用量、厂商原始响应逐字回显） |
| ★   | **智能助手** | SSE 流式对话，「已深度思考」推理过程逐段展开，知识引用带可点来源与分段详情 |
| ★   | **智能体管理** | 五段式人设（身份 / 职责 / 依据 / 格式 / 边界）、知识库绑定、工具勾选、版本派生（改已发布的自动派生 vN） |
| ★   | **工具管理** | 内置工具 + 自定义工具（数据接口即工具），风险等级与「需确认」打标，每个可改项都挂着「代码默认」对照 |
| ★   | **流程编排 / 工作流编辑器** | 图式画布，13 种节点类型（基础 / 分支与并行 / 人工介入 / 高级），设计期体检 + 影响面面板（变更清单带预演标签与前后值），版本管理与 DSL 对比，执行历史与画布回放 |
| ★   | **Plan 预览与 HITL** | 写操作前先出草稿卡：变更预演自动展开，标明不可逆操作，用户「确认并运行」才落地 |
| ★   | **权限网关** | 工具调用前过权限与入参校验；被拒时不重试、不换工具绕，而是把缺的权限串原样告诉你 |
| ★   | **提示词模板** | 模板管理与占位符识别，聊天面板一键插入 |
| ★   | **用量看板 / 助手配置** | 按场景与按用户两个维度，配额告警条 + 统计卡 + 占比表 + 调用明细 |
|     | 知识库 | RAG 检索，向量库支持 Qdrant / Redis / Milvus，文档解析用 Tika |
|     | 绘图 / 音乐 / 思维导图 / 写作 | 上游 AI 域能力 |
|     | MCP Server / Client | 基于 Spring AI 的 MCP 双向支持 |

---

## 🐨 技术栈

### 模块

| 模块 | 职责 | 主源码 / 测试 |
| --- | --- | --- |
| `enlev-dependencies` | BOM，统一钉住全部第三方版本 | — |
| `enlev-framework` | `enlev-common` + 14 个 `enlev-spring-boot-starter-*`：`web` / `security` / `mybatis` / `redis` / `mq` / `job` / `excel` / `monitor` / `protection` / `websocket` / `test` / `biz-tenant` / `biz-data-permission` / `biz-ip` | 363 / 25 |
| `enlev-module-system` | 用户、组织、岗位、角色、菜单、租户与套餐、字典、地区、站内信、邮件短信、OAuth2、操作与登录日志；★ 自研权限体系 | 563 / 86 |
| `enlev-module-infra` | 文件与文件配置、参数配置、定时任务、数据源配置、代码生成器、API 日志、监控；★ 低代码运行时（数据模型 / 表单设计 / 数据接口 / 门户 / 取号） | 468 / 124 |
| `enlev-module-bpm` | Flowable 8 工作流：流程模型、流程表单、分类、用户分组、监听器、表达式、实例与任务、抄送 | 265 / 36 |
| `enlev-module-ai` | 上游 AI 域：模型接入、知识库 RAG、对话、绘图、音乐、思维导图、写作、MCP Server/Client | 199 / 43 |
| `enlev-module-agent` | ★ **全自研**：智能体定义、工具管理、提示词模板、Plan 与人工确认、工作流编排、Webhook、用量看板与配额 | 298 / 161 |
| `enlev-server` | 启动装配与全部配置文件，产物 `enlev-server.jar`，端口 **48080** | 2 / 1 |

🔴 **`enlev-module-im` 不在 reactor 里** —— 根 `pom.xml` 把它注释掉了，`-pl enlev-module-im` 必然报「Could not find the selected project in the reactor」。目录残留是历史遗留，不要顺手「修好」它。

### 框架

| 框架 | 说明 | 版本 |
| --- | --- | --- |
| [Spring Boot](https://spring.io/projects/spring-boot) | 应用开发框架 | 3.5.15 |
| [MySQL](https://www.mysql.com/cn/) | 数据库服务器（日常开发与验证只针对 MySQL） | 8.x |
| [MyBatis Plus](https://mp.baomidou.com/) | MyBatis 增强工具包 | 3.5.16 |
| [mybatis-plus-join](https://github.com/yulichang/mybatis-plus-join) | 多表查询增强 | 1.5.7 |
| [Dynamic Datasource](https://dynamic-datasource.com/) | 动态多数据源 | 4.5.0 |
| [Druid](https://github.com/alibaba/druid) | JDBC 连接池与 SQL 监控 | 1.2.28 |
| [Redis](https://redis.io/) | key-value 数据库，`spring.cache.type: REDIS` 是**硬依赖** | 6+ |
| [Redisson](https://github.com/redisson/redisson) | Redis 客户端 | 4.6.1 |
| [Flowable](https://github.com/flowable/flowable-engine) | 工作流引擎 | 8.0.0 |
| [Spring AI](https://spring.io/projects/spring-ai) | AI 应用框架 | 1.1.8 |
| [Spring AI Alibaba](https://java2ai.com/) | `spring-ai-alibaba-graph-core`，Agent 图引擎底座 | 1.1.2.2 |
| [GraalVM Polyglot](https://www.graalvm.org/) | `polyglot` + `js`，工作流 script 节点的 JS 沙箱 | 24.1.2 |
| [Quartz](https://github.com/quartz-scheduler) | 任务调度组件 | 随 Boot |
| [Springdoc](https://springdoc.org/) | OpenAPI 文档 | 2.8.17 |
| [Knife4j](https://doc.xiaominfo.com/) | Swagger 增强 UI | 4.5.0 |
| [MapStruct](https://mapstruct.org/) | Java Bean 转换 | 1.6.3 |
| [Lombok](https://projectlombok.org/) | 消除冗长的 Java 代码 | 1.18.46 |
| [Hutool](https://hutool.cn/) | Java 工具库 | 5.8.46 |
| [JUnit 5](https://junit.org/junit5/) + [Mockito](https://github.com/mockito/mockito) | 单元测试框架 | 随 Boot |

版本全部由 `enlev-dependencies/pom.xml` 统一管理，业务模块不写版本号。根 pom 用 `flatten-maven-plugin` 展开 `${revision}`，**改版本号只改根 pom 一处**（当前 `2026.07-SNAPSHOT`）。

---

## 🚀 快速开始

### 前置条件

| 组件 | 要求 | 说明 |
| --- | --- | --- |
| JDK | 17+ | 根 `pom.xml` 的 `<java.version>17</java.version>` |
| Maven | 3.6+ | **仓库没有 `mvnw`**，只能用 PATH 上的 `mvn` |
| MySQL | 8.x | 库名必须是 `ruoyi-vue-pro`（`application-local.yaml` 里写死） |
| Redis | 6+ | 没有 Redis 起不来，`spring.cache.type: REDIS` 是硬依赖 |

**不需要**装的东西（容易白折腾）：Nacos（全仓 pom 零命中）、XXL-Job（用的是 Quartz，且 local profile 直接 `exclude` 了 `QuartzAutoConfiguration`）、RocketMQ / Kafka（WebSocket `sender-type: local`）、对象存储（infra 文件服务可用本地磁盘或数据库）。

### 初始化数据库

SQL 在 `sql/mysql/`：

| 文件 | 作用 |
| --- | --- |
| `ainb-init.sql` | **主初始化脚本**（≈67 MB）：本项目全量表结构 + 菜单 + 演示数据 |
| `ruoyi-vue-pro.sql` | 上游芋道基线（48 张表） |
| `ai-2026-04-16.sql` | AI 域增量 |
| `bpm-2026-04-18.sql` | 工作流域增量 |
| `quartz.sql` | Quartz 定时任务表 |
| `im-2026-06-20.sql` | IM 域；模块不在编译范围内，导不导都不影响启动 |

```bash
mysql --default-character-set=utf8mb4 -h127.0.0.1 -uroot -p123456 \
  -e "CREATE DATABASE IF NOT EXISTS \`ruoyi-vue-pro\` DEFAULT CHARACTER SET utf8mb4"
mysql --default-character-set=utf8mb4 -h127.0.0.1 -uroot -p123456 ruoyi-vue-pro < sql/mysql/ainb-init.sql
```

`sql/` 下另有 `oracle` / `postgresql` / `sqlserver` / `dm` / `kingbase` / `opengauss` / `highgo` / `db2` 八种方言目录与 `sql/tools/convertor.py` 转换脚本（`sql/tools/README.md` 有用法）；**日常开发、单测与手册截图全部只跑 MySQL**，其他方言不保证与 `ainb-init.sql` 同步。

🔴 `ainb-init.sql` 是全量脚本，重导等于把演示数据与菜单授权打回快照状态。已经有跑着的库就别重导。

### 确认配置

配置在 `enlev-server/src/main/resources/`：`application.yaml`（公共）+ `application-{local,dev,prod}.yaml` + `logback-spring.xml`。`application.yaml` 里 `spring.profiles.active: local`，本地开发只看 `application-local.yaml`。

| 配置项 | local 的值 |
| --- | --- |
| `server.port` | `48080`（**不在 `application.yaml`**，三个 profile 各写一份） |
| `spring.datasource.dynamic.datasource.master.url` | `jdbc:mysql://127.0.0.1:3306/ruoyi-vue-pro?...` |
| `spring.datasource.dynamic.datasource.slave` | `lazy: true`，不连也不报错 |
| `spring.data.redis` | `127.0.0.1:6379` / `database: 0`，`password` 行是注释掉的 |

local profile 另外关掉了图片验证码（`enlev.captcha.enable: false`）与访问日志（`enlev.access-log.enable: false`），并设 `demo: false`。`root/123456` 是**本地演示库**的口令，不要照抄到生产。

🔴 **模拟登录 `enlev.security.mock-enable` 在 local 也是 `false`**（手册里写的 `true` 已过期，以代码为准），别为了省事打开：开着等于「`Authorization: test1` 即超管」，任何打到 48080 的请求都能冒充任意用户，而本地服务常被局域网内其他机器访问。真要模拟登录，先把 `mockSecret` 改成不可猜的值再临时打开（配置文件里的 🔴 注释写了完整理由）。

### 启动

IDE 里直接跑主类 `enlev-server/src/main/java/cn/enlev/ainb/server/EnlevServerApplication.java`。命令行：

```bash
mvn -pl enlev-server -am -DskipTests spring-boot:run
```

只想验证某一层能不能编过，用增量编译（`-pl <模块> -am` 会连带编译它依赖的上游模块）：

```bash
mvn -q -pl enlev-module-system -am -DskipTests compile
```

### 验证跑通了

| 检查 | 命令 / 地址 | 期望 |
| --- | --- | --- |
| 后端活着 | `curl -s http://127.0.0.1:48080/admin-api/system/auth/get-permission-info` | `{"code":401,"msg":"账号未登录"}` —— 401 说明服务通了，只是没带 token |
| 接口文档 | <http://127.0.0.1:48080/doc.html> | knife4j 页面，HTTP 200 |
| 全链路 | 起前端后访问 <http://localhost>，`admin / admin123` 登录 | 进首页，左侧菜单完整 |

接口路径前缀：管理端 `/admin-api`，用户端 `/app-api`。knife4j 的分组按模块的 `GroupedOpenApi` bean 划分，现有 `ai` / `all` / `bpm` / `infra` / `system` 五组 —— **没有 `agent` 分组**，agent 的接口在 `all` 里。

### Docker

`script/docker/docker-compose.yml` 定义了四个服务：`mysql:8`、`redis:6-alpine`、`enlev-server`（后端）、`enlev-admin`（前端），配合 `docker.env` 与 `script/docker/Docker-HOWTO.md` 使用；`enlev-server/Dockerfile` 基于 `eclipse-temurin:21-jre`，暴露 48080，`JAVA_OPTS` 可用 `-e` 覆盖。

🔴 `Docker-HOWTO.md` 里提到的 `script/docker/ainb-ui-admin/`（含 `nginx.conf`）**在仓库中不存在**，前端镜像需要自己补 Dockerfile 与 nginx 配置。这套脚本的定位是「快速体验依赖关系」，不是可直接照抄的生产部署链。

---

## 🏗️ 核心能力详解

### ★ 低代码运行时（`enlev-module-infra`）

上游只有代码生成器（产出 Java/Vue 源码，脱离平台运行）。本项目的低代码是**运行时解释 JSON 产物**，一条业务功能从零到能用要走五段：

| # | 阶段 | 干什么 | 关键类 |
| --- | --- | --- | --- |
| 1 | **数据模型** | 在线建物理表，DDL **不可回滚**，执行日志留档 | `DataModelServiceImpl` → `DdlExecutor` |
| 2 | **表单设计** | 设计器拖出表单，发布 JSON 产物（`@Transactional` 六步，逐列核对物理表） | `FormDesignServiceImpl#publish` |
| 3 | **建菜单** | 发布只返回 `MenuConfig`，由前端调 `/system/menu/create` 再回调 `bind-menu`，落 `infra_form_design_menu`（1 菜单 + 7 按钮） | — |
| 4 | **派生权限** | 事件驱动登记资源与槽位：`FormDesignPublishedEvent`（同步、同事务）→ 五步登记 `sys_resource` 的 `DATASET/COLUMN/FIELD` 与 `sys_slot_mapping` | `DatasetResourceServiceImpl#register` |
| 5 | **表单运行时** | 读产物拼原生 SQL，叠加行过滤与字段裁剪 | — |

| 数据模型：在线建表 | 表单设计器：控件库 + 画布 + 配置面板 |
| --- | --- |
| ![数据模型](.image/lowcode-model.jpeg) | ![表单设计器](.image/lowcode-design.jpeg) |

| 首次发布：需要选择上级菜单 | 表单运行时：发布完直接能用的列表页 |
| --- | --- |
| ![首次发布](.image/lowcode-publish.jpeg) | ![表单运行时](.image/lowcode-runtime.jpeg) |

段与段之间**只通过数据库表和 Spring 事件耦合**，没有跨模块方法调用。

另有三块配套能力：

* **数据接口** —— 把一段 SQL / JSON / HTTP 变成可调用的取数端点，带在线测试面板与版本管理。🔴 注意它**完全没有行级权限**，这是[让 AI 助手安全读写业务数据](https://doc.enlev.cn/guide/05-scene/ai-safe-data)专门演示的一个坑。
* **门户** —— 首页看板布局协议与发布，24 栏画布，预览按登录身份取数。
* **取号管理** —— 业务单据编号生成与并发安全，带模拟取号测试与出号日志。

| 数据接口：SQL 编辑区 + 表结构树 + 内置变量 | 门户设计器 | 取号管理 |
| --- | --- | --- |
| ![数据接口](.image/data-interface.jpeg) | ![门户设计器](.image/portal.jpeg) | ![取号管理](.image/bill-template.jpeg) |

### ★ 三层权限体系（`enlev-module-system`）

上游只有 `system_role_menu` 加一个 `@DataScope`。本项目自研了 `sys_` 前缀 7 张表、决策引擎、行级规则、字段模式、记录共享与权限诊断页：

| 层 | 判什么 | 产物 | 入口 |
| --- | --- | --- | --- |
| **功能权限** | 能不能调这个接口 | boolean | `GrantDecisionEngine#explain` |
| **行级** | 这个接口能查出哪些行 | 一段 SQL 条件 | `DataRowFilterResolver` |
| **列 / 字段级** | 查出来的行里哪些列能看、能改 | `EDITABLE / READONLY / HIDDEN` | `PermissionFieldCrop` |

判定顺序是「主体闭包 → 资源祖先链（物化路径）→ 全局 DENY > 上下文 DENY > 上下文 ALLOW > 全局 ALLOW → 回落 `sys_resource.default_effect`」。

🔴 **三层不共享判定结果**：配了 `query` 的 ALLOW 不等于能看到任何一行数据。下面两张图是同一个接口、同一段代码，管理员看到 8 行含「联系邮箱」列，行级权限用户只看到 2 行、整列消失：

| 租户管理员视角：8 条、含「联系邮箱」列 | 行级权限用户视角：2 条、联系邮箱整列消失 |
| --- | --- |
| ![管理员视角](.image/rowperm-admin.jpeg) | ![受限视角](.image/rowperm-user.jpeg) |

字段级同样独立判定 —— 下图是受限视角打开编辑弹窗：**联系手机只读、法人证件号整个字段不出现**。

![字段裁剪：只读与隐藏](.image/field-crop.jpeg)

新旧两套并存，开关在 `enlev.permission` 下，当前 `application.yaml` 里 `grant-enabled: true`、`collapse-enabled: true`（注意 `PermissionProperties` 的**默认值与 yaml 不一致，以 yaml 为准**）。

🔴 **行权限在拿不到 `userId` 时是放行的**，字段权限同样，两者都只打一条 warn。给 agent 开一条直连 Service 的口子等于绕过行权限 —— 这正是「只走 `api/`」这条架构约束存在的原因。

**权限诊断页**是这套体系的配套工具：权限失效大多**不报错**（资源没登记、规则没挂、动作词写错），诊断页把「症状 → 根因 → 去哪查」摊开成可查的路径。

| 资源树授权：角色 → 资源 × 动作 × 效果 | 权限诊断：症状 → 根因 → 去哪查 |
| --- | --- |
| ![资源树授权](.image/grant-tree.jpeg) | ![权限诊断](.image/permission-diag.jpeg) |

### ★ Agent 模块（`enlev-module-agent`）

整个模块自研，上游没有对应物。**独立成模块而不是并进 `enlev-module-ai`**，理由写在 `enlev-module-agent/pom.xml` 的 `<description>` 里：ai 模块的提交全部来自上游且仍在活跃维护，agent 代码若与它同目录交织，每次 merge 都要人工判断。

| 子域 | 包 | 内容 |
| --- | --- | --- |
| 执行内核 | `framework/agent/core/engine` | 基于 spring-ai-alibaba-graph-core 的有状态图引擎：`compiler` / `dsl` / `executor` / `context` / `io` / `trace` / `trigger` |
| Agent 循环 | `core/loop`、`core/react`、`core/chat` | ReAct 循环与对话编排 |
| Plan 与人工确认 | `core/plan`、`service/plan` | 写操作前先出 Plan 预览，用户确认后才执行（HITL） |
| 工具体系 | `core/tool`、`tool/impl` | 八类内置工具：`datainterface` / `datamodel` / `diagnostic` / `doc` / `explain` / `form` / `formdata` / `process` |
| 权限网关 | `core/gateway`、`core/security`、`core/validate` | 工具调用前过权限与入参校验；Webhook 匿名入口带限流与载荷净化 |
| 计量与配额 | `dal/*/usage`、`dal/*/quota`、`job` | 用量看板、配额闸门、计量日志保留期清理 |
| 配置面 | `framework/agent/config` | 8 个 `@ConfigurationProperties`：`AgentChat/Intent/Loop/Plan/Sanitize/Usage/Webhook/Doc` |

脚本节点用 GraalJS 沙箱执行用户脚本。16 张 `agent_*` 表与 16 个 `*DO.java` 严格 1:1。

🔴 该模块在自己 pom 里用 `spring-ai-bom` **本地钉住** Spring AI 版本（1.1.8），以覆盖 `spring-ai-alibaba-graph-core:1.1.2.2` 传递进来的 1.1.2 —— **是刻意为之，不要「修正」**。

**AI 助手是这套内核的用户界面**：流式对话、推理过程可展开、知识引用可点到手册原文分段。

![智能助手：一次完整问答](.image/agent-assistant.jpeg)

**写操作走 Plan + 人工确认**，不是「AI 说干就干」。下面两图是同一句「帮我建一张样品登记表」的现场：AI 先把需求拆成一串节点，再给出草稿卡（状态「待确认」+ 变更预演清单，标明哪些操作不可逆），用户点「确认并运行」才落地。

| 规划中：把需求拆成一串工具调用 | 规划完成：草稿卡「待确认」+ 9 个节点 |
| --- | --- |
| ![规划中](.image/agent-plan.jpeg) | ![草稿卡](.image/agent-hitl.jpeg) |

**工作流编辑器**是同一套引擎的手动入口：13 种节点类型、设计期体检、影响面面板（变更清单带预演标签与前后值）、版本管理与 DSL 对比、执行历史与画布回放。

![工作流编辑器](.image/agent-workflow.jpeg)

🔴 **AI 不绕过权限**。下图是 `docsales`（行级权限用户）问同一个问题，AI 只读到 2 条 —— 行级权限对 AI 同口径生效，靠的是权限网关而不是提示词：

![AI 读数据同样受行级权限约束](.image/agent-safe.jpeg)

**内置知识库**：AI 助手有一个「平台产品手册（AI 助手内置）」知识库，语料是手册仓库 `xpy-blog/docs` 的 markdown 源。`enlev.agent.doc.root-path` **必须显式配置**（如 `C:/code/xpy-blog/docs`），留空则同步接口直接报错（`AGENT_DOC_ROOT_PATH_MISSING`）；`base-url` 默认 `https://doc.enlev.cn`，用于把相对路径映射成可点链接。同步走诊断端点 `POST /doc-sync`，配 `doc-sync-plan` / `doc-sync-status` / `doc-sync-verify` 三个查询端点，**刻意不做定时 job**（语料只随版本变）。

### AI 域（`enlev-module-ai`）

模型接入基于 Spring AI：OpenAI、Azure OpenAI、Anthropic、DeepSeek、Ollama、Stability AI、DashScope（通义）。`application.yaml` 的 `enlev.ai.*` 下另有 Gemini、豆包、混元、硅基流动、讯飞星火、百川、文心一言、智谱、MiniMax、Moonshot、阶跃星辰、Grok、Midjourney、Suno 与联网搜索的开关与密钥位（默认 `enable` 的一半是关的，按需打开并配 `*_API_KEY` 环境变量）。向量库支持 Qdrant / Redis / Milvus，文档解析用 Tika，并暴露 MCP Server（webmvc）与 MCP Client。

### 工作流（`enlev-module-bpm`）

Flowable 8，`database-schema-update: true`、`history-level: audit`、`check-process-definitions: false`（禁用 `resources/processes` 自动部署）。前端提供两套设计器：bpmn-js 的 BPMN 设计器，与简化版 `SimpleProcessDesignerV2`（`src/views/bpm/simple/`）；发布时 SIMPLE 树被编译成 BPMN、条件编译成 JUEL 表达式。

| SIMPLE 设计器：发起人 → 部门审批 → 抄送财务 → 结束 | BPMN 设计器：bpmn-js 画布 + 属性面板 |
| --- | --- |
| ![SIMPLE 设计器](.image/bpm-simple.jpeg) | ![BPMN 设计器](.image/bpm-bpmn.jpeg) |

---

## 🛠️ 工程约定（改代码前必读）

1. 🔴 **模块是扁平 jar，没有 `-api` / `-biz` 拆分** —— 这是与上游最大的结构差异。`api` 只是同一构件里的一个 package。标准分层：

   ```
   enlev-module-<x>/src/main/java/cn/enlev/ainb/module/<x>/
     api/ controller/ convert/ dal/{dataobject,mysql}/ enums/ framework/ job/ mq/ service/ util/
   ```

   代码生成器模板（`enlev-module-infra/src/main/resources/codegen/`，106 个 `.vm`）已按扁平结构写好；把上游的拆分方式「改回来」会直接破坏代码生成与编译。

2. 🔴 **改了代码生成模板必须重新打包**：`.vm` 嵌在 `BOOT-INF/lib/enlev-module-infra-*.jar` 内，由 `CodegenEngine` 从 classpath 读，改完刷新页面不生效。只改 infra 时可以 `mvn package -pl enlev-module-infra,enlev-server -am -DskipTests` 省时间。

3. **判断某功能是上游自带还是本项目定制**，看 [内置功能](#-内置功能) 的 ★ 标记与「核心能力详解」一节，不要凭对 yudao 的记忆下结论。

4. **两个仓库都没有 `docs/` 目录**，代码注释里引用的 `docs/*.md` 已不存在，别去找。手册语料在独立的 `xpy-blog` 仓库，通过 `enlev.agent.doc.root-path` 指过去。

5. **产物纪律**：`_logs/`、`_evidence/`、`target/`、`token.txt` 一律不进 git。**永远不要用 `git add -A` / `git add .`**，按文件名逐个 add —— `_logs/` 里的后端日志原样包含匿名 webhook 打进来的完整请求体，其中可能有用于注入实测的不可信载荷，误入库等于把提示注入样本永久写进 git 历史。

6. **提交信息格式**（非标准，照抄）：`type（范围）：中文描述`，用**全角括号与全角冒号**。type 取 `feat` / `fix` / `refactor` / `chore` / `docs`，范围用中文（如 `系统`、`平台`、`表单`）。

---

## 📦 构建、测试与部署

### 构建

```bash
mvn clean package -DskipTests
```

产物 `enlev-server/target/enlev-server.jar`（`finalName` 固定为 artifactId，**不带版本号**，≈325 MB 胖 jar，`BOOT-INF/lib` 下 531 个依赖）。同目录的 `.jar.original` 是 repackage 前的瘦 jar，**不要部署它**。

胖的原因：GraalVM 三件套（`js-language` + `icu4j` + `truffle-api`）合计约 54 MB，是 Agent 模块跑 JS 脚本节点的既有依赖，不要为了瘦身去 exclude。

🔴 `mvn clean` 会被正在运行的 jar 卡住（Windows 下文件占用），先停进程。

### 测试

```bash
mvn test                                    # 全量
mvn -pl enlev-module-system -am test        # 单模块
```

JUnit 5 + surefire 3.5.3。四个基类在 `enlev-framework/enlev-spring-boot-starter-test`：

| 基类 | 用途 | 依赖 |
| --- | --- | --- |
| `BaseDbUnitTest` | 验 SQL 真的能跑（分页、逻辑删除、`updateStrategy`），其他模块 Service 用 `@MockBean` 打桩 | H2 内存库 + 真 Mapper，profile `unit-test`，需 `src/test/resources/sql/{create_tables.sql,clean.sql}` |
| `BaseMockitoUnitTest` | 只验编排与分支，启动快一个数量级 | 纯 Mockito |
| `BaseRedisUnitTest` | 缓存与限流 | jedismock 内嵌 16379 |
| `BaseDbAndRedisUnitTest` | 上面两者都要 | H2 + 内嵌 Redis |

还有一类**源码扫描式守卫**：不跑业务代码，读 `.java` / `.ts` 原文做正则断言，把「约定」变成「撞红」。典型是 `AgentArchitectureTest`（模块边界与 `api/` 约束）与 `CommentLineRefBanTest`（禁止注释里写行号引用）。

🔴 `enlev-module-agent` **没有** `src/test/resources/application-unit-test.yaml`，其 161 个测试类绝大多数是纯 Mockito；要在那里加 DB 测试得先补这份配置。新增表时也要记得给 `enlev-module-{system,infra,bpm}` 补 H2 的两份 SQL，否则报错会指向别处。

### 部署

```bash
java -jar enlev-server/target/enlev-server.jar --spring.profiles.active=prod
```

🔴 **`application.yaml` 里 `spring.profiles.active` 硬编码 `local`**，忘传参数就会去连 `127.0.0.1` 的库。`application-prod.yaml` 目前是 local 的近似复制品，上线前**逐项**过这张表：

| 配置项 | 当前 prod 的值 | 必须做什么 |
| --- | --- | --- |
| `spring.datasource...master.url` / `username` / `password` | `127.0.0.1:3306/ruoyi-vue-pro`，`root` / `123456` | 换成真实库与账号 |
| `spring.data.redis` | `127.0.0.1:6379`，`password` 注释掉 | 换地址并**打开密码** |
| `spring.datasource.druid.stat-view-servlet` | `enabled: true`、`allow` 空（放行所有 IP）、`login-username` / `login-password` **均为空** | 🔴 无口令且对所有 IP 开放的 Druid 控制台。要么关掉，要么配 `allow` 白名单 + 口令 |
| `enlev.security.mock-enable` | `false` | **必须保持 `false`**（见「确认配置」的 🔴 说明） |
| `enlev.captcha.enable` | `false`（注释还写着「本地环境」） | 生产按需打开，同时注意前端 `.env.prod` 的 `VITE_APP_CAPTCHA_ENABLE` |
| `enlev.pay.*-notify-url` | 上游演示用的 `yutou.mynatapp.cc` | 换成自己的回调域名 |
| `enlev.web.admin-ui.url` | 继承 `application.yaml` 的 `http://dashboard.enlev.cn` | 换成实际后台地址 |
| `enlev.agent.doc.root-path` | 未配置 | 要用 AI 助手内置知识库就必须配，指向手册仓库的 `docs` 目录 |
| `server.port` | `48080`（每个 profile 各写一份） | 按需调整，并同步前端反代 |

前端生产包发的是**同源相对路径** `/admin-api/...`，所以 nginx 必须把 `/admin-api/` 反代到后端：

```nginx
location /admin-api/ {
    proxy_pass http://127.0.0.1:48080/admin-api/;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_buffering off;        # AI 对话与工作流走 SSE，默认缓冲会让流式输出攒到结束才吐
    proxy_read_timeout 600s;
}
```

`proxy_buffering off` 不是可选优化：不关的话用户看到的是「转圈很久然后一次性刷出一大段」。

`script/jenkins/Jenkinsfile` 与 `script/shell/deploy.sh` 是上游带来的示例流水线，路径与凭据都要按自己的环境重写，不要直接照抄。

---

## 🐷 演示图

完整截图（316 张，含五个视角对照）在 <https://doc.enlev.cn/guide/>。

### 低代码：从建表到能用

| 模块 | biu | biu | biu |
| --- | --- | --- | --- |
| 数据模型 & 表单设计 | ![数据模型](.image/lowcode-model.jpeg) | ![表单设计器](.image/lowcode-design.jpeg) | ![发布](.image/lowcode-publish.jpeg) |
| 运行时 & 数据接口 | ![表单运行时](.image/lowcode-runtime.jpeg) | ![数据接口](.image/data-interface.jpeg) | ![取号管理](.image/bill-template.jpeg) |
| 门户 & 首页 | ![门户设计器](.image/portal.jpeg) | ![后台首页](.image/home.jpeg) | ![登录页](.image/login.jpeg) |

### 权限：三层各自独立判定

| 模块 | biu | biu | biu |
| --- | --- | --- | --- |
| 行级 & 字段级 | ![管理员视角](.image/rowperm-admin.jpeg) | ![受限视角](.image/rowperm-user.jpeg) | ![字段裁剪](.image/field-crop.jpeg) |
| 授权 & 诊断 | ![资源树授权](.image/grant-tree.jpeg) | ![权限诊断](.image/permission-diag.jpeg) | - |

### AI 与 Agent

| 模块 | biu | biu | biu |
| --- | --- | --- | --- |
| 智能助手 | ![智能助手](.image/agent-assistant.jpeg) | ![规划中](.image/agent-plan.jpeg) | ![草稿卡 HITL](.image/agent-hitl.jpeg) |
| 工作流 & 权限网关 | ![工作流编辑器](.image/agent-workflow.jpeg) | ![AI 受行权限约束](.image/agent-safe.jpeg) | - |

### 工作流程

| 模块 | biu | biu |
| --- | --- | --- |
| 流程设计 | ![SIMPLE 设计器](.image/bpm-simple.jpeg) | ![BPMN 设计器](.image/bpm-bpmn.jpeg) |

---

## 🧭 常见坑速查

| 现象 | 原因与处置 |
| --- | --- |
| `-pl enlev-module-im` 报「Could not find the selected project」 | 该模块在根 pom 里被注释掉，不在 reactor（见「技术栈 → 模块」） |
| jar 起来了但连的是本地库 | `spring.profiles.active` 硬编码 `local`，必须显式传 `--spring.profiles.active=prod`（见「部署」） |
| 启动报 Redis 连接失败 | `spring.cache.type: REDIS` 是硬依赖，没有降级路径，先把 Redis 起起来 |
| 改了 `codegen/*.vm` 不生效 | 模板在 jar 内，必须重新 `mvn package` 并重启（见「工程约定」第 2 条） |
| 新增表后单测报奇怪的建表错误 | 忘了补 H2 的 `create_tables.sql` / `clean.sql`（见「测试」） |
| 页面一切正常但行级过滤没生效 | 权限资源没登记（`sys_resource`），这类失败**不报错**；去权限诊断页查 |
| AI 助手答不出平台使用问题 | `enlev.agent.doc.root-path` 没配，或配了但没跑 `doc-sync` |
| `mvn clean` 卡住 | 正在运行的 jar 占着文件，先停进程 |
| agent 里 Spring AI 版本变成 1.1.2 | 该模块 pom 的 `spring-ai-bom` 钉版被删了，那是刻意为之，别改 |
| 用超管账号测不出任何权限问题 | 超管在决策引擎前就短路放行了，换 `docadmin` / `docsales` / `salesman01` |

---

## 📚 文档

产品手册与开发手册部署在 <https://doc.enlev.cn>（源在独立仓库 `xpy-blog`，VitePress 静态站，构建后无任何服务端依赖）：

| 想了解 | 去哪 |
| --- | --- |
| 用演示账号登录、认识界面四大区域 | 使用手册 [快速开始](https://doc.enlev.cn/guide/quick-start) |
| 界面上每个菜单怎么用（含截图与五个视角对照） | 使用手册 `01-system` ~ `04-ai` |
| 从零搭一个应用 / 配行级权限 / 表单接审批流 / 让 AI 安全读写数据 | 使用手册 [场景教程](https://doc.enlev.cn/guide/05-scene/build-app) |
| 六个端到端实操案例（含「一句话建一张能用的表单」） | 使用手册 [场景案例](https://doc.enlev.cn/guide/06-case/) |
| 本地把前后端跑起来 | 开发手册 [环境准备与启动](https://doc.enlev.cn/develop/00-intro/setup) |
| 后端架构、模块依赖、数据库约定 | 开发手册 `00-intro/{backend-architecture,database}` |
| 低代码全链路（建模 / 表单 / 接口 / 门户 / 取号） | 开发手册 `01-lowcode/` |
| 权限体系（授权决策 / 行过滤 / 字段模式 / 诊断） | 开发手册 `02-permission/` |
| Agent 架构（工具 / ReAct / Plan HITL / 工作流 / 安全 / 计量） | 开发手册 `03-agent/` |
| 上游各域怎么改 | 开发手册 `04-upstream/` |
| 构建部署、新增功能端到端、测试规范、坑位索引 | 开发手册 `05-practice/` |

上游文档：<https://doc.iocoder.cn>（芋道 ruoyi-vue-pro）。

---

## 🙏 鸣谢

启凌智搭不是从零写出来的。它站在三个优秀的开源项目肩膀上，我们对上游作者的工作抱有真诚的敬意 —— 没有他们的开源，就没有本项目的起点。

### [ruoyi-vue-pro](https://gitee.com/zhijiantianya/ruoyi-vue-pro) · 芋道源码

本仓库的**后端底座**。芋道源码以开发者为中心，把 Spring Boot 多模块架构、多租户、工作流、支付、商城、CRM、ERP、AI 大模型等一整套企业级能力做成了全部开源、可 100% 免费使用的快速开发平台，代码整洁、注释详尽、单元测试覆盖扎实。

启凌智搭在此之上做了整体改名（`cn.iocoder.yudao` → `cn.enlev.ainb`、`yudao-` → `enlev-`）与三块自研扩展（低代码运行时、ABAC 三层权限、Agent 模块），并把模块结构从 `-api` / `-biz` 拆分改为扁平 jar。**上游的 system / infra / bpm / ai 四个域至今仍在活跃维护，我们持续从中受益。** 感谢 [芋道源码](https://gitee.com/zhijiantianya) 与 ruoyi-vue-pro 全体贡献者。

### [yudao-ui-admin-vue3](https://gitee.com/yudaocode/yudao-ui-admin-vue3) · 芋道源码

本项目的**前端底座**（见兄弟仓库 `ainb-ui-admin-vue3`）。它基于 Vue 3 + Vite + Element Plus 提供了一套完整的管理后台前端方案：动态路由与按钮级权限、多租户切换、完善的国际化、二次封装的通用组件与 hooks、丰富的业务示例。启凌智搭的资源授权页、低代码设计器、Agent 对话界面都建在这套骨架之上。感谢 yudao-ui-admin-vue3 全体贡献者。

### [form-create](https://github.com/xaboy/form-create) · xaboy

本项目表单设计器与运行时的**渲染引擎**。form-create 是一个用 JSON 驱动表单生成与渲染的开源库，配套 [form-create-designer](https://github.com/xaboy/form-create-designer) 提供可视化设计器 —— 这正是「拖拽即设计」能成立的底层原因。

启凌智搭没有把它当 npm 依赖装，而是把 `v3.2.38` 的**源码副本** vendored 进前端仓库的 `src/lib/{form-create,form-designer}/`，并在其外围做了大量适配（自研控件、字段映射一键生成、设计期体检、列表设计、逻辑与扩展）。之所以选源码副本而不是依赖，是为了能在不 fork 上游包的前提下深度改造渲染层；**代价是我们承诺这两个目录与上游保持零 diff**，所有定制都写在外围，升级流程与 copy 白名单记录在 `src/lib/form-create/VENDOR.md`。感谢 [xaboy](https://github.com/xaboy) 与 form-create 社区的长期维护。

### 其他开源组件

本项目还依赖 Spring Boot、Spring AI、Spring AI Alibaba、Flowable、MyBatis Plus、Redisson、GraalVM、Vue、Vite、Element Plus、Pinia、UnoCSS、bpmn-js、ECharts、Monaco Editor 等大量第三方开源组件。各组件按其原始许可协议授权，完整协议文本与版权声明见 [`licenses/`](./licenses) 目录与 [THIRD-PARTY-NOTICES.md](./THIRD-PARTY-NOTICES.md)。

---

## 📄 许可证

本项目以 **[MIT 协议](./LICENSE)** 开源，Copyright (c) 2026 启凌智搭。

个人与企业可 100% 免费使用，可自由复制、修改、分发，也可用于商业用途。本项目派生自上游 MIT 项目并内嵌 MIT 协议的第三方源码副本，完整归属见 [🙏 鸣谢](#-鸣谢)。

[THIRD-PARTY-NOTICES.md](./THIRD-PARTY-NOTICES.md) 按**产品整体**口径维护，因此也列了 Element Plus、Vue 等前端侧组件；各组件一律按其原始许可协议授权。
