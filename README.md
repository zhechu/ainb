# 启凌智搭 · 后端服务（ainb）

**AI 原生低代码平台**的后端：Java 17 + Spring Boot 3.5 + Maven 多模块单体。根 pom 聚合 8 个一级模块（`enlev-framework` 下再分 15 个子模块）、143 个 `@RestController`、约 40 万行 Java；464 个测试类、5450 个测试方法（2026-10-20 实测）。

在上游芋道底座之上，本仓库增加了三块**自研**能力：

| 能力 | 一句话 | 代码位置 |
| --- | --- | --- |
| ★ 低代码运行时 | 在线建表 → 配表单 → 挂菜单 → 派生权限 → 运行时解释 JSON 产物，不生成源码 | `enlev-module-infra` |
| ★ ABAC 三层权限 | 功能 / 行 / 字段三层各自独立判定，`sys_*` 7 张表 + 决策引擎 + 权限诊断 | `enlev-module-system` |
| ★ Agent 模块 | 工具体系、ReAct 循环、Plan 预览确认、图式工作流引擎、权限网关、用量计量 | `enlev-module-agent` |

配套仓库：前端 `ainb-ui-admin-vue3`（Vue 3 + Vite + Element Plus），文档站 `xpy-blog`（VitePress，使用手册 79 页 + 开发手册 40 页）。**本 README 只讲后端怎么跑起来、代码怎么组织**；界面上每个菜单怎么用、二开的端到端流程，都在文档站里。

> **上游与改名**：本仓库派生自 [ruoyi-vue-pro](https://gitee.com/zhijiantianya/ruoyi-vue-pro)（MIT，Copyright (c) 芋道源码），已整体改名——包名 `cn.iocoder.yudao` → `cn.enlev.ainb`，构件前缀 `yudao-` → `enlev-`，产品名「启凌智搭」。仓库里残留的上游文档与 `yudao` 字样**只作参考，不要把命名改回去**。协议见文末 [许可证](#8-许可证)。

## 模块地图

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

🔴 **`enlev-module-im` 不在 reactor 里**——根 `pom.xml:19` 把它注释掉了，`-pl enlev-module-im` 必然报「Could not find the selected project in the reactor」。目录残留是历史遗留，不要顺手「修好」它。

模块依赖是**单向**的：`agent → {ai, infra, bpm, system}`，且只调它们的 `api/` 包；没有任何模块反向依赖 agent（由 `AgentArchitectureTest#testOnlyDependOnApiLayer` 钉住）。agent 因此是严格的叶子模块。

---

## 1. 技术栈

| 领域 | 选型 | 版本 |
| --- | --- | --- |
| 语言 / 运行时 | Java | 编译目标 **17**（`eclipse-temurin:21-jre` 实测可跑） |
| 应用框架 | Spring Boot | 3.5.15 |
| 持久层 | MyBatis-Plus + mybatis-plus-join | 3.5.16 / 1.5.7 |
| 多数据源 | dynamic-datasource + Druid | 4.5.0 / 1.2.28 |
| 缓存 | Redisson（`spring.cache.type: REDIS`，**硬依赖**） | 4.6.1 |
| 工作流 | Flowable | 8.0.0 |
| AI | Spring AI + spring-ai-alibaba-graph-core | 1.1.8 / 1.1.2.2 |
| 脚本沙箱 | GraalVM `polyglot` + `js`（工作流 script 节点） | 24.1.2 |
| 定时任务 | Quartz | 随 Boot |
| 接口文档 | springdoc-openapi + knife4j | 2.8.17 / 4.5.0 |
| 对象映射 | MapStruct + Lombok | 1.6.3 / 1.18.46 |
| 工具库 | Hutool 5 | 5.8.46 |

版本全部由 `enlev-dependencies/pom.xml` 统一管理，业务模块不写版本号。根 pom 用 `flatten-maven-plugin` 展开 `${revision}`，改版本号只改根 pom 一处（当前 `2026.07-SNAPSHOT`）。

---

## 2. 快速开始

### 2.1 前置条件

| 组件 | 要求 | 说明 |
| --- | --- | --- |
| JDK | 17+ | 根 `pom.xml` 的 `<java.version>17</java.version>` |
| Maven | 3.6+ | **仓库没有 `mvnw`**，只能用 PATH 上的 `mvn` |
| MySQL | 8.x | 库名必须是 `ruoyi-vue-pro`（`application-local.yaml` 里写死） |
| Redis | 6+ | 没有 Redis 起不来，`spring.cache.type: REDIS` 是硬依赖 |

**不需要**装的东西（容易白折腾）：Nacos（全仓 pom 零命中）、XXL-Job（用的是 Quartz，且 local profile 直接 `exclude` 了 `QuartzAutoConfiguration`）、RocketMQ / Kafka（WebSocket `sender-type: local`）、对象存储（infra 文件服务可用本地磁盘或数据库）。

### 2.2 初始化数据库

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

### 2.3 确认配置

配置在 `enlev-server/src/main/resources/`：`application.yaml`（公共）+ `application-{local,dev,prod}.yaml` + `logback-spring.xml`。`application.yaml` 里 `spring.profiles.active: local`，本地开发只看 `application-local.yaml`。

| 配置项 | local 的值 |
| --- | --- |
| `server.port` | `48080`（**不在 `application.yaml`**，三个 profile 各写一份） |
| `spring.datasource.dynamic.datasource.master.url` | `jdbc:mysql://127.0.0.1:3306/ruoyi-vue-pro?...` |
| `spring.datasource.dynamic.datasource.slave` | `lazy: true`，不连也不报错 |
| `spring.data.redis` | `127.0.0.1:6379` / `database: 0`，`password` 行是注释掉的 |

local profile 另外关掉了图片验证码（`enlev.captcha.enable: false`）与访问日志（`enlev.access-log.enable: false`），并设 `demo: false`。`root/123456` 是**本地演示库**的口令，不要照抄到生产。

🔴 **模拟登录 `enlev.security.mock-enable` 在 local 也是 `false`**，别为了省事打开：开着等于「`Authorization: test1` 即超管」，任何打到 48080 的请求都能冒充任意用户，而本地服务常被局域网内其他机器访问。真要模拟登录，先把 `mockSecret` 改成不可猜的值再临时打开（配置文件里的 🔴 注释写了完整理由）。

### 2.4 启动

IDE 里直接跑主类 `enlev-server/src/main/java/cn/enlev/ainb/server/EnlevServerApplication.java`。命令行：

```bash
mvn -pl enlev-server -am -DskipTests spring-boot:run
```

只想验证某一层能不能编过，用增量编译（`-pl <模块> -am` 会连带编译它依赖的上游模块）：

```bash
mvn -q -pl enlev-module-system -am -DskipTests compile
```

### 2.5 验证跑通了

| 检查 | 命令 / 地址 | 期望 |
| --- | --- | --- |
| 后端活着 | `curl -s http://127.0.0.1:48080/admin-api/system/auth/get-permission-info` | `{"code":401,"msg":"账号未登录"}`——401 说明服务通了，只是没带 token |
| 接口文档 | <http://127.0.0.1:48080/doc.html> | knife4j 页面，HTTP 200 |
| 全链路 | 起前端后访问 <http://localhost>，`admin / admin123` 登录 | 进首页，左侧菜单完整 |

接口路径前缀：管理端 `/admin-api`，用户端 `/app-api`。knife4j 的分组按模块的 `GroupedOpenApi` bean 划分，现有 `ai` / `all` / `bpm` / `infra` / `system` 五组——**没有 `agent` 分组**，agent 的接口在 `all` 里。

### 2.6 Docker

`script/docker/docker-compose.yml` 定义了四个服务：`mysql:8`、`redis:6-alpine`、`enlev-server`（后端）、`enlev-admin`（前端），配合 `docker.env` 与 `script/docker/Docker-HOWTO.md` 使用；`enlev-server/Dockerfile` 基于 `eclipse-temurin:21-jre`，暴露 48080，`JAVA_OPTS` 可用 `-e` 覆盖。

🔴 `Docker-HOWTO.md` 里提到的 `script/docker/ainb-ui-admin/`（含 `nginx.conf`）**在仓库中不存在**，前端镜像需要自己补 Dockerfile 与 nginx 配置。这套脚本的定位是「快速体验依赖关系」，不是可直接照抄的生产部署链。

---

## 3. 核心能力

### 3.1 ★ 低代码运行时（`enlev-module-infra`）

上游只有代码生成器（产出 Java/Vue 源码，脱离平台运行）。本项目的低代码是**运行时解释 JSON 产物**，一条业务功能从零到能用要走五段：

1. **数据模型**建物理表（`DataModelServiceImpl` → `DdlExecutor`，DDL **不可回滚**）；
2. **表单设计**发布 JSON 产物（`FormDesignServiceImpl#publish`，`@Transactional` 六步，逐列核对物理表）；
3. **建菜单**：发布只返回 `MenuConfig`，由前端调 `/system/menu/create` 再回调 `bind-menu`，落 `infra_form_design_menu`（1 菜单 + 7 按钮）；
4. **派生权限**：`FormDesignPublishedEvent`（同步、同事务）→ `DatasetResourceServiceImpl#register` 五步，登记 `sys_resource` 的 `DATASET/COLUMN/FIELD` 与 `sys_slot_mapping`；
5. **表单运行时**读产物拼原生 SQL，叠加行过滤与字段裁剪。

另有**数据接口**（把一段 SQL / JSON / HTTP 变成可调用的取数端点，注意它**完全没有行级权限**）、**门户**（首页看板布局协议与发布）、**取号管理**（业务单据编号生成与并发安全）。段与段之间只通过数据库表和 Spring 事件耦合，没有跨模块方法调用。

### 3.2 ★ 三层权限体系（`enlev-module-system`）

上游只有 `system_role_menu` 加一个 `@DataScope`。本项目自研了 `sys_` 前缀 7 张表、决策引擎、行级规则、字段模式、记录共享与权限诊断页：

| 层 | 判什么 | 产物 | 入口 |
| --- | --- | --- | --- |
| 功能权限 | 能不能调这个接口 | boolean | `GrantDecisionEngine#explain` |
| 行级 | 这个接口能查出哪些行 | 一段 SQL 条件 | `DataRowFilterResolver` |
| 列 / 字段级 | 查出来的行里哪些列能看、能改 | `EDITABLE / READONLY / HIDDEN` | `PermissionFieldCrop` |

判定顺序是「主体闭包 → 资源祖先链（物化路径）→ 全局 DENY > 上下文 DENY > 上下文 ALLOW > 全局 ALLOW → 回落 `sys_resource.default_effect`」。三层**不共享判定结果**：配了 `query` 的 ALLOW 不等于能看到任何一行数据。

新旧两套并存，开关在 `enlev.permission` 下，当前 `application.yaml` 里 `grant-enabled: true`、`collapse-enabled: true`（注意 `PermissionProperties` 的**默认值与 yaml 不一致，以 yaml 为准**）。

🔴 行权限在拿不到 `userId` 时是**放行**的，字段权限同样，两者都只打一条 warn。给 agent 开一条直连 Service 的口子等于绕过行权限——这正是「只走 `api/`」这条架构约束存在的原因。

### 3.3 ★ Agent 模块（`enlev-module-agent`）

整个模块自研，上游没有对应物。独立成模块而不是并进 `enlev-module-ai`，理由写在 `enlev-module-agent/pom.xml` 的 `<description>` 里：ai 模块的提交全部来自上游且仍在活跃维护，agent 代码若与它同目录交织，每次 merge 都要人工判断。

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

🔴 该模块在自己 pom 里用 `spring-ai-bom` **本地钉住** Spring AI 版本（1.1.8），以覆盖 `spring-ai-alibaba-graph-core:1.1.2.2` 传递进来的 1.1.2——**是刻意为之，不要「修正」**。

**内置知识库**：AI 助手有一个「平台产品手册（AI 助手内置）」知识库，语料是手册仓库 `xpy-blog/docs` 的 markdown 源。`enlev.agent.doc.root-path` **必须显式配置**（如 `C:/code/xpy-blog/docs`），留空则同步接口直接报错；`base-url` 用于把相对路径映射成可点链接。同步走诊断端点 `POST /doc-sync`，配 `doc-sync-plan` / `doc-sync-status` / `doc-sync-verify` 三个查询端点，**刻意不做定时 job**（语料只随版本变）。

### 3.4 AI 域（`enlev-module-ai`）

模型接入基于 Spring AI：OpenAI、Azure OpenAI、Anthropic、DeepSeek、Ollama、Stability AI、DashScope（通义）。`application.yaml` 的 `enlev.ai.*` 下另有 Gemini、豆包、混元、硅基流动、讯飞星火、百川、文心一言、智谱、MiniMax、Moonshot、阶跃星辰、Grok、Midjourney、Suno 与联网搜索的开关与密钥位（默认 `enable` 的一半是关的，按需打开并配 `*_API_KEY` 环境变量）。向量库支持 Qdrant / Redis / Milvus，文档解析用 Tika，并暴露 MCP Server（webmvc）与 MCP Client。

### 3.5 工作流（`enlev-module-bpm`）

Flowable 8，`database-schema-update: true`、`history-level: audit`、`check-process-definitions: false`（禁用 `resources/processes` 自动部署）。前端提供两套设计器：bpmn-js 的 BPMN 设计器，与简化版 `SimpleProcessDesignerV2`（`src/views/bpm/simple/`）。

---

## 4. 工程约定（改代码前必读）

1. 🔴 **模块是扁平 jar，没有 `-api` / `-biz` 拆分**——这是与上游最大的结构差异。`api` 只是同一构件里的一个 package。标准分层：

   ```
   enlev-module-<x>/src/main/java/cn/enlev/ainb/module/<x>/
     api/ controller/ convert/ dal/{dataobject,mysql}/ enums/ framework/ job/ mq/ service/ util/
   ```

   代码生成器模板（`enlev-module-infra/src/main/resources/codegen/`，106 个 `.vm`）已按扁平结构写好；把上游的拆分方式「改回来」会直接破坏代码生成与编译。

2. 🔴 **改了代码生成模板必须重新打包**：`.vm` 嵌在 `BOOT-INF/lib/enlev-module-infra-*.jar` 内，由 `CodegenEngine` 从 classpath 读，改完刷新页面不生效。只改 infra 时可以 `mvn package -pl enlev-module-infra,enlev-server -am -DskipTests` 省时间。

3. **判断某功能是上游自带还是本项目定制**，看第 3 节的 ★ 标记，不要凭对 yudao 的记忆下结论。

4. **两个仓库都没有 `docs/` 目录**，代码注释里引用的 `docs/*.md` 已不存在，别去找。手册语料在独立的 `xpy-blog` 仓库，通过 `enlev.agent.doc.root-path` 指过去。

5. **产物纪律**：`_logs/`、`_evidence/`、`target/`、`token.txt` 一律不进 git。**永远不要用 `git add -A` / `git add .`**，按文件名逐个 add——`_logs/` 里的后端日志原样包含匿名 webhook 打进来的完整请求体，其中可能有用于注入实测的不可信载荷，误入库等于把提示注入样本永久写进 git 历史。

6. **提交信息格式**（非标准，照抄）：`type（范围）：中文描述`，用**全角括号与全角冒号**。type 取 `feat` / `fix` / `refactor` / `chore` / `docs`，范围用中文（如 `系统`、`平台`、`表单`）。

---

## 5. 构建、测试与部署

### 5.1 构建

```bash
mvn clean package -DskipTests
```

产物 `enlev-server/target/enlev-server.jar`（`finalName` 固定为 artifactId，**不带版本号**，≈325 MB 胖 jar，`BOOT-INF/lib` 下 531 个依赖）。同目录的 `.jar.original` 是 repackage 前的瘦 jar，**不要部署它**。

胖的原因：GraalVM 三件套（`js-language` + `icu4j` + `truffle-api`）合计约 54 MB，是 AI 模块跑 JS 工具的既有依赖，不要为了瘦身去 exclude。

🔴 `mvn clean` 会被正在运行的 jar 卡住（Windows 下文件占用），先停进程。

### 5.2 测试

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

### 5.3 部署

```bash
java -jar enlev-server/target/enlev-server.jar --spring.profiles.active=prod
```

🔴 **`application.yaml` 里 `spring.profiles.active` 硬编码 `local`**，忘传参数就会去连 `127.0.0.1` 的库。`application-prod.yaml` 目前是 local 的近似复制品，上线前**逐项**过这张表：

| 配置项 | 当前 prod 的值 | 必须做什么 |
| --- | --- | --- |
| `spring.datasource...master.url` / `username` / `password` | `127.0.0.1:3306/ruoyi-vue-pro`，`root` / `123456` | 换成真实库与账号 |
| `spring.data.redis` | `127.0.0.1:6379`，`password` 注释掉 | 换地址并**打开密码** |
| `spring.datasource.druid.stat-view-servlet` | `enabled: true`、`allow` 空（放行所有 IP）、`login-username` / `login-password` **均为空** | 🔴 无口令且对所有 IP 开放的 Druid 控制台。要么关掉，要么配 `allow` 白名单 + 口令 |
| `enlev.security.mock-enable` | `false` | **必须保持 `false`**。开着的话 `Authorization` 头填 `mockSecret+userId` 就能以超管身份通过 `TokenAuthenticationFilter.mockLoginUser`，不要密码也不要 Redis token（该文件里的 🔴 注释写得很清楚） |
| `enlev.captcha.enable` | `false`（注释还写着「本地环境」） | 生产按需打开，同时注意前端 `.env.prod` 的 `VITE_APP_CAPTCHA_ENABLE` |
| `enlev.pay.*-notify-url` | 上游演示用的 `yutou.mynatapp.cc` | 换成自己的回调域名 |
| `enlev.web.admin-ui.url` | 继承 `application.yaml` 的 `http://dashboard.enlev.cn` | 换成实际后台地址 |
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

`script/jenkins/Jenkinsfile` 与 `script/shell/deploy.sh` 是上游带来的示例流水线，路径与凭据都要按自己的环境重写，不要直接照抄。

---

## 6. 文档

产品手册与开发手册在独立仓库 `xpy-blog`（VitePress 静态站，构建后无任何服务端依赖）：

| 想了解 | 去手册的哪一章 |
| --- | --- |
| 本地把前后端跑起来 | 开发手册 `00-intro/setup` |
| 后端架构、模块依赖、数据库约定 | 开发手册 `00-intro/{backend-architecture,database}` |
| 低代码全链路（建模 / 表单 / 接口 / 门户 / 取号） | 开发手册 `01-lowcode/` |
| 权限体系（授权决策 / 行过滤 / 字段模式 / 诊断） | 开发手册 `02-permission/` |
| Agent 架构（工具 / ReAct / Plan HITL / 工作流 / 安全 / 计量） | 开发手册 `03-agent/` |
| 上游各域怎么改 | 开发手册 `04-upstream/` |
| 构建部署、新增功能端到端、测试规范、坑位索引 | 开发手册 `05-practice/` |
| 界面上每个菜单怎么用 | 使用手册 `01-system` ~ `06-case` |

上游文档：<https://doc.iocoder.cn>（芋道 ruoyi-vue-pro）。

---

## 7. 许可证

本仓库以 **MIT 协议**发布，见 [LICENSE](./LICENSE)。

本项目派生自下列上游开源项目，二者均为 MIT 协议，Copyright (c) 芋道源码：

- [ruoyi-vue-pro](https://gitee.com/zhijiantianya/ruoyi-vue-pro)（后端底座）
- [yudao-ui-admin-vue3](https://gitee.com/yudaocode/yudao-ui-admin-vue3)（前端底座，见兄弟仓库）

第三方开源组件的清单见 [THIRD-PARTY-NOTICES.md](./THIRD-PARTY-NOTICES.md) 与 [`licenses/`](./licenses) 目录（含 form-create、form-create-designer、yudao-ui-admin-vue3 的协议原文）。该清单按**产品整体**口径维护，因此也列了 Element Plus、Vue 等前端侧组件；各组件一律按其原始许可协议授权。
