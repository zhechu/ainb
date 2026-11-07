# 表单契约的同步约定

本目录下有**两份**契约，同步方式完全一样。

## 两份文件

### 一、表单控件契约

| 角色 | 路径 |
|---|---|
| **规范副本**（改这份） | `ainb/enlev-module-infra/src/main/resources/form-design/form-widget-contracts.json` |
| 构建期副本 | `ainb-ui-admin-vue3/src/components/FormWidgets/contracts/form-widget-contracts.json` |

### 二、列格式化契约

| 角色 | 路径 |
|---|---|
| **规范副本**（改这份） | `ainb/enlev-module-infra/src/main/resources/form-design/cell-format-contracts.json` |
| 构建期副本 | `ainb-ui-admin-vue3/src/components/FormWidgets/contracts/cell-format-contracts.json` |

它声明「列表怎么显示、导出怎么导」。前端的 `listCell.ts` 与后端的
`ExportCellRenderer` 共用这一份 —— 各写各的话，前端改了某种格式化的行为、
导出那边不知道，表现是**列表显示正常、导出是另一套**，而界面上完全看不出来。

对应测试：
- 后端（守规范副本**自身**合法）：`mvn -pl enlev-module-infra test -Dtest=CellFormatContractRegistryTest`
- 前端（守两份副本**一致**）：`pnpm test:unit src/components/FormWidgets/contracts/contractSync.spec.ts`
  （在 `ainb-ui-admin-vue3` 仓根跑）。那条 spec 直接读两个仓的磁盘文件、比**解析后**的 JSON，
  不一致就列出差异路径（形如 `widgets[6].valueType: "array" => "string"`）并指回本文档。

⚠️ 它**比解析后的 JSON、不比字节**：前端那份工作副本是 CRLF、后端这份是 LF，比字节会**恒红**，
而恒红的守卫等于没有守卫——下一个人会把它加进忽略清单，真漂移反而混在里面过去了。
⚠️ 只检出了前端仓（同级没有 `ainb/`）时，两条比对是 **skip** 并打一行说明，**不是通过**；
文件里另有一条「前端副本自身是一份合法契约」的断言**永远跑**，免得整个 spec 一条断言都不执行却报绿。

两个仓库是独立的 git 仓库，没有共享的构建产物，因此契约以「一份规范 + 一份副本 + 一致性测试」的方式落地。

## 改契约的流程

1. 改后端的规范副本。
2. 原样复制到前端：
   ```bash
   cp ainb/enlev-module-infra/src/main/resources/form-design/form-widget-contracts.json \
      ainb-ui-admin-vue3/src/components/FormWidgets/contracts/form-widget-contracts.json
   ```
   ⚠️ **不要在前端直接编辑那份 JSON**——编辑了它就是规范副本，两边都变成「谁也不知道以哪份为准」。
3. 跑两侧测试：
   - 后端（规范副本自身合法）：`mvn -pl enlev-module-infra test -Dtest=WidgetContractRegistryTest`
     ⚠️ 别漏 `-am`：漏了会从 `C:\maven_repo` 取**已安装的旧 jar** 而不是当前源码，改动等于没编译进去。
   - 前端（两份一致）：`pnpm test:unit src/components/FormWidgets/contracts/contractSync.spec.ts`
     忘了第 2 步的复制，就是这条变红。
4. 两个仓库分别提交。

## 为什么不做成运行时拉取

前端在模块加载期就要用 `subTableWidgetType` 这类结构性事实——多个工具模块在顶层就依赖它。
改成异步会把一批同步函数染成异步，牵动面远超收益。

折中是「本地副本 + 一致性测试」：运行时零网络依赖，漂移由上面两条测试拦住。
`GET /infra/form-design/widget-contracts` 接口仍然保留，但**不是**一致性测试的基准——
那条 spec 读磁盘，不需要后端起着；这个端点给的是「运行时想知道契约长什么样」的调用方。

## 一致性测试拦得住什么，拦不住什么

**拦得住**：
- 后端规范副本自身坏了（字段缺失、取值越界）—— 那两条 Registry 测试守的是这个。
- 前端副本与后端规范副本对不上 —— `contractSync.spec.ts` 守的是这个。
  表现是「后端改了、忘了复制」，比如某个控件的 `valueType` 从 `string` 改成了 `array`：
  前端照旧副本把值当标量存，后端照新契约当数组读，**两侧都不报错**。

**拦不住**：
- 两侧同时被改成不同的内容、而各自都自洽（先在前端直接编辑了 JSON，又忘了回改后端）。
  这种只能靠上面流程里那条「永远先改后端规范副本」的纪律。
- 只检出前端仓的 CI：那两条比对会 skip。**skip 不是通过**，但也没人看得见它跳了。
- 契约改了、两份都复制到位，但**消费方**没跟上（比如新增了控件，前端调色板与后端校验器都不认）。
  那不是「副本一致」能表达的事。

## structural.subFieldSeparator 的消费方（已于台账 #101(b) 收口）

这个字段还有一个消费方在别的模块里：`enlev-module-bpm` 的
`BpmTaskServiceImpl.SUB_FIELD_SEPARATOR`（流程节点的字段权限裁剪）。

它<b>不再是独立副本</b>：现在引用本模块的
`api/formdesign/dto/FormResourceDescriptorDTO.SUB_FIELD_SEPARATOR`——Java 侧只有那一份常量，
并由 `SubFieldSeparatorSingleSourceTest` 把它钉到本 JSON 上（不是恒真断言：一侧是运行时解析出来的
JSON 值，一侧是编译期常量）。当初写在旧版本文档里的理由「跨模块不互相依赖内部实现」是错的：
bpm 的 pom 依赖 infra，被引的常量也确实在 api 包里。

⚠️ 但编译期常量会被<b>内联</b>进引用方的 class（JLS 15.28）。只重装 infra 的 jar 而不重装 bpm，
两侧就会静默漂移，而且单测看不见——全量 `mvn install` 后再重启。这也是
`GET /infra/form-design/widget-contracts` 与 `DiagnoseNotWorkingTool#diagnoseSubFieldSeparator`
这两个运行时出口要保留的原因：它们比的是「JSON 里的值」与「bpm 字节码里内联的值」。

两边对不上的表现仍是「子表字段配了权限却不生效」，或反过来把有权限的字段裁掉——
从现象很难反推到分隔符不一致。
