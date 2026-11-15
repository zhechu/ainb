package cn.enlev.ainb.module.qlzg.enums;

import cn.enlev.ainb.framework.common.exception.ErrorCode;

/**
 * qlzg（启凌智估）模块的错误码
 *
 * 号段 1-042-000-000 起（system 用 1-002、infra 用 1-001、bpm 用 1-009、ai 用 1-040、agent 用 1-041）。
 *
 * <h3>三处「编号保留不复用」</h3>
 * 方案 V5 撤回过三个结论，撤回的错误码号码<b>永久留空</b>，不要拿去做别的事：
 * <ol>
 *   <li>{@code REVIEW_MODE_LOCKED_STATUTORY}（原属 1-042-008-000 段）——
 *       V4 让 {@code is_statutory=1} 强制 {@code ENFORCE}、降级即抛。V5 三轮要求 3 撤回：
 *       {@code is_statutory} 是客户自己填的 flag，硬锁只拦住诚实的人，它是剧场不是控制。
 *       改成「不可关闭的告知 + 必须勾选确认 + 逐字留痕」。</li>
 *   <li>{@code DEGRADED_MODE_NOT_ALLOWED_FOR_STATUTORY}（原属 1-042-000-000 段）—— 同一条理由撤回。</li>
 *   <li>{@code QUOTA_EXCEEDED} 与 {@link #METERING_CAP_EXCEEDED} <b>是两个错误码，不能混</b>：
 *       前者是租户配额用尽（{@code infra_resource_quota}），后者是单份报告的
 *       {@code ai_token_cap} 熔断。两者触发点、处置方式、能否续跑全都不同，
 *       客户端必须能按码分流。</li>
 * </ol>
 *
 * @author 走进新时代
 */
public interface ErrorCodeConstants {

    // ========== 模块装配与通用 1-042-000-000 ==========

    ErrorCode QLZG_MODULE_NOT_INSTALLED = new ErrorCode(1_042_000_000,
            "当前部署未安装「{}」模块，该功能不可用。这不是故障，是贵机构的部署形态选择");
    ErrorCode ILLEGAL_REPORT_TRANSITION = new ErrorCode(1_042_000_001,
            "报告状态不允许从「{}」迁移到「{}」。若目标状态属于未安装的模块，请先确认部署形态");
    ErrorCode QLZG_OBJECT_STORAGE_REQUIRED = new ErrorCode(1_042_000_002,
            "当前文件存储介质不支持预签名直传直下（只有 S3 兼容存储支持），已回落服务端中转");
    /**
     * 退化形态下找不到「授权关闭机器复核」的机构级留痕
     *
     * <p>🔴 落在<b>本段（模块装配与通用）</b>而不是 {@code 1-042-008-000 复核与闸口}：
     * 补救动作是「把形态初始化脚本补跑一遍」，不是「去查这份报告 / 这个机构配了什么」。
     * 放进复核段的话，读到它的人会先去翻 {@code qlzg_org_review_config} ——
     * 而退化形态下那张表<b>压根没建</b>（{@code review} 模块的三张表都不建，D17 ③），
     * 于是他看到一个「表不存在」，会以为库坏了
     *
     * <p>🔴 <b>刻意不复用</b> {@link #REVIEW_OFF_UNTRACED}：两者的补救路径完全不同 ——
     * 那一条说的是「有人绕过 Service 直接改了配置列」，这一条说的是「部署漏跑了一步」。
     * 合成一个码的话，实施人员在客户现场看到它，会去查是谁改了配置，
     * 而真相是他自己少跑了一个脚本
     */
    ErrorCode DEGRADED_REVIEW_WAIVER_MISSING = new ErrorCode(1_042_000_003,
            "本部署没有安装「机器复核」模块，但库里找不到一行授权关闭复核的机构级留痕。"
                    + "退化形态的留痕是部署交付的一部分，请补上那一行"
                    + "（见 sql/mysql/update 里的形态初始化脚本），"
                    + "或改用包含复核模块的形态（例如 QLZG_MODULES=STANDARD）后重启。"
                    + "在补齐之前不能创建报告：一份没有留痕的 OFF 档报告，"
                    + "三年后无法回答「谁决定了不跑机器复核」，"
                    + "而这个问题在监管检查时一定会被问到");

    // ========== 机构与执业人员 1-042-001-000 ==========

    ErrorCode ORG_NOT_EXISTS = new ErrorCode(1_042_001_000, "评估机构执业资信记录不存在");
    ErrorCode ORG_ALREADY_EXISTS = new ErrorCode(1_042_001_001, "该租户已存在评估机构执业资信记录，一个租户只能有一条");
    ErrorCode ORG_QUALIFICATION_EXPIRED = new ErrorCode(1_042_001_002,
            "机构资质证书已于 {} 到期，按《资产评估法》第三条不得承接法定评估业务，立项已阻断");
    ErrorCode APPRAISER_NOT_EXISTS = new ErrorCode(1_042_001_003, "评估人员记录不存在");
    ErrorCode APPRAISER_USER_DUPLICATE = new ErrorCode(1_042_001_004, "该用户已登记为评估人员，一人只能有一条");
    ErrorCode APPRAISER_CERT_EXPIRED = new ErrorCode(1_042_001_005,
            "评估人员「{}」的证书已于 {} 到期，不能担任签字评估师");
    ErrorCode APPRAISER_NOT_QUALIFIED_FOR_STATUTORY = new ErrorCode(1_042_001_006,
            "法定评估业务须由两名以上「评估师」承办（《资产评估法》第二十八条），"
                    + "当前承办人中持证评估师只有 {} 名");

    // ========== 委托方与品类 1-042-002-000 ==========

    ErrorCode CLIENT_NOT_EXISTS = new ErrorCode(1_042_002_000, "委托方不存在");
    ErrorCode CLIENT_NAME_DUPLICATE = new ErrorCode(1_042_002_001, "同名同证件号的委托方已存在");
    ErrorCode CATEGORY_NOT_EXISTS = new ErrorCode(1_042_002_002, "评估品类「{}」不存在");
    ErrorCode CATEGORY_DISABLED = new ErrorCode(1_042_002_003, "评估品类「{}」已停用，不能用于新项目");
    ErrorCode CATEGORY_SCHEMA_INVALID = new ErrorCode(1_042_002_004,
            "品类「{}」的 {} 不是合法 JSON 或缺少必需键，规则引擎与渲染器都无法工作，请先修正品类定义");
    /**
     * 委托方名下还有项目时不允许删除
     *
     * <p>🔴 计数<b>含已作废（VOIDED）的项目</b>，与 R04「唯一性查全库，含 VOIDED」同源：
     * 作废的项目仍然要能在档案与统计里查到（{@link #PROJECT_VOIDED} 那段注释），
     * 而它已经出过的报告首部署着这个委托方的名字。
     * 把委托方删掉，那份报告就指向一个不存在的主体 ——
     * 而报告要撑 30 年（法第 29 条），委托方主数据的生命周期必须比它更长。
     *
     * <p>⚠️ 不含逻辑删除的项目：{@code deleted=1} 的项目连同它的报告一起不可达，
     * 拿它挡删除等于让「删过一次的项目」永久锁死这个委托方，
     * 而用户在界面上看不到那个项目、也就无法理解为什么删不掉。
     */
    ErrorCode CLIENT_HAS_PROJECT = new ErrorCode(1_042_002_005,
            "委托方「{}」名下还有 {} 个评估项目（含已作废），不能删除。"
                    + "委托方是报告首部的署名主体，删掉会让已出的报告指向一个不存在的委托人");
    /**
     * 提交上来的{}是<b>脱敏后的形态</b>（含 {@code *}），而不是真值
     *
     * <p>🔴 拦的是「把详情页里的掩码回填进表单又原样提交」这一支。{@code QlzgClientRespVO}
     * 返回的是掩码，而系统<b>没有任何接口能取到明文</b>，所以前端只能靠
     * 「输入框留空 + 提交时把没碰过的键摘掉」自律（见 Web 端 {@code ClientForm.vue} 的类注释）。
     * 那是<b>前端</b>的自律：脚本按 {@code /get} 的结果回写、移动端另写一份表单，
     * 提交上来的都是 {@code 330106**********34}。
     *
     * <p>不拦的后果是<b>不可恢复</b>的数据损坏：掩码是一段合法长度、非空白的字符串，
     * {@code @Size(max = 32)} 拦不住，{@code EncryptTypeHandler} 也照样把它加密存进去，
     * 全程 200 无异常，而原来那串密文已经被覆盖了 ——
     * 等到要用身份证号做核验或判重时才发现，号码已经没了。
     */
    ErrorCode CLIENT_SECRET_IS_MASKED = new ErrorCode(1_042_002_006,
            "{}不能是脱敏后的形态（含 *）。系统不提供明文，请重新输入完整号码；"
                    + "不想改这一项就把它留空");

    // ========== 项目与标的 1-042-003-000 ==========

    ErrorCode PROJECT_NOT_EXISTS = new ErrorCode(1_042_003_000, "评估项目不存在");
    ErrorCode PROJECT_NO_DUPLICATE = new ErrorCode(1_042_003_001, "项目编号「{}」在本机构内已存在");
    ErrorCode PROJECT_APPRAISER_TOO_FEW = new ErrorCode(1_042_003_002,
            "承办评估专业人员不得少于两名（《资产评估法》第二十七条），当前只填了 {} 名");
    ErrorCode PROJECT_BASE_DATE_REQUIRED = new ErrorCode(1_042_003_003, "评估基准日必填，它决定参数快照与准则有效性判定");
    ErrorCode PROJECT_PROCEDURE_LIMIT_REASON_REQUIRED = new ErrorCode(1_042_003_004,
            "已声明程序受限，则必须写明受限情况、处理方式及对结论的影响三段（〔2018〕35 号第七条）");
    ErrorCode PROJECT_VOIDED = new ErrorCode(1_042_003_005, "项目「{}」已作废，不能再改动");
    ErrorCode SUBJECT_NOT_EXISTS = new ErrorCode(1_042_003_006, "评估标的不存在");
    ErrorCode SUBJECT_ATTR_INVALID = new ErrorCode(1_042_003_007,
            "标的属性「{}」与品类 schema 不符：{}");
    ErrorCode TASK_NOT_EXISTS = new ErrorCode(1_042_003_008, "作业任务不存在");
    ErrorCode TASK_ALREADY_FINISHED = new ErrorCode(1_042_003_009, "任务「{}」已结束（{}），不能再中断");
    ErrorCode TASK_INTERRUPT_NOT_ALLOWED = new ErrorCode(1_042_003_010,
            "任务「{}」当前不允许中断：{}");
    /**
     * 项目下已经挂了标的或资料，不允许删除，只能作废
     *
     * <p>🔴 这条不是「怕删错」的保守拦截，它挡的是一次<b>静默的资产与计费泄露</b>：
     * {@code qlzg_subject.project_id} 与 {@code qlzg_material.project_id} 都是<b>弱引用</b>
     * （无外键、无级联），项目是逻辑删除。所以删掉一个已经传过 200 份资料的项目之后：
     * 资料行还在、{@code infra_file} 的字节还在占存储、{@code StorageSnapshotJob} 还在计费，
     * 而用户在界面上<b>再也找不到入口去看它们</b> —— 项目详情打不开了。
     *
     * <p>🔴 与 {@link #PROJECT_VOIDED} 的分工：删除是「这一行当没存在过」，
     * 作废是「这一单不做了，但记录留着」。评估实务里两者都要有，
     * 而分界线是<b>有没有产生过证据</b> —— 证据一旦产生就不能当没存在过
     * （《资产评估法》第二十九条：档案保存不少于 30 年）。
     *
     * <p>⚠️ 空壳项目（品类选错、委托方选错、刚建就发现）允许删除，
     * 因为它没有产生任何证据，而让它以「已作废」的身份永久留在列表里是噪音。
     */
    ErrorCode PROJECT_NOT_EMPTY_FOR_DELETE = new ErrorCode(1_042_003_011,
            "项目「{}」下已挂了 {} 个标的、{} 份资料，不能删除。请改用「作废」——"
                    + "删除是逻辑删除，资料行与它们的存储字节会留在库里，但再也没有入口能看到它们");
    /**
     * 项目下已经挂了标的或资料，不允许改品类
     *
     * <p>🔴 品类不是一个标签，它是 §8.1 <b>五要素</b>的入口：改了品类，
     * {@code param_schema}（标的属性的合法 key 集合与精度）、{@code material_checklist}
     * （缺件检测的左项）、{@code standard_codes}、{@code method_codes} 全部换了一套。
     *
     * <p>于是改品类的那一刻，三样东西同时失效而<b>没有一样会报错</b>：
     * ① 已填的 {@code qlzg_subject.attrs} 里的 key 可能不在新 schema 里，
     * 变成永远不会被读到的死数据；② {@code qlzg_subject_index} 的投影行是按<b>旧</b> schema
     * 投的，R01–R48 会读到一套与新品类无关的属性；③ {@code qlzg_material.checklist_item_code}
     * 可能不在新清单里，缺件检测的集合差算出来的是一份错的缺件清单。
     *
     * <p>处置：项目为空（无标的、无资料）时允许改品类 —— 那正是「立项时选错了」的纠正路径；
     * 一旦产生过证据就只能作废重建，因为「把旧证据迁移到新品类下」在语义上没有答案
     * （一份按住宅清单归类的产权证，在商业品类下算哪一项？）。
     */
    ErrorCode PROJECT_CATEGORY_CHANGE_NOT_ALLOWED = new ErrorCode(1_042_003_012,
            "项目「{}」下已挂了 {} 个标的、{} 份资料，不能再改品类（{} → {}）。"
                    + "品类的五要素决定了标的属性的合法集合、缺件清单与复核规则，"
                    + "改品类会让这三样同时失效而不报错。请作废本项目后按新品类重新立项");
    /**
     * 标的下已经挂了资料，不允许删除
     *
     * <p>🔴 与 {@link #PROJECT_NOT_EMPTY_FOR_DELETE} 是同一条纪律的下一层：
     * 分界线是<b>有没有产生过证据</b>（《资产评估法》第二十九条，档案不少于 30 年）。
     * 标的本身没有「作废」这个状态，所以这条拦截是它唯一的证据保护。
     *
     * <p>⚠️ 与项目那一层的后果不完全同形，所以理由要分开写清楚：
     * 标的是逻辑删除，资料行不会因为标的删了就看不见（它们挂在<b>项目</b>下，
     * 资料列表照常显示）。真正坏掉的是两件事：
     * ① {@code qlzg_material.subject_id} 变成指向一个已删标的的悬空引用，
     * 按标的筛资料时这一批凭空消失，而按项目筛时又在 —— 同一个界面两种答案；
     * ② 标的的 {@code ownership_file_ids} 随之丢失，R25「权属依据齐备」
     * 从此再也判不到这些文件 —— 而 R25 是<b>不判</b>，不是判不过，
     * 报告照样能出。
     *
     * <p>🔴 删除标的时必须<b>同时物理清掉</b> {@code qlzg_subject_index} 的投影行
     * （那张表是物理删除的，见 {@code QlzgSubjectIndexDO}）。
     * 漏掉这一步的现象是「批量筛查捞出一个界面上根本看不见的标的」，
     * 而 {@code selectListByAttrKey} 的调用方（技术负责人、监管闸口）
     * 不会知道要去查一个已删标的 —— 它不在任何列表里。
     */
    ErrorCode SUBJECT_HAS_MATERIAL = new ErrorCode(1_042_003_013,
            "标的「{}」下已挂了 {} 份资料，不能删除。"
                    + "资料是已经产生的证据（《资产评估法》第二十九条），"
                    + "删掉标的会让这些资料的 subject_id 悬空、权属依据判定失效而不报错。"
                    + "请先处理这些资料，或作废整个项目");
    /**
     * 同一个项目下标的名称重复
     *
     * <p>🔴 这条拦的主要是<b>双击保存</b>，不是恶意重名。
     * 后果不是「列表里多一行」那么轻：I3/I4 汇总评估结论时是按标的<b>逐行累加</b>的，
     * 两行同一个 {@code building_area} 就是两倍的建筑面积，
     * 而加总结果本身看不出异常 —— 它只是一个数。
     *
     * <p>⚠️ 这是<b>应用层</b>校验，库里没有 {@code uk(project_id, subject_name)}，
     * 所以并发两次创建仍能双双通过。这是刻意的取舍：
     * 加唯一键的话，「1幢101室」与「1幢101室（复核重估）」这种合法的相近命名
     * 要靠人工确认才能过，而真实场景里同名标的<b>确实</b>可能出现
     * （同一套房在两个不同项目下、或一个项目里分期评估）。
     * 应用层校验拦得住双击，拦不住蓄意并发 —— 而后者不是这个功能要防的。
     */
    ErrorCode SUBJECT_NAME_DUPLICATE = new ErrorCode(1_042_003_014,
            "本项目下已有同名标的「{}」。若这是重复提交，请刷新列表确认；"
                    + "若确实需要两个同名标的，请把名称写得能区分（如加上幢号、期次）");

    // ========== 资料 1-042-004-000 ==========

    ErrorCode MATERIAL_NOT_EXISTS = new ErrorCode(1_042_004_000, "资料不存在");
    ErrorCode MATERIAL_FILE_MISSING = new ErrorCode(1_042_004_001,
            "预签名上传已签发但未收到确认，或对象存储里查不到该文件，请重新上传");
    ErrorCode MATERIAL_EXTRACT_FAILED = new ErrorCode(1_042_004_002,
            "资料「{}」正文抽取失败：{}。文件仍可正常使用，只是无法全文检索与溯源定位");
    ErrorCode MATERIAL_TOO_LARGE_FOR_EXTRACT = new ErrorCode(1_042_004_003,
            "资料「{}」超过 {} MB，已跳过正文抽取以免拖垮整个队列");
    ErrorCode MATERIAL_CHECKLIST_ITEM_UNKNOWN = new ErrorCode(1_042_004_004,
            "清单项编码「{}」不在品类「{}」的必备资料清单里");
    /**
     * 上传令牌不存在或已过期
     *
     * <p>🔴 令牌是「一次拖拽」这个会话在服务端的<b>唯一</b>凭证，24 小时过期。
     * 它同时承担两件事：绑定服务端发出去的批次号、绑定本批声明的份数上限。
     * 令牌失效时不能悄悄开一个新批次 —— 那样一次拖了 20 份、中间断网重试的上传
     * 会在时间线上变成两批，而「补了几次」正是这一列存在的唯一理由。
     */
    ErrorCode MATERIAL_UPLOAD_TOKEN_INVALID = new ErrorCode(1_042_004_005,
            "上传令牌已失效（超过 24 小时或不存在），请重新拖入文件以开启新的上传批次");
    /**
     * 本批已达声明的份数上限
     *
     * <p>🔴 这条<b>不是</b>一个「防止滥用」的限制，它是批次号不可伪造的关键：
     * 上限是<b>拖入那一刻</b>声明的，那时客户端还不知道自己会不会有第二次拖拽，
     * 所以它无法通过「先声明一个很大的上限」把两次提交合并成一批 ——
     * 真那么做的话，时间线上会明明白白写着「声明 10000 份、实到 3 份」。
     * 🔴 可见，而不是静默。
     */
    ErrorCode MATERIAL_BATCH_CAPACITY_EXCEEDED = new ErrorCode(1_042_004_006,
            "本批声明 {} 份、已确认 {} 份，已达上限。请重新拖入文件以开启新的批次");
    /**
     * 引用的文件不存在或不属于当前机构
     *
     * <p>🔴 与 {@code MATERIAL_FILE_MISSING} 分开：那条说的是「预签名签出去了、
     * 但对象存储里查不到字节」（上传中断），这条说的是「报上来的 {@code fileId}
     * 在 {@code infra_file} 里根本不存在，或者是别家机构的」。
     *
     * <p>🔴 对跨租户<b>不区分</b>地报「不存在」：区分就等于泄露别家机构的 fileId 是否存在。
     * 弱引用（无外键、无级联）意味着数据库不会拦，所以只能在这里拦 ——
     * 拦不住的表现是 R25「权属依据齐备」判过（列表非空），点开却 404。
     *
     * <p>🔴 {@code QlzgSubjectSaveReqVO#ownershipFileIds} 的校验<b>共用这一条</b>，
     * 不另发一个码：两处判据完全相同（走的是同一个 {@code FileApi#getFileList}），
     * 分成两个码的结果是同一条规则有两个入口，将来放宽一边就会漂移 ——
     * 而漂移的表现是「标的的权属附件填个假 id 能存、资料的 fileId 填个假 id 不能」。
     */
    ErrorCode MATERIAL_FILE_NOT_VISIBLE = new ErrorCode(1_042_004_007,
            "下列文件编号不存在或不属于本机构：{}");
    /**
     * 资料挂的标的不属于这个项目
     *
     * <p>🔴 必须拦：{@code qlzg_material.project_id} 与 {@code subject_id} 都是弱引用，
     * 数据库不会检查两者是否自洽。放过去的表现是「项目 A 的资料面板里少一份，
     * 项目 B 的标的下多出一份」，而两边都不报错。
     */
    ErrorCode MATERIAL_SUBJECT_MISMATCH = new ErrorCode(1_042_004_008,
            "标的「{}」不属于项目「{}」，不能把资料挂到别的项目的标的下");
    /**
     * 资料类别不是已知取值
     *
     * <p>🔴 与 {@code MATERIAL_CHECKLIST_ITEM_UNKNOWN} 是<b>两个维度</b>，不能合并：
     * 类别是「这是哪种东西」（8 个固定值），清单项码是「它满足了清单上的哪一项」（按品类变、可空）。
     * 一份委托合同是 {@code category=ENTRUST, checklist_item_code=ENTRUST_CONTRACT}；
     * 委托方多给的一份说明函是 {@code category=OTHER, checklist_item_code=NULL} ——
     * 后者<b>必须能存</b>，否则唯一的选择就是「塞进一个差不多的类别」，
     * 而那会让缺件检测误报「齐了」。
     *
     * <p>🔴 「可选：…」那一段由 {@link QlzgMaterialCategoryEnum#optionsText()} 生成，
     * <b>不要改回手写</b>。手写的那一份漂过一次：它写的是「委托合同 / 权属证明 / 查勘资料 / …」，
     * 而这 8 个词在本仓里一个都不存在（枚举与前端 {@code MATERIAL_CATEGORY_OPTIONS} 都是
     * 「委托 / 权属 / 查勘 / …」）。照着报错里的词去下拉框找、找不到、只能猜一个最像的填 ——
     * 而按上一条，错类比无类更坏。理由的完整版在那个方法的 javadoc 里。
     */
    ErrorCode MATERIAL_CATEGORY_UNKNOWN = new ErrorCode(1_042_004_009,
            "资料类别「{}」不是已知取值，可选：" + QlzgMaterialCategoryEnum.optionsText());
    /**
     * 正文抽取还在进行中，不要重复触发
     *
     * <p>🔴 判据是 {@code qlzg_material.extract_status}，<b>不是</b> {@code qlzg_task.status} ——
     * 任务行会被 reaper 清理、会因重试产生多行，而资料面板要的是当前事实。
     * 重复触发不会报错（{@code uk_idempotency} 会拦住第二行），
     * 但它会让用户以为「点了没反应」，于是再点一次。
     */
    ErrorCode MATERIAL_EXTRACT_IN_PROGRESS = new ErrorCode(1_042_004_010,
            "资料「{}」的正文抽取还在进行中，请等待完成后再重试");
    /**
     * 这份资料<b>没有</b>可重抽的余地
     *
     * <p>🔴 与 {@link #MATERIAL_EXTRACT_IN_PROGRESS} 是两件事：那个说「正在跑，等一等」，
     * 本码说「跑完了，而且重跑没有意义 / 有害」。两者的处置都是「什么都不做」，
     * 但用户需要知道的区别是<b>要不要继续等</b>。
     *
     * <p>🔴 必须显式拒绝，不能静默返回：{@code QlzgMaterialExtractServiceImpl#extract}
     * 见到任务已是 {@code SUCCESS} 就直接返回（正文不是缓存，重抽会改变段落序号，
     * 而 {@code qlzg_provenance.locator} 指的就是段落序号）。
     * 于是「点了重新抽取」在那条路径上的<b>唯一</b>表现是什么都没发生 ——
     * 用户会一直点下去，而日志里连一条 WARN 都没有。
     *
     * <p>🔴 这里刻意<b>没有</b>一个「上传文件过大」的错误码，别再补：
     * 中转上传走 Spring 的 multipart 解析，超限的文件在进入方法之前就被
     * {@code MaxUploadSizeExceededException} 拦掉、由 {@code GlobalExceptionHandler}
     * 统一翻译。业务层再写一个同判据的检查，它的条件永远为假，
     * 而一个永远不抛的错误码会让下一个人以为「过大」有两种口径。
     */
    ErrorCode MATERIAL_EXTRACT_NOT_RETRYABLE = new ErrorCode(1_042_004_011,
            "资料「{}」不能重新抽取：{}");

    /**
     * 资料文件名里的相对路径不合法
     *
     * <p>🔴 拖文件夹时前端发的 {@code fileName} 是<b>相对路径</b>（{@code 查勘照片/一层/1.jpg}），
     * 服务端要把它拆成「存储目录 + 纯文件名」再交给 {@code FileApi}。
     * 拆之前必须自己校验一遍 —— 这是<b>系统边界上的用户输入</b>，
     * 而拼出来的目录决定了字节落在存储的哪个位置：
     * 放过一个 {@code ../../} 就等于让调用方把文件写到 {@code qlzg/material/{projectId}}
     * 之外去，覆盖掉别的项目甚至别的租户的资料。
     *
     * <p>⚠️ 刻意<b>不</b>依赖 {@code FilePathUtils.validateDirectory} 兜底：
     * 它确实会拦（{@code isPathValid} 认得 {@code ..}），但抛的是 infra 的
     * {@code FILE_PATH_INVALID}，文案只有一句「文件路径不正确」——
     * 用户拖了个文件夹进来，看到的却是「路径不正确」，
     * 既不知道哪个文件、也不知道该改成什么。而且那条防线在
     * {@code presignPutUrl} 与 {@code uploadFile} 两条路上的触发时机不一致。
     */
    ErrorCode MATERIAL_FILE_NAME_INVALID = new ErrorCode(1_042_004_012,
            "资料「{}」的文件名不合法：{}");

    /**
     * 段落序号越界 —— 给一格字段挂资料原文依据时的定位失败（I6-b）
     *
     * <p>🔴 越界与「这份资料压根没有正文」<b>共用</b>这一条，靠第二个占位符（总段数）区分：
     * 总段数为 0 时文案最后一段会说出那四种可能。
     * 单独一条「资料没有可检索正文」的码看着更精确，
     * 但它要求前端多写一个分支去处理<b>同一件它处置不了的事</b>
     * （两种情况下用户能做的都只有「换一份资料」或「等抽取跑完」）。
     *
     * <p>🔴 刻意<b>不</b>回落成「定位不到就用整篇正文」：
     * 回落之后弹层照样弹出、照样显示一段原文，界面看起来是「定位成功了」，
     * 而 {@code locator} 上那个段号指的是另一段话 ——
     * 一个指错位置的溯源比没有溯源更坏（{@code QlzgTextParagraphs#at} 的注释同此）
     */
    ErrorCode MATERIAL_PARAGRAPH_OUT_OF_RANGE = new ErrorCode(1_042_004_013,
            "第 {} 段不存在：这份资料按平台的分段规则一共切出 {} 段。"
                    + "总段数为 0 表示它没有可检索正文——扫描件抽不出文本、文件太大被跳过、"
                    + "抽取失败、或还在抽取中，四种都定位不到某一段");

    /**
     * 资料不属于报告所在的项目 —— 挂依据时的归属校验（I6-b）
     *
     * <p>🔴 与 {@code PROVENANCE_NOT_IN_REPORT} 是<b>同一种失败的两个入口</b>：
     * 那条拦「引用别的报告已写好的溯源编号」，
     * 这条拦「引用别的标的的资料原文新写一行溯源」。
     * 两者都不崩、都返回 200，而弹层会<b>如实</b>显示出一段原文 ——
     * 那段原文属于另一个标的。这比不显示更坏：
     * 它让一个没有本标的依据的数在质询现场看起来是有依据的
     */
    ErrorCode MATERIAL_NOT_IN_PROJECT = new ErrorCode(1_042_004_014,
            "资料「{}」不属于报告「{}」所在的项目，不能作为它的依据："
                    + "挂上去之后溯源弹层会显示出处的原文，而那份原文是别的标的的");

    // ========== 案例与可比 1-042-005-000 ==========

    ErrorCode CASE_NOT_EXISTS = new ErrorCode(1_042_005_000, "可比案例不存在");
    ErrorCode CASE_EVIDENCE_REQUIRED = new ErrorCode(1_042_005_001,
            "手动录入的案例必须上传证据附件（截图 / 合同 / 中介证明 / 拍卖成交确认书 / 历史报告之一）");
    ErrorCode CASE_ENTERED_BY_REQUIRED = new ErrorCode(1_042_005_002, "手动录入的案例必须记录录入人与录入时间");
    /**
     * 指纹撞车：小区名、坐落、成交日期、成交价四项完全一致
     *
     * <p>🔴 一条文案要同时服务<b>两条</b>路径，而两条路径对同一件事的处置不同，
     * 所以文案里把两种处置都写明：批量导入（§11.2.3）标「跳过」并继续跑完剩下的行，
     * 手动录入则整个请求失败、让用户去台账里改已有的那一条。
     *
     * <p>⚠️ 手动录入这一支<b>不能</b>沿用「跳过该行」的措辞：手动录入是逐条的，
     * 没有「该行」这个概念，而一句「已跳过」会让评估师以为这条已经存进去了 ——
     * 于是他不改也不重录，那条案例就<b>哪儿都没有</b>。
     *
     * <p>🔴 参数是<b>指纹的前 12 位</b>而不是完整的 64 位：完整哈希对用户是噪音，
     * 而 12 位足够让运维在库里定位（{@code WHERE fingerprint LIKE 'xxx%'}）。
     */
    ErrorCode CASE_DUPLICATE_FINGERPRINT = new ErrorCode(1_042_005_003,
            "已存在四项完全相同的案例（指纹 {}）：小区名、坐落、成交日期、成交价构成去重指纹。"
                    + "批量导入会把该行标成「跳过」；手动录入请去台账里改已有的那一条——"
                    + "重复录入会让召回结果里出现两条一样的案例，而评估师看不出哪条带证据、哪条没带");
    ErrorCode CASE_RESTORE_REASON_REQUIRED = new ErrorCode(1_042_005_004,
            "填了还原后的真实成交价，就必须写明还原理由与依据，否则是「拍脑袋改数」");
    ErrorCode CASE_TENANT_PROMOTE_NOT_ALLOWED = new ErrorCode(1_042_005_005,
            "把机构私有案例提升为平台共享库需要机构管理员权限并留痕，不能通过普通修改完成");
    ErrorCode CASE_IMPORT_ROW_FAILED = new ErrorCode(1_042_005_006, "第 {} 行导入失败：{}");
    ErrorCode CASE_SOURCE_NOT_EXISTS = new ErrorCode(1_042_005_007, "案例数据来源「{}」不存在或不属于本机构");
    ErrorCode CASE_LOCATION_INVALID = new ErrorCode(1_042_005_008,
            "案例「{}」的经纬度不合法：需要 {lng, lat} 两个数值，且经度在 ±180、纬度在 ±90 之内。"
                    + "只填坐落地址不填经纬度是允许的（留空即可），但填了就必须能用于空间召回——"
                    + "这道校验主要抓的是「经纬度写反」：写反之后中国境内的纬度会变成 120 左右，直接出界");
    ErrorCode CASE_SOURCE_TYPE_MISMATCH = new ErrorCode(1_042_005_009,
            "来源类型为「人工录入」时不能挂数据源、且置信度必须留空——"
                    + "人工录入没有外部提供方，也没有算法置信度这个概念");
    ErrorCode CASE_RECALL_KIND_REQUIRED = new ErrorCode(1_042_005_010,
            "召回案例必须指定案例库类型（case_kind）：住宅抵押的案例绝不能被商业抵押的项目召回");
    /**
     * 单价与「成交价 ÷ 建筑面积」对不上
     *
     * <p>🔴 V5 §11.2.2 屏 1 写的是「单价 [自动算，可覆盖]」，而<b>「可覆盖」不等于「随便填」</b>：
     * 覆盖唯一正当的用途是「来源把面积或成交价四舍五入过」——
     * 例如公告只给总价 380 万与单价 42500 元/㎡，反推面积是 89.41，而公告写 89.5，
     * 差 0.1%。这种量级的偏差必须放行，否则评估师只能自己算一遍再抄进去，
     * 那正是本平台要替他省掉的击键。
     *
     * <p>🔴 而<b>大幅</b>偏差只有两种来源，且都是静默的：
     * ① 单位搞错（把万元当成元填，差 10000 倍）——
     * 本模块的金额一律以<b>元</b>为单位存与传（见 {@code QlzgCaseSaveReqVO} 的类注释），
     * 而评估师手上的合同、公告、贝壳页面写的是<b>万元</b>，这是最可能敲错的一处；
     * ② 数字敲错（多一个零、粘串了行）。
     * 两者的后果都不是报错，而是这条案例带着一个错单价进召回池、
     * 被打分器当成一个真实成交、被比较法引用，最后在报告里给出一个偏差巨大的评估值。
     *
     * <p>⚠️ 阈值取 5%：足够宽以容纳四舍五入，足够窄以拦住数量级错误。
     * 这个阈值<b>刻意不做成品类可配</b> —— 品类可配意味着每家机构各有一套口径，
     * 而「单价 = 总价 ÷ 面积」是算术，不是口径。
     */
    ErrorCode CASE_UNIT_PRICE_INCONSISTENT = new ErrorCode(1_042_005_011,
            "单价与「成交价 ÷ 建筑面积」相差 {}%：填的是 {} 元/㎡，算出来是 {} 元/㎡。"
                    + "单价可以覆盖，但只用于来源把面积或成交价四舍五入过的情形（差个千分之几）；"
                    + "差这么多通常是把万元当成元填了，或者数字敲错——它会静默污染召回打分");
    /**
     * 平台共享库里的案例，机构不能改也不能删
     *
     * <p>🔴 共享行的 {@code tenant_id} 是 NULL，租户拦截器<b>拦不住</b>它
     * （{@code tenant_id = 121} 对 NULL 行恒为假，所以拦截器只会让共享行「查不到」，
     * 而本模块的读方法刻意关了拦截并写了 {@code OR tenant_id IS NULL}，于是查得到）。
     * 查得到又没这道守卫的话，A 机构就能改掉全平台都在用的那条案例 ——
     * 改完 B 机构的报告里引用的数字也跟着变了，而两边的操作日志里都没有痕迹。
     *
     * <p>处置是「在本机构私有库里另录一条正确的」：两条指纹相同，
     * 召回时按指纹去重、保留 {@code is_verified} 更高的那条（I2-c），
     * 于是纠错生效了，而共享库里那条的原始证据链没有被销毁。
     */
    ErrorCode CASE_SHARED_ROW_IMMUTABLE = new ErrorCode(1_042_005_012,
            "平台共享库里的案例不能由机构修改或删除——改了就是替全平台改，"
                    + "别家机构报告里引用的数字会跟着变，而两边的日志里都不留痕迹。"
                    + "要纠错请在本机构私有库里另录一条：指纹相同时召回会去重并保留已核实的那条");
    /**
     * 提升为平台共享库需要机构管理员权限并留痕
     *
     * <p>🔴 与 {@link #CASE_TENANT_PROMOTE_NOT_ALLOWED} 的分工：那条拦的是
     * 「通过普通修改把 {@code tenant_id} 改成 NULL」这个技术动作，
     * 本条拦的是「根本没有登录用户」——提升是一个要署名的动作，
     * 无上下文时既署不了名也留不了痕，所以宁可不做。
     */
    ErrorCode CASE_ENTER_CONTEXT_MISSING = new ErrorCode(1_042_005_013,
            "当前没有登录用户上下文，无法记录录入人。人工录入的案例必须署名（§1.4 配套 ③），"
                    + "所以这条路径不允许由定时任务或内部调用触发");
    /**
     * 数据源下还挂着案例，不能删
     *
     * <p>🔴 停用与删除的语义差别见 {@code QlzgCaseSourceDO#status}：
     * 停用是「不再允许新案例挂上来」，历史案例的出处照常显示；
     * 删除是逻辑删除，删完之后那些历史案例的 {@code source_id} 变成悬空引用 ——
     * 报告里那句「来源为 XXX」拿不到出处，而 R47 的披露生成会静默降级成一句空话。
     */
    ErrorCode CASE_SOURCE_HAS_CASE = new ErrorCode(1_042_005_014,
            "数据源「{}」下已挂了 {} 条案例，不能删除。请改用「停用」——"
                    + "删除是逻辑删除，历史案例的 source_id 会变成悬空引用，"
                    + "报告里那句「来源为 XXX」就再也拼不出来了");
    /**
     * 平台预置的数据源，机构不能改
     *
     * <p>🔴 与 {@code FIELD_DEF_PLATFORM_ROW_IMMUTABLE} 同一条纪律：
     * {@code tenant_id = 0} 的行是平台统一签约的第三方 API，
     * 它的 {@code license_scope} 与 {@code attribution_required} 是<b>合同条款</b>，
     * 让任一机构改掉等于替全平台改合同 —— 而署名文本一改就是违约，
     * 违约的后果落在平台身上，不在改它的那家机构身上。
     */
    ErrorCode CASE_SOURCE_PLATFORM_ROW_IMMUTABLE = new ErrorCode(1_042_005_015,
            "数据源「{}」是平台预置行，机构不能{}：它的授权范围与强制署名文本是合同条款，"
                    + "改一处就是替全平台改合同。要停用请另建一个本机构自己的数据源");
    /**
     * 案例已经被某次测算的召回结果引用，不能删
     *
     * <p>🔴 这条与 {@code PROJECT_NOT_EMPTY_FOR_DELETE} 同源，都是《资产评估法》第二十九条
     * 「档案保存不少于 30 年」的技术落点：一份已经出稿的报告，正文里按名次引用了
     * 「案例一 / 案例二 / 案例三」（{@code qlzg_case_match.sort}），
     * 而 {@code case_id} 是<b>弱引用</b>（无外键、无级联）。
     *
     * <p>删掉被引用的案例之后：{@code qlzg_case_match} 的行还在、报告正文里的数字还在，
     * 但溯源链断了 —— 客户或监管问「案例二是哪一条」时，系统答不上来，
     * 而界面上看不出任何异常（案例列表里少一行，没人会去数）。
     *
     * <p>处置是「改」而不是「删」：录错了就改正它，改正之后
     * {@code qlzg_case_match.score_detail} 里存的是<b>当时那一次</b>打分的逐项明细，
     * 所以历史报告的数字仍然自洽 —— 这正是把逐项得分落库的理由（§11.2.4）。
     *
     * <p>⚠️ I2-b 阶段 {@code qlzg_case_match} 还没有写入路径（I3 才有），
     * 所以这道守卫现在恒不触发。🔴 但<b>不能因为「现在恒不触发」就不写</b>：
     * 等 I3 开始写匹配行时，删除路径上没有任何东西会提醒这里少了一道检查，
     * 而漏掉的表现是三年后一次质询。
     */
    ErrorCode CASE_REFERENCED_BY_MATCH = new ErrorCode(1_042_005_016,
            "这条案例已被 {} 次测算的召回结果引用，不能删除。请改用「修改」——"
                    + "已出稿报告的正文按名次引用了它，删掉之后溯源链就断了，"
                    + "而界面上看不出任何异常");
    /**
     * 项目没有评估基准日，不能召回案例
     *
     * <p>🔴 <b>刻意不回落成「今天」</b>。基准日是打分表里「时点差」那一项（+20/+12/+5/0）的锚点，
     * 取今天的话同一批案例<b>每次点开召回面板得分都不同</b>，而 §15.2 的 D5 验收项
     * 「同输入两次跑结果一致」里的「同输入」必须包含时间 ——
     * 用今天当锚点，这条验收项就只能靠「在同一毫秒内点两次」来通过，等于作废。
     *
     * <p>🔴 更实际的后果是它会静默改变<b>名次</b>：项目立项到出稿往往隔几个月，
     * 而 90 天正好是最高档与次高档的分界。基准日 2026-06-30、成交日 2026-04-15 的案例，
     * 按基准日算相差 76 天拿 +20，按「今天」（2026-10-31）算相差 199 天只拿 +12。
     * 名次一变，比较法引用的前三名就变了，而报告正文是按名次引用案例的。
     *
     * <p>⚠️ 基准日在 I1 的项目创建里是<b>可空</b>的（§11.3.1 允许先立项后补口径），
     * 所以这条不是「校验一个必填字段」，而是「召回这个动作的前置条件没满足」。
     * 报错要指向<b>项目</b>而不是<b>案例</b>，否则评估师会去案例台账里翻，
     * 而真正要补的是项目详情里那一个日期。
     */
    ErrorCode CASE_RECALL_BASE_DATE_REQUIRED = new ErrorCode(1_042_005_017,
            "项目「{}」还没有填评估基准日，不能召回可比案例。"
                    + "基准日是打分表里「时点差」那一项的锚点（≤90 天 +20 / ≤180 天 +12 / ≤365 天 +5），"
                    + "系统不会拿「今天」顶替它——那样同一批案例每次点开的得分与名次都会变，"
                    + "而报告正文是按名次引用案例的。请到项目详情里补上基准日");

    /**
     * 🔴 导入的<b>文件级</b>失败（018–023）与<b>行级</b>失败是两件事，处置完全不同
     *
     * <p>行级失败（{@link #CASE_IMPORT_ROW_FAILED}）不抛异常：它进预检结果里那一条
     * {@code errors[]}，其余行照常入库 —— §11.2.3 明写「200 条里错 3 条，其余 197 条照常入库」。
     * 文件级失败<b>必须</b>抛：表头缺列、文件读不出来、一条数据行都没有，
     * 这三种情况下「其余行照常入库」这句话没有对象。
     *
     * <p>🔴 由此推出一条实现纪律：<b>不要把文件级错误塞进某一行的 errors 里</b>。
     * 塞进去的话前端拿到的是「第 2 行：缺少必需列『成交日期』」，
     * 而用户会去改第 2 行 —— 实际要改的是表头。
     */
    ErrorCode CASE_IMPORT_FILE_INVALID = new ErrorCode(1_042_005_018,
            "这份文件读不出来：{}。请确认它是 .xlsx 或 .xls —— .csv 改了扩展名不算，"
                    + "CSV 没有单元格类型，整列的日期与金额都会变成文本，"
                    + "而中文 Windows 上「另存为 CSV」写的还是 GBK，读出来是一片乱码；"
                    + "也要确认第一个工作表就是要导入的那一张 —— 解析只看第一个 sheet，"
                    + "把说明写在第一个 sheet、数据放在第二个 sheet 的话，读到的是一整页空行");
    ErrorCode CASE_IMPORT_FILE_TOO_LARGE = new ErrorCode(1_042_005_019,
            "文件 {} MB，超过单次导入上限 {} MB。请拆成几份分别导入 —— "
                    + "上限不是为了拦你，是为了保住服务端堆内存：解析是在内存里做的，"
                    + "而一次打爆堆会让同一时刻所有人的请求一起失败");
    ErrorCode CASE_IMPORT_HEADER_MISSING = new ErrorCode(1_042_005_020,
            "表头缺少必需列：{}。请用「下载导入模板」拿到的那份表头，不要自己新建一张表 —— "
                    + "列名是识别的依据，「成交价」与「成交价（元）」在系统看来是两列不同的东西，"
                    + "改过名字的模板会得到「一列都没识别」");
    ErrorCode CASE_IMPORT_EMPTY = new ErrorCode(1_042_005_021,
            "这份文件里没有一条数据行{}。"
                    + "空行会被跳过而不是报错：用户常用空行给数据分段，"
                    + "把它们当成数据行会得到一整页「必填项没填」，把真正的错误淹掉");
    ErrorCode CASE_IMPORT_CASE_KIND_UNKNOWN = new ErrorCode(1_042_005_022,
            "案例库类型「{}」在本机构可见的品类里找不到（可见的有：{}）。"
                    + "这一列是召回的硬前提：写错一个字母，这批案例照样入库、"
                    + "台账里照样看得见，而任何项目都召回不到它们 —— "
                    + "没有一处会报错，评估师只会以为「系统里没有案例」");
    ErrorCode CASE_IMPORT_TOO_MANY_ROWS = new ErrorCode(1_042_005_023,
            "这份文件的数据行超过单次导入上限 {} 行，读到第 {} 行时已停止。请拆成几份分别导入 —— "
                    + "报的是「读到第几行停的」而不是「一共多少行」：数出总数要把整份文件读完，"
                    + "而读完正是这个上限要避免的事（解析在内存里做）");
    ErrorCode CASE_IMPORT_EVIDENCE_REQUIRED = new ErrorCode(1_042_005_024,
            "批量导入必须为整批指定一份「来源说明文件」与它的佐证类型。"
                    + "这不是走形式：批量导入无法逐条附证据，所以整批共用一份，"
                    + "而共用的那一份就是这批案例在质询现场唯一的自证材料。"
                    + "缺了它，这批案例与「不知道从哪来的一堆数字」在档案里没有区别");
    ErrorCode CASE_IMPORT_SOURCE_REQUIRED = new ErrorCode(1_042_005_025,
            "批量导入的案例必须挂一个数据来源（qlzg_case_source 的一行）。"
                    + "人工录入恰恰相反，它必须不挂数据源（CASE_SOURCE_TYPE_MISMATCH）："
                    + "两者都是「出处要真实」这一条纪律的两个方向 —— "
                    + "导入的 200 条来自同一个出处，那个出处必须被记下来；"
                    + "手敲的一条没有外部提供方，给它挂一个就是伪造出处");
    ErrorCode CASE_IMPORT_TASK_TYPE_MISMATCH = new ErrorCode(1_042_005_026,
            "任务「{}」不是案例导入任务（它是 {}）。进度查询按任务编号走，"
                    + "而任务编号是全局发号的，抄错一位就会读到别的业务线的任务");
    /**
     * 🔴 线程池打满时的拒绝。<b>必须</b>报出来而不是排队等
     *
     * <p>{@code AbortPolicy} 抛的是 {@code TaskRejectedException}
     * （{@code RejectedExecutionException} 的子类，所以那一侧接住父类就够了），
     * 不接住的话用户看到「系统异常」，而他刚刚上传了一份 10 MB 的文件、
     * 等了探测解析 —— 他会再点一次，于是池子更满。
     *
     * <p>⚠️ 文案要说清的是「这不是你的文件有问题、也不用重新填表」。
     * 🔴 刻意<b>不</b>报「现在有几件在跑、队列还剩几个位」：那是给运维看的数，
     * 对评估师没有任何可执行的意义（他既不能让别人让位，也挑不到一个空位），
     * 而要报它就得把 {@code ThreadPoolTaskExecutor} 的实时状态接进错误码的
     * {@code {}} 占位符 —— 一个只为凑一句话而存在的依赖。
     * 运维要看这些数，看 {@code QlzgCaseImportServiceImpl#dispatch} 那条 ERROR 日志。
     *
     * <p>⚠️ 「没有任何案例被写入」是准确的，但<b>任务行已经落库了</b>
     * （{@code execute} 先 {@code ensureTask} 再 {@code dispatch}），
     * 且刻意留在 PENDING —— 完整的推理写在那个 catch 里。
     */
    ErrorCode CASE_IMPORT_REJECTED = new ErrorCode(1_042_005_027,
            "服务器正忙于其他导入，这一次没能排上。请稍等一两分钟再点一次 —— "
                    + "你的文件没有问题，也没有任何案例被写入，"
                    + "不需要重新填表，重新提交同一个文件即可");
    /**
     * 🔴 缺导入令牌。<b>报出来</b>而不是服务端自己生成一个，理由见
     * {@code QlzgCaseImportService.ImportRequest#importToken}：
     * 自己生成的话「双击提交」会得到两个令牌、两个任务、两次导入，
     * 而幂等键存在的全部意义就是拦住这件事
     */
    ErrorCode CASE_IMPORT_TOKEN_REQUIRED = new ErrorCode(1_042_005_028,
            "缺少导入令牌（importToken）。它应当由前端在选中文件的那一刻生成一次"
                    + "（一个 UUID 即可），并在「预检 → 开始导入」这两步里保持不变 —— "
                    + "每次请求都新生成一个的话，双击「开始导入」就是两次导入");
    /**
     * 🔴 佐证材料为空。<b>刻意与 {@link #CASE_EVIDENCE_REQUIRED} 分成两条</b>：
     * 那一条说的是「这条案例一个附件都没挂」，本条说的是「你点了上传，但传上来的是 0 字节」。
     * 两件事的处置完全不同 —— 前者要去选文件，后者要重新导出一份没坏的文件。
     * 合成一条的表现是用户反复检查「我明明选了文件」，而真正的问题在文件本身
     */
    ErrorCode CASE_EVIDENCE_FILE_EMPTY = new ErrorCode(1_042_005_029,
            "上传的佐证材料是空的（0 字节）：「{}」。请确认这份文件在本机能正常打开 —— "
                    + "扫描件导出中断、以及从压缩包里拖出来的占位符，都是这个形状");
    /**
     * 🔴 佐证材料超过体量上限。<b>上限刻意小于 {@code spring.servlet.multipart.max-file-size}</b>
     * （16 MB）：超过 Spring 那道的话抛的是 {@code MaxUploadSizeExceededException}，
     * 它<b>没有 qlzg 错误码</b>、也不带任何可行动的信息，前端只能显示「系统异常」。
     * 先在这里拦一道，用户拿到的才是一句人话
     */
    ErrorCode CASE_EVIDENCE_FILE_TOO_LARGE = new ErrorCode(1_042_005_030,
            "佐证材料「{}」有 {} MB，超过单份上限 {} MB。请压缩后再传，"
                    + "或改成上传其中关键的那几页 —— 佐证要能证明成交价与成交日期，"
                    + "不需要整本扫描件");

    // ========== 参数与测算 1-042-006-000 ==========

    ErrorCode PARAM_NOT_EXISTS = new ErrorCode(1_042_006_000, "参数不存在");
    ErrorCode PARAM_NOT_FOUND_ANY_LEVEL = new ErrorCode(1_042_006_001,
            "参数「{}」在 {} 四级辖区回退后仍查不到有效值。系统不会给静默默认值，请人工录入或选择其他口径");
    ErrorCode PARAM_EFFECTIVE_UNTIL_REQUIRED = new ErrorCode(1_042_006_002,
            "参数「{}」的失效日期必填（长期有效请显式填 9999-12-31）——基准地价三年一更，用错版本是常见退单原因");
    ErrorCode PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED = new ErrorCode(1_042_006_003,
            "口径已冻结，再改必须写明变更理由（《资产评估执业准则——资产评估方法》要求一经确定不得随意变更）");
    ErrorCode CALCULATION_NOT_EXISTS = new ErrorCode(1_042_006_004, "测算记录不存在");
    ErrorCode CALCULATION_METHOD_NOT_ALLOWED = new ErrorCode(1_042_006_005,
            "品类「{}」不允许使用方法「{}」");
    ErrorCode CALCULATION_STALE = new ErrorCode(1_042_006_006,
            "测算「{}」的输入已变化但未重算，结果不可用于出稿");
    ErrorCode CALCULATION_INPUT_REQUIRED = new ErrorCode(1_042_006_007, "测算「{}」缺少必需输入：{}");
    /**
     * 🔴 参数键不在品类的 {@code param_schema}（{@code scope=PARAM}）里。
     * 与 {@link #PARAM_NOT_FOUND_ANY_LEVEL} <b>刻意分成两个错误码</b>：
     * {@code param_key} 是一本开放字典（§2.4 决策 #3），拼错一个字母得到的是<b>空集</b>而不是报错，
     * 于是「参数库没录这个参数」与「调用方把 key 打错了」在界面上会是同一句话 ——
     * 而两者的处置完全相反（前者去录参数，后者去改代码）
     */
    ErrorCode PARAM_KEY_NOT_DECLARED = new ErrorCode(1_042_006_008,
            "参数键「{}」不在品类「{}」的 param_schema 声明里。系统不会为未声明的键回退查参，"
                    + "请从下拉里选，不要手打");
    /**
     * 🔴 方法码不是 §8.5 那 24 个之一。<b>与下面两个刻意分开</b>，
     * 三句错误码回答的是三个不同的问题（完整理由写在
     * {@code QlzgValuationMethodEnum} 的类注释里）：
     * 这个码压根不是评估方法 / 这个品类不允许用它 / 平台还没实现它。
     * 合成一句「方法不可用」的话，评估师无从判断该去改配置还是该等发版
     */
    ErrorCode CALCULATION_METHOD_UNKNOWN = new ErrorCode(1_042_006_009,
            "评估方法码「{}」不是 §8.5 声明的 24 个方法之一");
    ErrorCode CALCULATION_METHOD_NOT_IMPLEMENTED = new ErrorCode(1_042_006_010,
            "评估方法「{}」平台尚未实现（MVP 实现比较法 / 收益法 / 成本法 / 假设开发法四种），"
                    + "请改用其他方法或联系平台方");

    /**
     * 🔴 下面 011–017 这一组全是「<b>存得进去、查不出来</b>」的死行守卫。
     * 它们拦的不是非法数据（DDL 的 NOT NULL 与 nullable 已经拦了那一类），
     * 而是<b>合法但永远命中不了</b>的行：辖区码留空（{@code IN} 对 NULL 恒为假）、
     * 生效期倒挂（时点筛选恒为假）、三个值列全空（命中了也没有东西可冻结）。
     * 这三种行都会安静地躺在参数库列表里、看着像录好了，
     * 而四维回退永远走不到它 —— 表现是评估师反复看到「查不到参数」，
     * 去检查参数库却明明看得见那一行。
     * 完整推理见 {@code QlzgParamMapper} 与 {@code QlzgParamLookup} 的类注释。
     */
    ErrorCode PARAM_EFFECTIVE_RANGE_INVALID = new ErrorCode(1_042_006_011,
            "参数「{}」的生效日期 {} 晚于失效日期 {}，这一行在任何基准日上都命中不了。"
                    + "长期有效请把失效日期填 9999-12-31，不要留空");
    ErrorCode PARAM_VALUE_REQUIRED = new ErrorCode(1_042_006_012,
            "参数「{}」必须填一个值：数值、文本、复合值三者至少给一个。"
                    + "三个都空的行会被四维回退命中，而命中之后没有任何东西可以冻结进口径快照");
    ErrorCode PARAM_REGION_CODE_REQUIRED = new ErrorCode(1_042_006_013,
            "参数「{}」的辖区码必填：全国级参数请显式填 000000。"
                    + "留空的行是一条死行——辖区维度用 IN 匹配，而 IN 对 NULL 恒为假，"
                    + "所以它存得进去、列表里看得见，任何测算都用不到");
    ErrorCode PARAM_REGION_CODE_INVALID = new ErrorCode(1_042_006_014,
            "参数「{}」的辖区码「{}」不是 6 位国标行政区划码。"
                    + "码写错的行同样是死行：回退阶梯只会生成 000000 一级，这一行永远不在阶梯上");
    ErrorCode PARAM_VALUE_OUT_OF_RANGE = new ErrorCode(1_042_006_015,
            "参数「{}」的值 {} 超出品类 schema 声明的取值范围 [{}, {}]。"
                    + "最常见的原因是把百分数当成了小数填（资本化率 6% 应填 0.06）");
    ErrorCode PARAM_PLATFORM_ROW_IMMUTABLE = new ErrorCode(1_042_006_016,
            "参数「{}」是平台级参数（政府发布 / 准则给定，对每个机构本来就是同一份），"
                    + "本机构不能修改或删除它。要另一套口径请新建一条机构内部参数——"
                    + "它会在四维回退里以更高的具体度压过平台级那一条");
    ErrorCode PARAM_REFERENCED_BY_SNAPSHOT = new ErrorCode(1_042_006_017,
            "参数「{}」已被 {} 条口径快照引用，不能删除。快照的 param_id 指着它，"
                    + "删掉之后那份档案就追不回取值来源；要停用请把状态改成停用（保留行、退出回退）");

    ErrorCode PARAM_SNAPSHOT_NOT_EXISTS = new ErrorCode(1_042_006_018, "口径快照不存在");
    /**
     * 🔴 参数确认闸（§11.3.3，HITL 第 ① 闸）的<b>拒绝</b>码。
     * 它与 {@link #PARAM_NOT_FOUND_ANY_LEVEL} 刻意分开：后者说的是「库里没有」，
     * 这一条说的是「有，但评估师还没逐项确认过」。
     * 合并的话，「没录参数」与「录了没确认」在界面上是同一句话，
     * 而处置相反（前者去录，后者去看一眼点确认）
     */
    ErrorCode PARAM_CONFIRM_REQUIRED = new ErrorCode(1_042_006_019,
            "参数「{}」还没有经过评估师确认，不允许进入测算。"
                    + "参数确认闸是「AI 不签字、人在环上」的第一个落点：参数若由系统自动带入"
                    + "而评估师没看过就出稿，结论一旦错误，评估师无法主张「我确认过参数」");
    ErrorCode PARAM_CONFIRM_MODIFY_REASON_REQUIRED = new ErrorCode(1_042_006_020,
            "参数「{}」在确认闸上被改成了 {}，必须写明改动理由。"
                    + "改动只落进口径快照、不回写参数库，所以这句话是它唯一的留痕");
    ErrorCode PARAM_CONFIRM_ITEM_UNKNOWN = new ErrorCode(1_042_006_021,
            "提交上来的参数键「{}」不在标的「{}」本次要确认的清单里。"
                    + "通常是确认页开着的时候品类或标的属性被改过了，请重新打开确认页");

    /**
     * 🔴 下面 022–023 这一组是<b>比较法的案例集</b>专属错误，与
     * {@link #CALCULATION_INPUT_REQUIRED} 刻意分开。
     * 分成两个码的理由：参数缺了评估师去「参数确认闸」补，案例不可用要去「召回面板」重选，
     * 两条处置路径在界面上是两个不同的入口；合并成一句「缺少必需输入」会让评估师
     * 在参数页反复找一个压根不是参数的问题
     *
     * <p>🔴 三个槽位一个都不能少，而<b>少了不会报错</b>。
     * {@code StrUtil.format} 是「按顺序填 {}，多出来的实参直接丢弃」，
     * 所以这一条曾经只有两个 {} 而调用点给了三个实参
     * （{@code MarketComparisonMethod#calculate} 里抛 {@link #CALCULATION_CASE_UNUSABLE} 的那一处，
     * 它是全仓唯一一处），
     * 得到的是「终选的 市场比较法 条可比案例全部无法用于比较法测算：2。」——
     * 方法名进了条数的槽、条数进了原因的槽，而<b>每条案例各自算不出单价的原因被整个丢掉</b>：
     * 不抛异常、不写日志、界面上一句话也看不出来。
     * 那半句恰恰是评估师唯一能拿去核对的东西（「#13 分母缺失（建筑面积没填）」→ 去补面积；
     * 「#14 分子缺失（总价没填）」→ 去补总价），丢了之后他只能把两条案例全换掉，
     * 而真正的问题可能是导入漏了一列。
     * <p>守卫见 {@code QlzgErrorCodeArityGuardTest}：它扫全模块的
     * {@code exception(CODE, args…)}，比对实参个数与模板里 {} 的个数。
     */
    ErrorCode CALCULATION_CASE_UNUSABLE = new ErrorCode(1_042_006_022,
            "方法「{}」终选的 {} 条可比案例全部无法用于测算：{}。"
                    + "请回到召回面板换掉这些案例，或改用其他评估方法");
    ErrorCode CALCULATION_CASE_REQUIRED = new ErrorCode(1_042_006_023,
            "方法「{}」必须有已终选的可比案例才能测算，本次一条也没有。"
                    + "请先到召回面板选案例并终选");

    /**
     * 🔴 下面 024–027 是<b>引擎装配期</b>的四个错误。它们回答的是四个不同的问题，
     * 而其中两个（{@link #CALCULATION_OPERATOR_AMBIGUOUS}、{@link #CALCULATION_METHOD_DUPLICATE}）
     * 的受众根本不是评估师，是平台开发者 —— 但<b>刻意不做成启动期断言</b>：
     * 算子与方法的 Bean 是运行期按（算子码，品类）解析的，启动时无法枚举全部品类，
     * 所以只能在第一次真被调用时抛。抛出来的错误码要能让开发者一眼看出是代码缺陷
     */
    ErrorCode CALCULATION_OPERATOR_UNKNOWN = new ErrorCode(1_042_006_024,
            "算子码「{}」不是 §8.3 声明的六个算子之一");
    ErrorCode CALCULATION_OPERATOR_NOT_IMPLEMENTED = new ErrorCode(1_042_006_025,
            "算子「{}」在品类「{}」上尚未实现，本方法无法测算");
    ErrorCode CALCULATION_OPERATOR_AMBIGUOUS = new ErrorCode(1_042_006_026,
            "算子「{}」在品类「{}」上匹配到 {} 个实现（{}）。"
                    + "这是代码缺陷而不是配置问题：引擎不会「取第一个」，"
                    + "因为 Bean 的注册顺序随机器而变，取第一个等于让同一份输入在不同实例上算出不同结果");
    ErrorCode CALCULATION_METHOD_DUPLICATE = new ErrorCode(1_042_006_027,
            "评估方法「{}」被 {} 个实现类同时声明（{}）。这是代码缺陷而不是配置问题，"
                    + "引擎不会「取第一个」，理由同算子歧义");

    /**
     * 🔴 下面 028–030 是<b>案例终选</b>（写 {@code qlzg_case_match}）的三个错误。
     * {@link #CASE_MATCH_CASE_NOT_IN_CANDIDATES} 拦的是一次很现实的攻击面：
     * 终选接口收的是 caseId 列表，而召回是<b>实时算</b>的（辖区硬过滤 + 打分 + 截断），
     * 前端把一份过期的候选列表提交上来，或直接把 caseId 换成一条辖区外的案例，
     * 后端若照单全收，报告里就会出现一条「召回面板上从来没出现过」的可比案例 ——
     * 而 {@code qlzg_case_match} 是 I4 复核时 {@code cases.*} 事实的唯一来源，
     * R33（距离比）之类的规则会拿它当真
     */
    ErrorCode CASE_MATCH_NOT_EXISTS = new ErrorCode(1_042_006_028, "案例终选记录不存在");
    ErrorCode CASE_MATCH_REJECT_REASON_REQUIRED = new ErrorCode(1_042_006_029,
            "剔除案例「{}」必须写明理由。召回面板给出的候选被人为排除，"
                    + "这句话是它唯一的留痕（I4 的复核会问「为什么没用那条更近的案例」）");
    ErrorCode CASE_MATCH_CASE_NOT_IN_CANDIDATES = new ErrorCode(1_042_006_030,
            "案例「{}」不在标的「{}」本次召回的候选里，不能终选。"
                    + "通常是召回面板开着的时候案例库或标的属性被改过了，请重新打开召回面板");

    /**
     * 🔴 下面 031–048 是<b>结果确定</b>（写 {@code qlzg_calc_result}）的错误，I3-d。
     * 它们分三组，每组拦的是不同的东西：
     * <ol>
     * <li><b>032–037 拦「参与了什么」</b>：哪些测算能进这次综合。
     *     {@link #CALC_RESULT_CALCULATION_NOT_SUCCESS} 是最容易被当成多余的一条 ——
     *     一次 FAILED 的测算 {@code result_value} 是 NULL（那一列可空），
     *     若照单全收，算术平均会把 NULL 当 0 还是当跳过？两种都错：
     *     当 0 会让最终值凭空少一半，当跳过则让「参与了 3 个方法」这句话变成假的，
     *     而报告正文会照那句假话写「经三种方法测算」；</li>
     * <li><b>038–042 拦「权重」</b>：WEIGHTED 档的强制留痕。
     *     🔴 权重之和必须<b>正好</b>是 1（{@code compareTo}，不是 {@code abs(x-1)<eps}）：
     *     三分之一写不成有限小数，所以三项权重只能是 0.3334/0.3333/0.3333 ——
     *     这个「凑」的动作<b>本身就是要留痕的</b>，
     *     放松成容差的话，0.9 也能过，而最终值会 quietly 少 10%；</li>
     * <li><b>043–048 拦「结论与理由」</b>：R08 的写时前置。
     *     🔴 R08 是 BLOCK 级、在<b>复核</b>时才跑（I5），
     *     而这三条在<b>写</b>的时候就拦：等复核再拦的话，
     *     评估师已经把那句「经综合分析，综合确定」提交上来、
     *     报告也渲染出来了，改一次要走一整套修订流程。
     *     写时拦下他只需当场重写一句话。
     *     {@link #CALC_RESULT_FINAL_VALUE_TOO_LARGE} 同理：它防的是 R07（也是 BLOCK）
     *     在复核时对一个大得离谱的数恒命中。</li>
     * </ol>
     * 三组都<b>不</b>拦 {@code deviation_rate}：那个数是<b>算</b>出来的，不接受提交
     * （见 {@code QlzgCalcResultDO#deviationRate}）。
     */
    ErrorCode CALC_RESULT_NOT_EXISTS = new ErrorCode(1_042_006_031, "测算结果确定记录不存在");
    ErrorCode CALC_RESULT_CALCULATION_REQUIRED = new ErrorCode(1_042_006_032,
            "结果确定必须至少有一次成功的测算参与，本次一条也没有勾选。"
                    + "请先跑测算，再来做结果确定");
    ErrorCode CALC_RESULT_CALCULATION_NOT_BELONG = new ErrorCode(1_042_006_033,
            "测算「{}」不属于标的「{}」，不能参与本次结果确定");
    // 🔴 034 刻意抛错而不是去重：与案例终选那边「重复提交取后一条」不同，
    //    那里的重复不改变任何数值，这里的重复直接改变最终评估值。
    //    这句话是给开发者的，所以留在注释里 —— 文案里带 🔴 会被
    //    QlzgUserFacingTextGuardTest 拦下（三种渲染器都不解释它）
    ErrorCode CALC_RESULT_CALCULATION_DUPLICATE = new ErrorCode(1_042_006_034,
            "测算「{}」在参与清单里出现了 {} 次。重复参与会让它在算术平均里占两份、"
                    + "在加权里占两个权重，而报告上只写「经两种方法测算」。"
                    + "请把多出来的那一次从清单里去掉");
    ErrorCode CALC_RESULT_CALCULATION_NOT_SUCCESS = new ErrorCode(1_042_006_035,
            "测算「{}」（方法「{}」）的状态是「{}」而不是成功，不能参与综合。"
                    + "失败的测算没有结果值，请重跑它或把它从清单里去掉");
    ErrorCode CALC_RESULT_COMBINE_TYPE_INVALID = new ErrorCode(1_042_006_036,
            "综合方式「{}」不是 §11.4.3 的五种之一（单一方法/算术平均/加权平均/区间/专业判断）");
    ErrorCode CALC_RESULT_SINGLE_NEEDS_ONE = new ErrorCode(1_042_006_037,
            "综合方式为「单一方法」时只能有一次测算参与，本次给了 {} 次（{}）。"
                    + "要用多次测算请改成算术平均、加权平均或区间");
    ErrorCode CALC_RESULT_WEIGHTS_REQUIRED = new ErrorCode(1_042_006_038,
            "综合方式为「加权平均」时必须逐项给出权重与理由，本次一项也没给。"
                    + "平台「不」提供推荐权重 —— 权重是专业判断，替评估师填一个默认值"
                    + "等于让报告里那句「权重依据」变成平台的口径");
    ErrorCode CALC_RESULT_WEIGHTS_MISMATCH = new ErrorCode(1_042_006_039,
            "权重清单与参与测算的清单对不上：{}。每一次参与的测算都要有权重，"
                    + "没参与的不能有 —— 少一项等于它仍显示在依据清单里却对结果毫无贡献，"
                    + "多一项等于在给一次没参与的测算分权重");
    ErrorCode CALC_RESULT_WEIGHT_REASON_REQUIRED = new ErrorCode(1_042_006_040,
            "测算「{}」的权重必须写明理由。这句话是「凭什么它占 60%」唯一的留痕，"
                    + "而 R08 会读它");
    ErrorCode CALC_RESULT_WEIGHT_NOT_POSITIVE = new ErrorCode(1_042_006_041,
            "测算「{}」的权重必须大于 0，本次是 {}。不想让它参与就从清单里去掉它 —— "
                    + "留着一条权重为 0 的参与记录，报告里会写「经三种方法测算」而实际只用了两种");
    ErrorCode CALC_RESULT_WEIGHT_SUM_INVALID = new ErrorCode(1_042_006_042,
            "权重之和必须正好是 1，本次是 {}。三分之一写不成有限小数，"
                    + "三项请写 0.3334/0.3333/0.3333 —— 这个「凑」的动作本身就是要留痕的，"
                    + "放松成容差的话 0.9 也能过，而最终值会悄悄少 10%");
    ErrorCode CALC_RESULT_FINAL_VALUE_REQUIRED = new ErrorCode(1_042_006_043,
            "综合方式为「{}」时必须给出最终评估值。区间与专业判断这两档由评估师定值，"
                    + "系统不替他算；不给值的话大写金额也是空的，R07 会直接判 BLOCK");
    ErrorCode CALC_RESULT_FINAL_VALUE_OUT_OF_RANGE = new ErrorCode(1_042_006_044,
            "最终评估值 {} 不在参与测算的区间 [{}, {}] 内。"
                    + "区间档的上下界就是各方法结果的最小值与最大值，"
                    + "超出它意味着这个数不是从这几次测算来的 —— 要另给一个值请改用「专业判断」档，"
                    + "那一档不拦范围，但 R08 对它的理由要求最严");
    ErrorCode CALC_RESULT_DETERMINATION_REASON_REQUIRED = new ErrorCode(1_042_006_045,
            "取舍理由不能为空。《资产评估法》第二十六条与中评协〔2018〕35号第十四条(七)"
                    + "都要求说明多方法结果的取舍，这句话是 R08 判的那一句");
    ErrorCode CALC_RESULT_DETERMINATION_REASON_TOO_SHORT = new ErrorCode(1_042_006_046,
            "取舍理由只有 {} 个字，少于 R08 要求的 {} 个字。"
                    + "写清为什么采信这一个：市场活跃度、参数可靠度、方法适用性各占几分");
    ErrorCode CALC_RESULT_DETERMINATION_REASON_BAN_ONLY = new ErrorCode(1_042_006_047,
            "取舍理由去掉套话（{}）之后就没有内容了。R08 判的是「剔掉禁语之后还剩多少」，"
                    + "不是字数 —— 一句「经综合分析，综合确定」有 10 个字，而它什么也没说");
    ErrorCode CALC_RESULT_FINAL_VALUE_TOO_LARGE = new ErrorCode(1_042_006_048,
            "最终评估值 {} 超出中文大写金额能表达的上限（不含 {} 元）。"
                    + "decimal(24,2) 存得下它，但「大写金额」那一列写不出来 —— "
                    + "而 R07（大小写金额一致，BLOCK）读的就是那一列，"
                    + "写不出来的话每一份含这个数的报告都定不了稿。"
                    + "请先核对是否把「万元」当成了「元」填进来");

    // ---------- 因素级修正明细（qlzg_case_adjustment）1-042-006-049 ----------
    // 🔴 放在「参数与测算」段而不是「案例与可比」段，照的是 CASE_MATCH_*（1_042_006_030）
    //    的先例：这两张表都是【跟着一次测算走】的案例侧数据，
    //    而 1-042-005 段管的是案例库本身（qlzg_case / qlzg_case_source）的录入与去重
    ErrorCode CASE_ADJUSTMENT_FROZEN = new ErrorCode(1_042_006_049,
            "这一格因素明细已于 {} 随口径一起冻结，不可再改。"
                    + "要改请重新发起一次测算：冻结的意义就是让已出报告的算式对得上纸面，"
                    + "就地改一格会让归档的 input_snapshot 与真实计算用的数不一致");
    ErrorCode CASE_ADJUSTMENT_FACTOR_UNKNOWN = new ErrorCode(1_042_006_050,
            "因素键「{}」在品类 {} 的 param_schema 里不存在，或它没有声明 factor_group。"
                    + "只有声明了 factor_group 的项才是可填的因素项 —— "
                    + "没声明的话它不参与类别合计，填进去的系数不会被任何算式读到，"
                    + "而界面上看不出区别");
    ErrorCode CASE_ADJUSTMENT_COEFFICIENT_OUT_OF_RANGE = new ErrorCode(1_042_006_051,
            "因素「{}」的系数 {} 超出品类声明的区间 [{}, {}]。"
                    + "100 表示「与估价对象无差异」，区间是用来挡住把「102」写成「10200」这类量纲错误的 —— "
                    + "单个因素的系数会进入类别合计，再变成 100 除以合计，"
                    + "一个量纲错误会让整条修正链的连乘积跑到 R34 的 [0.6, 1.6] 之外");
    // 🔴 这里刻意抛错而不是兜一个默认值：兜出来的系数看起来是个正常的数，
    //    报告照出、无异常，而那是要归档 30 年的数字。
    //    ⚠️ 这句话【只能】写在注释里：ErrorCode 的文案会原样显示给评估师，
    //    而 QlzgUserFacingTextGuardTest 禁 🔴（ElNotification 的 title、Excel 批注、
    //    导入明细三种渲染器都不认识它，也不会解释 HTML）
    ErrorCode CASE_ADJUSTMENT_AGGREGATE_INVALID = new ErrorCode(1_042_006_052,
            "类别「{}」的合计 {} 非法：{}。"
                    + "合计的算式是「各项系数之和 − (项数 − 1) × 100」，"
                    + "所以 53 项全填 100 时合计正好是 100（表示无差异）。"
                    + "合计为 0 或负数意味着修正系数「100 ÷ 合计」无意义 —— "
                    + "请回到因素明细页核对系数是不是填错了量纲（100 表示无差异，不是 1.00）");
    // 🔴 这里刻意不回落到快照上的代表值（各案例系数的平均值）：回落之后几个案例会共用一个系数，
    //    比准价格接近但不等，报告照出、全程 200 无异常，而纸上写的是「逐案修正」。
    //    同上一条，这句话不进文案
    ErrorCode CALCULATION_CASE_COEFFICIENT_MISSING = new ErrorCode(1_042_006_053,
            "{}：逐案修正系数缺失 —— {}。"
                    + "这一行的口径是「每个案例一套修正系数」，而本次算式取不到其中某一个，"
                    + "请回到因素明细页把这些案例的系数录全再重算");
    // 🔴 编号在 053 之后，而它属于上面那一组 CASE_ADJUSTMENT_*：
    //    本文件按编号升序排，而错误码一旦发出去就是数据（日志、前端文案、api_error_log 里都是它），
    //    重排等于一次迁移。所以新码一律追加在段末，不要为了「同族挨着」去改别人的号
    ErrorCode CASE_ADJUSTMENT_GRID_FROZEN = new ErrorCode(1_042_006_054,
            "这一格是新增的（案例编号 {} × 因素「{}」），而本网格已于 {} 随口径一起冻结。"
                    + "冻结时缺的格子按「无差异」计入合计，事后补上一行会让实时合计移动，"
                    + "而冻在快照里的系数与已经发出去的那份报告都不会跟着变。"
                    + "要补请重新发起一次测算");

    // ========== 报告与模板 1-042-007-000 ==========

    ErrorCode TEMPLATE_NOT_EXISTS = new ErrorCode(1_042_007_000, "报告模板不存在");
    ErrorCode TEMPLATE_NOT_PUBLISHED = new ErrorCode(1_042_007_001, "报告模板「{}」尚未发布，不能用于成文");
    ErrorCode TEMPLATE_PLACEHOLDER_NOT_CLOSED = new ErrorCode(1_042_007_002,
            "模板「{}」有 {} 个占位符没有映射到字段，不允许发布：{}");
    ErrorCode TEMPLATE_VERSION_NOT_EXISTS = new ErrorCode(1_042_007_003, "报告模板版本不存在");
    ErrorCode TEMPLATE_VERSION_IMMUTABLE = new ErrorCode(1_042_007_004,
            "模板版本一经发布即不可变。要改请发布新版本——报告要撑 30 年档案，改掉历史版等于让旧报告渲染不出来");
    ErrorCode TEMPLATE_PARSE_FAILED = new ErrorCode(1_042_007_005, "模板文件解析失败：{}");
    ErrorCode REPORT_NOT_EXISTS = new ErrorCode(1_042_007_006, "报告不存在");
    ErrorCode REPORT_NO_DUPLICATE = new ErrorCode(1_042_007_007, "报告编号「{}」在本机构内已存在");
    ErrorCode REPORT_FIELD_NOT_EXISTS = new ErrorCode(1_042_007_008, "报告字段不存在");
    ErrorCode REPORT_IMMUTABLE_AFTER_FINALIZED = new ErrorCode(1_042_007_009,
            "报告已定稿，不能再改。要修订请新建版本——旧版本必须永久保留（《资产评估法》第二十九条）");
    ErrorCode REPORT_RENDER_FAILED = new ErrorCode(1_042_007_010, "报告渲染失败：{}");
    ErrorCode REPORT_PLACEHOLDER_REMAINING = new ErrorCode(1_042_007_011,
            "还有 {} 处占位符没有填完，出稿会交付一份半成品。请补齐后再定稿。"
                    + "若在报告里看不到那一处，说明它是名字语法不合规的写法"
                    + "（连字符、空格或少一个右括号），渲染器认不出来、会原样印在纸上");
    ErrorCode REPORT_TYPE_INVALID = new ErrorCode(1_042_007_012,
            "交付物类型「{}」不认识。一次评估出两份 Word：TECHNICAL 技术报告（给评审会的四十页）"
                    + "与 RESULT 结果报告（给委托方的两页纸），两者各绑一个模板版本");
    ErrorCode REPORT_TYPE_CALC_SHEET_NOT_CREATABLE = new ErrorCode(1_042_007_013,
            "测算成果表不走「创建报告」这条路。它是 Excel（fastexcel + 真公式 =案例表!C5），"
                    + "没有 docx 模板，而 qlzg_report.template_version_id 是 NOT NULL —— "
                    + "从这条路建出来的行会指向一个根本不参与渲染的模板版本，"
                    + "且 word_file_id 永远填不上，于是它永远定不了稿。请从测算页直接导出计算成果表");
    ErrorCode REPORT_SECTION_SCHEMA_INVALID = new ErrorCode(1_042_007_014,
            "模板版本「{}」冻结的章节结构不可用：{}。它来自品类「{}」的 section_schema 快照 —— "
                    + "品类改过之后旧版本不会跟着变，所以要修的是品类定义，然后重新发布模板");
    ErrorCode TEMPLATE_REPORT_TYPE_MISMATCH = new ErrorCode(1_042_007_015,
            "模板「{}」是{}，不能用来出{}。一次评估出两份 Word，各绑一个模板版本 —— "
                    + "拿技术报告的模板出结果报告，交付给委托方的会是四十页而不是一致的两页纸，"
                    + "而这份交付物【内容全对、类型全错】，任何复核规则都不会拦它");
    ErrorCode TEMPLATE_FIELD_KEY_UNKNOWN = new ErrorCode(1_042_007_016,
            "模板「{}」有 {} 个占位符映射到了品类「{}」字段清单之外的键：{}。"
                    + "允许的键 = 品类 param_schema 的键 ∪ section_schema 声明的键 ∪ 平台结构件 —— "
                    + "映射到一个不存在的键，渲染时那一处会被清空，纸上留一块空白");
    ErrorCode TEMPLATE_PLACEHOLDER_INVISIBLE = new ErrorCode(1_042_007_017,
            "模板「{}」有 {} 处占位符渲染器认不出来，会原样印在报告上：{}。"
                    + "请在 Word 里按提示改掉后重新上传 —— 平台不代改你的 docx，"
                    + "因为改 run 结构会重新分配加粗与倾斜，那是在动你的版式");
    ErrorCode TEMPLATE_CURRENT_VERSION_INCONSISTENT = new ErrorCode(1_042_007_018,
            "模板「{}」的当前版指针与版本表的 is_current 标记不一致（指针指向 {}，"
                    + "而标记为当前的是 {}）。两列互为校验，出现不一致说明有一次发布"
                    + "只写了一半就中断了 —— 请先重新发布一次修复，不要直接改库");
    ErrorCode TEMPLATE_SEAL_POSITION_INVALID = new ErrorCode(1_042_007_019,
            "签章位「{}」的坐标不合法：{}。存的是相对页宽页高的比例（0 到 1），不是绝对毫米 —— "
                    + "存毫米的话机构一改页边距、一换纸张，所有签章位全废");
    ErrorCode TEMPLATE_PLATFORM_NOT_EDITABLE = new ErrorCode(1_042_007_020,
            "「{}」是平台公共模板，不能直接改。请复制一份成为本机构的模板再改 —— "
                    + "改公共模板会影响所有机构，而机构模板里有各自的执业习惯与免责声明措辞");
    ErrorCode TEMPLATE_CHANGE_NOTE_REQUIRED = new ErrorCode(1_042_007_021,
            "「{}」已经是第 {} 版，发布时必须写一句本版改了什么。模板改版会影响后续所有报告的版式，"
                    + "无理由的改版是事故源；30 年后翻档案的人要能回答「这一版为什么和上一版不一样」");
    ErrorCode TEMPLATE_DELETE_HAS_PUBLISHED_VERSION = new ErrorCode(1_042_007_022,
            "「{}」已经发布过 {} 个版本，不能删除。qlzg_report 记的是 template_version_id，"
                    + "删掉模板行会让那些历史报告指向一个查不到的模板，而它们在 30 年档案里还要能重新渲染。"
                    + "要停用请在模板列表里把它标为不发布新版本");
    ErrorCode TEMPLATE_FILE_NOT_READABLE = new ErrorCode(1_042_007_023,
            "模板「{}」的 docx 原件读不出来（文件编号 {}）：{}。它可能已被清理或跨租户不可见 —— "
                    + "重新上传一次即可修复草稿，但【已发布版本】的原件读不出来是档案事故，要查存储");
    ErrorCode TEMPLATE_PLATFORM_GENERATE_FAILED = new ErrorCode(1_042_007_024,
            "品类「{}」的平台公共模板生成失败：{}。工厂按品类的 section_schema 生成 docx，"
                    + "失败通常意味着品类的章节树不可用 —— 请先修品类定义（脚本 06）再重试");
    ErrorCode TEMPLATE_NO_DOCX = new ErrorCode(1_042_007_025,
            "模板「{}」还没有上传 docx 原件，{}做不了。占位符清单只能从字节里扫出来 —— "
                    + "库里没有第二份「这份模板有哪些占位符」的记录，那是刻意不留的："
                    + "两份拷贝漂开的时候不报错，表现是面板上有一个占位符、渲染出来却没有");
    ErrorCode TEMPLATE_REPORT_TYPE_NOT_DOCX = new ErrorCode(1_042_007_026,
            "「{}」不能建成报告模板。测算成果表是 Excel（fastexcel + 真公式 =案例表!C5），"
                    + "没有 docx 模板可设计；给它建一个模板行会得到一份永远发布不了的草稿 —— "
                    + "闸 B 的三道全部以 docx 字节为输入，而它一个字节也没有");
    ErrorCode TEMPLATE_MAPPING_EDIT_UNKNOWN = new ErrorCode(1_042_007_027,
            "本次提交的 {} 条映射编辑一条也没对上模板里的占位符：{}。placeholder 必须传【占位符原文】"
                    + "（含花括号与语法符号，例如 {{#case_table}}），传名字（case_table）会一条都对不上 —— "
                    + "而「保存成功、什么都没变」正是它的表现，所以这里当场报错，不静默忽略");
    ErrorCode REPORT_FIELD_KEY_UNKNOWN = new ErrorCode(1_042_007_028,
            "字段键「{}」不在报告({})的合法集合里。合法集合 = 品类「{}」param_schema 的键 "
                    + "∪ 该报告所用模板版本冻结的 section_schema 声明的 field_keys。"
                    + "允许集合外的键，等于允许机构通过「加一个字段」把任意文本塞进报告正文 —— "
                    + "那段文本没有准则条款号背书，也不会被任何一条复核规则读到");
    ErrorCode REPORT_FIELD_KIND_INVALID = new ErrorCode(1_042_007_029,
            "字段种类「{}」不认得，只接受 TEXT / AMOUNT / RATE / AREA / COUNT / DATE 六个之一。"
                    + "这一列是闸 A 的判据（AI 不许产数字），拼错一个字母就会让那道闸少查一类");
    ErrorCode REPORT_FIELD_SOURCE_TYPE_INVALID = new ErrorCode(1_042_007_030,
            "值的来源「{}」不认得，只接受 MANUAL / PHRASE / CALC / PARAM / EXTRACT / AI / DEFAULT "
                    + "七个之一。这一列决定要不要标红，拼错会让 R16 少拦一处");
    ErrorCode REPORT_FIELD_VALUE_SHAPE_INVALID = new ErrorCode(1_042_007_031,
            "字段「{}」的值形状不对：{}。四态（value_str / value_num / value_date / value_json）"
                    + "一行只填一态，由 field_kind 决定是哪一态。同时填两态在库里完全合法、渲染也不报错，"
                    + "而取哪一态取决于代码里的判断顺序 —— 跨态的诉求本来就是「换一个字段」，"
                    + "不是「改一个字段」");
    ErrorCode REPORT_FIELD_NOT_MARKED = new ErrorCode(1_042_007_032,
            "字段「{}」没有标红，不需要确认。确认一个没有标红的字段是一次误操作，"
                    + "而它写下去会得到一行 is_confirmed=1 AND is_marked=0 —— "
                    + "一个「确认过但没什么要确认」的行，它在统计「评估师认真看了多少红标」时是假分子");
    ErrorCode REPORT_SECTION_NOT_IN_REPORT = new ErrorCode(1_042_007_033,
            "章节({})不属于报告({})。章节树是立项那一步按品类 section_schema 实例化的，"
                    + "挂到别的报告上等于把一份已导出报告的章节搬到另一份上去");
    ErrorCode REPORT_FIELD_NOT_EDITABLE = new ErrorCode(1_042_007_034,
            "报告({})当前状态下字段不能再改（已作废，或状态不是本系统认得的那几个）。"
                    + "作废是一份报告的终点：它的字节可能已经交出去过了，"
                    + "之后再改库里的值会让纸面与档案不是同一份东西，而作废本身不再留第二次痕。"
                    + "要重出请新建一份");
    ErrorCode REPORT_FIELD_NOT_IN_REPORT = new ErrorCode(1_042_007_035,
            "字段({})不属于报告({})。改一格值时必须同时提交字段编号与报告编号，"
                    + "两者对不上就只有两种可能：前端把上一份报告的字段编号带过来了，"
                    + "或者有人想把一份报告里已经确认过的值搬到另一份上去 —— "
                    + "后者会让「这一格由谁在哪份报告上确认过」这条链指向一份它没确认过的报告");
    ErrorCode REPORT_COMPOSE_NOT_ALLOWED = new ErrorCode(1_042_007_036,
            "报告({})当前是{}，不能成文。已定稿的报告重渲染一次，就会把已经交出去的那份字节"
                    + "悄悄换成另一份，而报告号没变、库里也没有任何一行记录这件事 —— "
                    + "《资产评估法》第二十九条要的是 15 / 30 年后能原样复现，"
                    + "要改请新建一份报告或走修订版本");
    ErrorCode REPORT_WORD_FILE_MISSING = new ErrorCode(1_042_007_037,
            "报告({})还没有成稿的 Word 文件。草稿阶段允许「只填字段、还没渲染」，"
                    + "请先点一次成文；若这一格填的是文件编号而不是报告编号，"
                    + "说明那份文件已不在 infra_file 里（跨租户不可见时也是这个结果）");

    /**
     * 定稿那几道闸里<b>唯一一道拦「交付物与事实源不一致」</b>的闸，其余几道是
     * {@link #REPORT_WORD_FILE_MISSING}（至少成文过一次）、
     * {@link #REPORT_PLACEHOLDER_REMAINING}（渲染产物上没有残留占位符）、
     * {@link #REPORT_VALUE_MISSING}（渲染产物上没有取不到值的格子）、
     * {@link #GATE_C_REDLINE}（标红字段逐条确认过）。
     *
     * <p>🔴 它们读的都是<b>成文那一刻</b>写下来的事实，而字段值在成文之后还能改。
     * 少了这一道，评估师「成文 → 看到某个数不对 → 回左栏改那一格 → 直接定稿」
     * 会几道全绿，而交出去的纸上那个数与 {@code qlzg_report_field} 里的值不是同一个，
     * 全程 200 无异常，界面上那份 Word 的下载按钮照常亮着。
     *
     * <p>🔴 I5 的 R07（中文大写与数字一致）<b>抓不到</b>它：R07 比的是同一份 docx 里的两处，
     * 两处都来自那次陈旧的渲染，自洽得很。所以这一道闸不能等到 I5。
     */
    ErrorCode REPORT_COMPOSE_STALE = new ErrorCode(1_042_007_038,
            "报告({})在你成文之后又改过字段值，那份 Word 已经不是库里的值了。"
                    + "请重新成文再定稿——定稿的语义是「这一版就是交付物」，"
                    + "而一份与字段表对不上的交付物，机器复核也抓不到");
    /**
     * 第 2 版及以后定稿必须写明本版改了什么，第 1 版不要求。
     *
     * <p>🔴 与 {@code TEMPLATE_CHANGE_NOTE_REQUIRED} 是同一条纪律、同一句话：
     * 第 1 版没有「变更」，强制它只会让所有人写「初始版本」，
     * 而一个所有人都写同一句话的字段等于没有字段。
     *
     * <p>🔴 它落在 {@code qlzg_report_version.change_summary} 上，而那一行是
     * §9.4 纪律 1 要求的「旧版本永久保留」的载体 ——
     * 30 年后要能回答「这份报告为什么出了两版」，
     * 靠的是这句话，不是两个 docx 的字节 diff。
     */
    ErrorCode REPORT_CHANGE_SUMMARY_REQUIRED = new ErrorCode(1_042_007_039,
            "第 {} 版定稿必须写明本版改了什么（500 字以内）。"
                    + "第 1 版不要求——它没有「变更」，强制它只会让所有人写「初始版本」");

    /**
     * 定稿闸里<b>唯一一道拦「渲染产物上有取不到值的格子」</b>的闸。
     *
     * <p>🔴 它<b>不是</b> {@link #REPORT_PLACEHOLDER_REMAINING} 的第三种写法，
     * 也不能并进 R10：那两个计数器认的是<b>花括号</b>，而
     * {@code QlzgReportRenderModel} 刻意把缺值渲成<b>不带花括号</b>的 {@code 【缺值】field_key}
     * （带了就会与「渲染器没认出来的占位符」混成同一个数，而两者的修法完全不同）。
     * 于是那一维<b>曾经无人看守</b>：一份 {@code total_price} 全空的报告成文之后
     * 两个占位符计数都是 0，R10 通过、定稿通过，
     * 交付出去的法定报告上印着「【缺值】total_price」，全程 200 无异常。
     *
     * <p>🔴 这一道闸与复核档位<b>无关</b>，理由与相邻那道占位符闸逐字相同：
     * ADVISORY / OFF 档下 R10 不拦人，而出稿期的闸是产品自己的闸，
     * 不该跟着机构的复核配置一起松掉 —— 机构可以把复核降到 ADVISORY，
     * 但<b>没有任何一种机构内控配置</b>应该允许交付一份印着「【缺值】」的报告。
     *
     * <p>⚠️ 报错文本<b>刻意不说「纸上有 N 处」</b>：那个数数的是<b>去重后的模型键</b>，
     * 一个占位符在四十页里出现十次只算 1。让评估师去找第 N 处，他会找不到。
     * 要看是哪几个键，去成文响应里的 {@code missing} 清单（那才是名字）。
     */
    ErrorCode REPORT_VALUE_MISSING = new ErrorCode(1_042_007_040,
            "报告({})成稿上有 {} 个格子取不到值，纸上印的是「【缺值】字段键」或「【未映射】占位符名」。"
                    + "请回到报告编辑器把这几格填上（标着【未映射】的要去模板的映射面板绑一个字段），"
                    + "然后重新成文再定稿——这一道闸与机构的复核档位无关，"
                    + "降到 ADVISORY 或 OFF 也不会放过一份印着【缺值】的交付物");
    /**
     * 🔴 I6-a 往出稿期闸 B 里加的这一道：数值字段必须<b>至少有一条</b>溯源
     *
     * <p>判据是 {@code qlzg_report_field.provenance_id IS NULL} 且
     * {@code QlzgReportFieldKindEnum#isNumeric()}（AMOUNT / RATE / AREA / COUNT / DATE，
     * 🔴 DATE 也算：日期不是数，但同样是被算出来或查出来的，
     * 「评估基准日 2026-01-01」也要答得出是谁定的）。
     * 文字字段<b>不在</b>这一道里：M0 下一段话术正文的溯源挂在
     * {@code qlzg_phrase.clause_ref} 与 TEMPLATE 类溯源上，
     * 而那一列的覆盖率由 R15 / R31 / R36 管，塞进本闸会把「段落没溯源」
     * 与「数字没溯源」合成一个数，两者的修法完全不同。
     *
     * <p>🔴 §11.8.3 的要求是「每一个数值字段至少一条溯源行，覆盖率不足 100% 由
     * R15 / R31 / R36 拦」，而本闸是那三条之外的<b>产品自己的</b>一道：
     * 那三条是机构可配的复核规则（ADVISORY / OFF 档下不拦人），
     * 而「交付出去的法定报告上有一个数字答不出出处」与
     * 「纸上印着【缺值】」是同一档次的硬伤 —— 所以它与复核档位<b>无关</b>，
     * 理由与 {@link #REPORT_VALUE_MISSING} 逐字相同。
     *
     * <p>⚠️ 报错文本给出<b>前几个字段键</b>而不是只给条数：
     * 一份报告二十几格，只说「还有 7 个」的话处置方式只能是「把整份报告翻一遍」，
     * 与 {@code GATE_C_REDLINE} 当初只给条数时被评审退回是同一条理由。
     */
    ErrorCode REPORT_NUMERIC_FIELD_UNTRACED = new ErrorCode(1_042_007_041,
            "报告「{}」还有 {} 个数值字段没有任何溯源，不能定稿：{}。"
                    + "请在报告编辑器里给这几格挂上依据（数字只能来自测算、参数、资料抽取或人工录入，"
                    + "人工录入的那一格要写清是谁在哪一天填的）——"
                    + "这一道闸与机构的复核档位无关，降到 ADVISORY 或 OFF 也不会放过"
                    + "一个答不出出处的数字");

    /**
     * 🔴 I6-b 的红标端点报的：那一版<b>行</b>不在
     *
     * <p>🔴 与 {@link #REPORT_NOT_EXISTS} 分开，不是「顺手多一个码」：
     * 报告在、而第 N 版不在，说的是两件不同的事 ——
     * 前者是「你给的编号不对」，后者是「这份档案缺了一版」。
     * 版本号只增不回退（{@code QlzgReportVersionDO#versionNo} 的注释），
     * 所以「第 3 版在、第 2 版不在」意味着档案被动过，
     * 报成「报告不存在」会把排查方向整个带到「编号填错了」上去。
     *
     * <p>⚠️ 第 1 版<b>不</b>报这个错：它没有上一版可比，而「没有上文」不是「缺档案」，
     * 走的是 {@code firstVersion = true} + 一句会被印出来的理由。
     */
    ErrorCode REPORT_VERSION_NOT_EXISTS = new ErrorCode(1_042_007_042,
            "报告({})的第 {} 版不存在。版本号只增不回退，所以缺号意味着档案被动过——"
                    + "请联系管理员核对这一版的原文，不要直接重新定稿补一版");

    /**
     * 🔴 定稿闸 B 的<b>第 0 道</b>：这一份成文产物<b>没有</b>闸 B 的测量记录
     *
     * <p>判据是五列里任一为 {@code NULL}：{@code placeholder_remaining} /
     * {@code placeholder_scan_hits} / {@code value_missing_count} /
     * {@code empty_placeholder_count} / {@code mark_missing_count}。
     * {@code NULL} 表示「没有这一份产物的测量记录」，{@code 0} 表示「测过了、一个都没有」——
     * 两者<b>不是一回事</b>，而它们曾经在库里长得一模一样：
     * 中间两列由脚本 21 / 23 后加，加列时都是 {@code NOT NULL DEFAULT 0}，
     * 于是那一刻库里已有的行全部拿到一个<b>看起来像测量结果</b>的 0，
     * 而它们的 docx 从来没被 scanner 扫过、也从来没被渲染模型数过缺值。
     *
     * <p>🔴 那个假 0 会一路放行：闸 B 原先写的是 {@code == null ? 0}，
     * R10 的事实装载写的是 {@code zeroIfNull(...)}，两边都替它宣称「干净」，
     * 一份纸上印着 {@code &#123;&#123;building-area&#125;&#125;} 或「【缺值】total_price」的
     * 报告就此定稿、归档，全程 200 无异常。脚本 23 第 2.2 节自己把这一批存量交给了 I6，
     * 本错误码与脚本 31 就是那次处置。
     *
     * <p>🔴 脚本 43 加的最后两列（R55 的两个判据）<b>生下来就是可空</b>，
     * 于是存量行是 {@code NULL} 而不是假 0 —— 但后果<b>更重</b>，不是更轻：
     * 装载器对它们同样走 {@code zeroIfNull}，而 R55 的 expr 是 {@code == 0}，
     * 所以「没测过」与「纸上是干净的」在 env 里长得一模一样，
     * R55 会对<b>全部</b>存量报告恒绿。把它们并进这一道 NULL 闸，
     * 就是为了不让「恒绿的 BLOCK」这种形状出现在库里。
     *
     * <p>⚠️ 出路只有<b>重新成文一次</b>，报错文本也就只说这一句：
     * {@code QlzgReportComposeServiceImpl} 无条件调
     * {@code QlzgReportMapper#updateComposeCounts}，五列一次 UPDATE 写完，
     * 所以重新成文之后 {@code NULL} 必然消失，不需要任何人工判断。
     *
     * <p>🔴 刻意<b>不</b>在这里替它补测（把已出稿的 docx 读回来重扫一遍）：
     * 那要让定稿这道闸依赖对象存储，而架构守卫 A2 恰恰禁止在
     * {@code FileUsageReconcileJob} 与 {@code SealImageController} 之外调
     * {@code FileClient#getContent}（§1.9 / 测试 #36）。为一批存量报告凿这个洞不值得。
     *
     * <p>🔴 与复核档位<b>无关</b>，理由与 {@link #REPORT_VALUE_MISSING} 逐字相同：
     * 出稿期的闸是产品自己的闸，不该跟着机构的内控配置一起松掉。
     */
    ErrorCode REPORT_COMPOSE_COUNTS_UNMEASURED = new ErrorCode(1_042_007_043,
            "报告({})的这一份成稿没有闸 B 的测量记录，不能定稿：库里那五个计数"
                    + "（残留占位符、扫描命中、缺值格子、纸上空占位符、纸上残留标记）"
                    + "至少有一个是空的，"
                    + "空的意思是「这一份 Word 从来没被测过」，不是「测过了、一个都没有」。"
                    + "请在报告作业台上重新成文一次——成文会把五个数一起写回去，"
                    + "然后再定稿。这一道闸与机构的复核档位无关，降到 ADVISORY 或 OFF 也不会放过");

    /**
     * 一格值<b>没有指定章节</b>，而这一版模板冻结的章节树里有<b>不止一节</b>声明了这个键
     *
     * <p>🔴 两个占位符依次是：{@code field_key}、声明它的章节码（顿号连接，按文档顺序）
     *
     * <p>🔴 报出来而不是「挑排在前面的那一节」，理由与
     * {@code QlzgSectionSchema#sectionCodesDeclaring} 返回<b>清单</b>是同一条：
     * 挑错一节的表现是<b>复核看不见这一格</b> ——
     * {@code QlzgRuleFactLoader} 按 {@code section_id} 分组装载 {@code sections.*} 那批事实，
     * 而渲染走的是<b>另一份不分组</b>的索引（{@code QlzgReportRenderModel#indexByFieldKey}），
     * 于是 Word 上印着这一段字、复核清单上那一节恒为 0 字，
     * R20 / R21 / R25 / R27 一起判红，而<b>全过程 200、无异常、无日志</b>。
     * 评估师看到的是一份「明明写了却说没写」的报告，排查方向会跑到规则配置上去。
     *
     * <p>⚠️ 出路是<b>在那一节里填</b>：报告作业台按节分页，存值时带上当前节的编号，
     * 所以从页面上填天然撞不到本码。撞到的是脚本与第三方调用 ——
     * 它们照着一份字段清单批量写值，而那份清单上没有章节这一列。
     */
    ErrorCode REPORT_FIELD_SECTION_AMBIGUOUS = new ErrorCode(1_042_007_044,
            "字段「{}」没有指定章节，而这一版模板冻结的章节树里【{}】这几节都声明了它，"
                    + "服务端不能替你挑：挑错的那一节会让复核看不见这一格"
                    + "（值照样渲进 Word，清单上那一节恒为 0 字），而全过程不报错。"
                    + "请在其中一节的作业台上填这一格，或由调用方显式传 sectionId");

    // ========== 复核与闸口 1-042-008-000 ==========
    // 🔴 1_042_008_000 ~ 1_042_008_009 刻意留空：REVIEW_MODE_LOCKED_STATUTORY 撤回后
    //    编号保留不复用（见类注释），本段从 010 起编号。

    ErrorCode REVIEW_NOT_EXISTS = new ErrorCode(1_042_008_010, "复核运行记录不存在");
    ErrorCode REVIEW_RULE_NOT_EXISTS = new ErrorCode(1_042_008_011, "复核规则「{}」不存在");
    ErrorCode REVIEW_RULE_EXPR_INVALID = new ErrorCode(1_042_008_012,
            "规则「{}」的判定表达式无法编译：{}。只存自然语言描述等于规则改一次要发一次版");
    ErrorCode REVIEW_RULE_SEVERITY_NOT_ALLOWED = new ErrorCode(1_042_008_013,
            "法域为「专家指引」的规则不得配 BLOCK——建议性文件不能产生强制性拦截（优先级 5 永不升级）");
    /**
     * 铁律 1（§11.20.4）的保存期那一道。三个占位符依次是：规则码、<b>出事的列</b>、命中的路径
     *
     * <p>🔴 扫描面是<b>三列</b>，不只是 {@code expr}：两个模板列与它共用同一个变量命名空间，
     * 一个 {@code ${subject.ext.内部风险等级}} 同样坏铁律 1 ——
     * 而 {@code QlzgRuleFactLoader} 压根不装载扩展字段，那个占位符渲染不出来、
     * {@code renderTemplate} 又对查不到的原样留着，于是评估师在命中提示上读到一句带着
     * {@code ${subject.ext.内部风险等级}} 的文案，全程不报错。
     *
     * <p>🔴 列名必须报出来，因为<b>三列的修法不一样</b>：{@code expr} 里引用 ext 要换判定字段，
     * 模板里引用 ext 只是删掉那个占位符（判定逻辑一行都不用动）。
     * 不报列名的话用户会去改 expr，改完再保存一次才看见真正错的是模板。
     *
     * <p>⚠️ 启动期那一道（{@code QlzgStartupAssertion}）<b>刻意不用本码</b>：
     * 启动期没有请求、没有响应体、没有全局异常处理器来翻译错误码，
     * 一个数字对读启动日志的运维没有用处，他要的是规则编号与那一列的原文。
     * 两边共用的是<b>判据</b>（{@code QlzgRuleExprPaths#extPathsOf} /
     * {@code #templateExtPathsOf}），不是报错的形状
     */
    ErrorCode REVIEW_RULE_REFERENCES_EXT_JSON = new ErrorCode(1_042_008_014,
            "规则「{}」的{}引用了 ext_json 路径「{}」。机构自定义字段不可索引、语义各家不同，"
                    + "复核规则绝不能落在上面：判定落在上面会让同一条规则在不同机构得出不同结论，"
                    + "文案落在上面则渲染不出来、原样印在命中提示上");
    ErrorCode GATE_C_BLOCKED = new ErrorCode(1_042_008_015,
            "机器复核（ENFORCE 档）还有 {} 条 BLOCK 未清零，报告不能定稿。逐条处置或按机构制度降级复核档位");
    ErrorCode REVIEW_WAIVER_REASON_REQUIRED = new ErrorCode(1_042_008_016, "关闭或降级复核必须写明理由，不能留空白");
    ErrorCode REVIEW_OFF_UNTRACED = new ErrorCode(1_042_008_017,
            "复核档位为 OFF 但没有对应的降级留痕记录。《资产评估法》第二十六条要求责任落到人，"
                    + "无法回答「谁在什么时候决定不跑」就不允许出稿");
    ErrorCode REVIEW_WAIVER_NOT_EXISTS = new ErrorCode(1_042_008_018, "复核降级留痕记录不存在");
    ErrorCode GATE_A_NUMERIC_LEAK = new ErrorCode(1_042_008_019,
            "AI 生成的内容不得直接写进数值类字段「{}」（它是{}类字段，闸 A 的判据就是 field_kind）。"
                    + "若放开，八类溯源就在说谎，而溯源是本平台卖的东西");
    ErrorCode REGULATORY_GATE_BLOCKED = new ErrorCode(1_042_008_020,
            "监管闸口「{}」判定为 BLOCK：{}");

    // 以下三条按主题分别归属 016（降级留痕）、015（闸 C 拦截）、012（规则求值），
    // 但那三个号已经用掉了，编号只追加不回填 —— 复用旧号会让线上日志里的码指向两件事

    /**
     * 与 {@link #REVIEW_WAIVER_REASON_REQUIRED} 是同一次提交里的两个必填项：
     * 那个查「理由写了没」，这个查「告知勾了没」。
     *
     * <p>🔴 它是 V5 三轮要求 3 撤回 {@code is_statutory} 硬锁之后<b>唯一</b>的替代控制，
     * 也是「撤掉代码硬锁」这个决定能够成立的前提：告知必须不可关闭、不可跳过、必须勾选，
     * 且勾选那一刻的告知文案要逐字快照进 {@code qlzg_review_waiver.ack_text}
     * （界面文案会改，30 年后要能还原「他当时看到的究竟是什么」）。
     * 没有这一条，「我们告知过」就只是一句空话。
     *
     * <p>抛这个码不是「不许」，是「你还没确认」。V4 的
     * {@code REVIEW_MODE_LOCKED_STATUTORY} 语义是替机构做决定，
     * 而这个码把决定权还给了机构——法定评估的程序义务人是评估机构，
     * 它自己的内控可能比我们更严，此时我们的「强制」只是噪音。
     */
    ErrorCode REVIEW_WAIVER_ACK_REQUIRED = new ErrorCode(1_042_008_021,
            "法定评估业务降级或关闭机器复核，必须勾选「已阅读告知」后才能提交。"
                    + "关闭机器复核不改变贵机构自身的法定程序义务，该勾选确认的正是这一点");

    /**
     * {@link #GATE_C_BLOCKED} 的姊妹闸：那个拦「规则判定出来的 BLOCK 未清零」，
     * 这个拦「标红字段未逐条确认」。
     *
     * <p>两者判的是同一批事实的两个侧面，但<b>不能合并成一个码</b>：
     * 前者的处置是去复核工作台逐条处置规则命中，后者的处置是去报告编辑器逐条采纳标红字段，
     * 客户端要按码把人带到不同的页面。
     *
     * <p>🔴 它是 R16（「标红字段全部已确认」）在定稿入口的<b>直接前置校验</b>，
     * 不必等规则引擎跑完才发现。{@code qlzg_report_field.is_marked} 在
     * {@code source_type ∈ {AI, DEFAULT}} 时强制为 1，所以这道闸实际拦的是
     * 「AI 生成的内容有没有人看过」——R15 保证 AI 写不进数值字段，
     * 这一条保证 AI 写进文本字段的部分被人逐条确认过。
     *
     * <p>🔴 不提供「一键全部采纳」：批量确认等于把闸 A 之后唯一的人工防线也拆了。
     */
    ErrorCode GATE_C_REDLINE = new ErrorCode(1_042_008_022,
            "还有 {} 个标红字段没有逐条确认，报告不能定稿。标红的是 AI 生成或取默认值的内容，"
                    + "必须人看过才能进定稿——不提供批量采纳");

    /**
     * {@link #REVIEW_RULE_EXPR_INVALID} 管「表达式<b>编译</b>不过」（配置期），
     * {@link #REVIEW_RULE_EXPR_NOT_BOOLEAN} 管「编译得过、求值也成功了，但结果不是布尔值」（运行期），
     * 这个管「表达式没问题，但它要的事实<b>查不到</b>」（运行期）。
     * 🔴 三条不许互相复用：它们的模板文案各自写死了原因，
     * 而「报错指错方向」的代价是两个人各白查一遍（详见
     * {@link #REVIEW_RULE_EXPR_NOT_BOOLEAN} 的注释，那里记着一次真实的复用事故）。
     *
     * <p>🔴 触发时整个复核运行置为 {@code FAILED}、{@code qlzg_review.passed} 置
     * <b>NULL</b>，绝不能置成「通过」。理由只有一句，但它是这次复核引擎设计里最贵的纪律：
     * <b>一条查不到事实的规则判成通过，比它判成命中危险得多——
     * 命中会被人看见，通过会被归档 30 年。</b>
     *
     * <p>🔴 实现上靠的是<b>两个</b>选项，而这里原先只写了一个、且把它的作用说反了
     * （原话是「关掉 {@code NIL_WHEN_PROPERTY_NOT_FOUND}：未定义变量返回 nil，
     * 而 nil 参与比较会抛异常」——关掉那个选项恰恰是让它<b>不</b>返回 nil，
     * 而 nil 参与比较也<b>不</b>抛，见 {@link #REVIEW_RULE_EXPR_UNKNOWN_ROOT} 的实测表）。
     * 真正的机制是：
     * <ul>
     * <li>{@code ENABLE_PROPERTY_SYNTAX_SUGAR} <b>保持默认开启</b> —— 它决定 aviator 走
     *     「整名查 env，查不到就抛」还是「查不到当 nil」。关掉它之后未声明的<b>点号</b>名
     *     不再抛，而是静默求值成 {@code false}，于是「键名拼错」的表现从
     *     「整次运行 FAILED、有人来看」变成「<b>这条规则永远通过</b>」，全程 200。
     *     ⚠️ 那个选项的名字听起来像「语法糖，关掉更严格」，直觉是<b>反的</b>；</li>
     * <li>{@code NIL_WHEN_PROPERTY_NOT_FOUND = false} —— 属性导航查不到时不给 nil。</li>
     * </ul>
     * 🔴 两者合起来只覆盖<b>带点号</b>的名字（48 条种子 expr 全都是这种形状）。
     * <b>单段</b>名字走的是另一条解析路径，纪律 (a) 对它一次都不会启动，
     * 由 {@link #REVIEW_RULE_EXPR_UNKNOWN_ROOT} 单独拦。
     * 无论哪一条，都<b>别 catch 掉当「未命中」</b>；前端把这种结果显示成灰色问号
     * {@code UNKNOWN}，不显示绿色对勾。
     *
     * <p>⚠️ 与「loader 对确实没有这类数据的事实显式填中性值」不冲突：
     * 那条说的是 loader <b>声明过</b>的事实要填全，这一条说的是 expr 引用了 loader
     * <b>没声明</b>的名字要炸。
     */
    ErrorCode REVIEW_RULE_FACT_MISSING = new ErrorCode(1_042_008_023,
            "规则「{}」引用的事实「{}」查不到，本次复核运行整体判为 FAILED。"
                    + "系统不会把「查不到」当成「通过」——那会让一条没跑过的规则被归档 30 年");

    /**
     * {@link #REVIEW_RULE_FACT_MISSING} 的<b>配置期</b>版本：那个是运行期「expr 引用了词表外的名字」，
     * 这个是配置期「expr 引用的名字在词表里、但本版本没有数据源」。
     *
     * <p>🔴 拦在配置期而不是运行期，是 §11.9.1 纪律 2 的同一条道理：
     * 机构技术负责人在规则配置页把 R13 打开，他看到的是「保存成功」；
     * 后果要等到下一份报告定稿时才出现，而那时报错指着复核引擎，
     * 没人会想到是<b>他三天前点的那一下</b>。
     * 一条规则配错就让全机构所有项目出不了稿，那是运维事故，必须在配置期堵住。
     *
     * <p>⚠️ 运行期<b>也</b>有一道兜底（{@code QlzgRuleRunner} 把这种规则判成 FAILED），
     * 因为绕过配置页直接改库是可能的。两道不是重复：
     * 配置期那道给人看，运行期那道给档案看。
     *
     * <p>📌 「本版本没有数据源」的清单是 {@code QlzgRuleFactKeys#unavailable()}，
     * 逐条写着谁在哪个迭代供上它。脚本 21 第 4 节据此把 10 条规则翻成了 {@code enabled = 0}。
     */
    ErrorCode REVIEW_RULE_FACT_UNAVAILABLE = new ErrorCode(1_042_008_024,
            "规则「{}」引用的事实「{}」在本版本没有数据源（{}），不能启用。"
                    + "启用之后它会恒判通过，而档案里记成「查过、没问题」——"
                    + "一段恒绿的检查比没有检查更坏");

    /**
     * {@code expr} 编译得过、求值也成功了，但结果<b>不是布尔值</b>
     *
     * <p>🔴 它<b>不复用</b> {@link #REVIEW_RULE_FACT_MISSING}，而那正是 I5-b 之前的写法，
     * 后果是一句读不通的报错：那条的模板是「规则「{}」引用的事实「{}」查不到」，
     * 把「表达式返回的是 Integer 而不是布尔值」塞进第二个占位符之后，
     * 用户读到的是<b>「规则「R01」引用的事实「表达式返回的是 Integer 而不是布尔值」查不到」</b>。
     * 它指向 loader 少声明了一个键（那是运维要修的），
     * 而真相是那条 expr 漏写了比较运算符（那是配置的人要修的）——
     * 🔴 两种原因的修法完全不同，报错指错方向等于让两个人都白查一遍。
     *
     * <p>⚠️ 也不复用 {@link #REVIEW_RULE_EXPR_INVALID}：那条的文案写死了「无法<b>编译</b>」，
     * 而这一条恰恰是编译成功了。混用之后技术负责人会去查语法，
     * 而语法一点问题都没有。
     *
     * <p>🔴 典型触发写法：{@code sections.missingRequiredCount}（漏了 {@code == 0}）。
     * 它的危险不在报错，而在<b>如果这里不拦</b>：按「非 false 即通过」处理的话，
     * 这条规则就<b>永远通过</b>，而配置页上它看着完全正常，
     * 档案里躺着 30 年的「必填章节齐备 —— 复核通过」。
     *
     * <p>⚠️ 触发时与 {@link #REVIEW_RULE_FACT_MISSING} 同一种处置：
     * 整次运行 {@code FAILED}、{@code passed} 置 NULL。I5-e 的保存校验会先拦一道
     * （{@code expr} 保存时就编译并试算），本条是绕过配置页直接改库时的运行期兜底。
     */
    ErrorCode REVIEW_RULE_EXPR_NOT_BOOLEAN = new ErrorCode(1_042_008_025,
            "规则「{}」的判定表达式求值出来的不是布尔值（实际是 {}），无法判定它有没有命中。"
                    + "常见原因是漏写了比较运算符（例如把 sections.missingRequiredCount == 0 "
                    + "写成了 sections.missingRequiredCount）。本次复核运行整体判为 FAILED");

    /**
     * {@code expr} 里出现了一个<b>不是事实根</b>的顶层标识符 —— 几乎总是「漏写了根前缀」
     *
     * <p>🔴🔴 这一条防的是整个复核引擎<b>最贵</b>的那个失效，而它原先是一个真实的洞。
     * 实测（aviator 5.3.3，锁死的特性集）：
     * <pre>
     *   sections.notDeclared == 0   → 抛 Could not find variable（响的，纪律 (a) 生效）
     *   notDeclared == 0            → false，【不抛】
     *   notDeclared != 0            → true， 【不抛】
     *   notDeclared &gt; 0             → false，【不抛】
     * </pre>
     * 差别在 aviator 的两条解析路径：<b>带点号</b>的名字走属性导航，查不到就抛；
     * <b>单段</b>名字是一次变量查表，查不到得到 nil，而 {@code nil == 0} / {@code nil > 0}
     * 一律给出 {@code false}、{@code nil != 0} 给出 {@code true}，<b>全程不抛</b>。
     *
     * <p>🔴 而 {@code QlzgRuleExprPaths} 结构上<b>看不见</b>单段名字：它的正则要求
     * 「至少一个点号」，理由写在它的类注释里（单段名在本引擎里只有函数名、字面量、
     * 局部变量三种身份，而维护一份 aviator 函数名黑名单是会被漏的）。
     * 于是 {@code missingRequiredCount != 0}（漏写了 {@code sections.}）这条 expr：
     * 编译得过、路径扫描扫不出任何东西、求值成功、恒返回 true ——
     * <b>这条规则从此永远通过，配置页上它看着完全正常，档案里记成「查过、没问题」，存 30 年。</b>
     *
     * <p>✅ 补法用的是<b>白名单</b>而不是黑名单：{@code Expression#getVariableNames()}
     * 对点号路径只返回<b>根</b>，而函数名（{@code include} / {@code math.abs} /
     * {@code string.length}）与字面量（{@code true} / {@code nil}）<b>一个都不返回</b>
     * （实测，逐条钉在 {@code QlzgRuleExprSandboxTest}）。
     * 所以只要拿它返回的名字去比 {@code QlzgReviewFactRoots#declared()} 那 16 个根就够了 ——
     * 🔴 {@code QlzgRuleExprPaths} 那条「不要维护函数名黑名单」的纪律不必被打破。
     *
     * <p>🔴 它<b>不复用</b> {@link #REVIEW_RULE_FACT_MISSING}：那一条说的是
     * 「loader 少声明了一个键」（运维要修的），这一条说的是「expr 里有个名字压根不是事实」
     * （配置的人要修的）。而单段名字恰恰<b>不会</b>触发那一条 ——
     * aviator 对它不抛异常，所以纪律 (a) 那套机制在这条路上一次都不会启动。
     */
    ErrorCode REVIEW_RULE_EXPR_UNKNOWN_ROOT = new ErrorCode(1_042_008_026,
            "规则「{}」的判定表达式里出现了「{}」，它不是本引擎认识的任何事实根（合法的根见 {}）。"
                    + "常见原因是漏写了根前缀——例如把 sections.missingRequiredCount 写成了 "
                    + "missingRequiredCount。系统不会求值这一条：那样它会被当成一个查不到的变量、"
                    + "以 nil 参与比较，而 nil == 0 不报错、直接给出 false，"
                    + "于是这条规则会恒判通过或恒判命中，且一次都不报错。"
                    + "本次复核运行整体判为 FAILED");

    /**
     * 目标档位与当前档位相同 —— 一次<b>没有发生变更</b>的「变更」
     *
     * <p>🔴 拦下来而不是当无事发生，理由是 {@code qlzg_review_waiver} 的性质：
     * §11.9.2.2 的原话是「一次<b>配置动作</b> = 一行」，而 {@code from_mode == to_mode}
     * 不是一次配置动作。放过它的后果是档案里攒下一批
     * 「ADVISORY → ADVISORY，理由：〈随手写的十个字〉」的行，
     * 而那张表是我方<b>唯一</b>的抗辩基础 —— 三年后要念出来的东西里混进几十行噪音，
     * 念的人就得先解释哪些是真的。
     *
     * <p>⚠️ 它<b>不是</b>「你没权限」也不是「配置坏了」，所以文案要说清
     * 「已经是这个档位了」，否则用户会以为自己点错了地方反复重试
     */
    ErrorCode REVIEW_MODE_UNCHANGED = new ErrorCode(1_042_008_027,
            "{}的复核档位已经是 {}，没有发生变更。若要留下一次「确认过」的记录，"
                    + "请写到备注里而不是提交一次空变更——留痕表按「一次配置动作一行」记，"
                    + "档位没动的行会让将来念这份档案的人分不清哪些是真的变更");

    /**
     * 承办评估师本人不得变更<b>本项目 / 本报告</b>的复核档位（§11.9.2.7 第 3 条）
     *
     * <p>🔴 V5 的理由一句话：<b>自己关自己那份 = 自己给自己签发</b>。
     * 判据是 {@code qlzg_project.appraiser_user_ids}（json 数组，
     * 法第 28 条要求法定评估 ≥ 2 名评估师承办）里含不含操作人的 {@code userId}。
     *
     * <p>🔴 它<b>不</b>适用于机构级（{@code waive_scope = ORG}），
     * 而那<b>不是</b>放宽：一个人可能同时是 A 项目的承办评估师与 B 项目的技术负责人，
     * 拿哪一个项目来判都是错的（{@link QlzgWaiveScopeEnum#checkableAgainstProjectAppraisers()}
     * 的注释）。机构级靠的是权限点 {@code qlzg:review:config} ——
     * 它<b>刻意只授给「技术负责人」角色、不授给租户管理员</b>，
     * 于是「谁能改机构档位」这件事由授权决定，不由代码里的一个 {@code if} 决定。
     * 🔴 所以别把这个码「补全」成也拦机构级：那会在代码里再造一份
     * 「谁是技术负责人」的判据，与授权树各说各话。
     */
    ErrorCode REVIEW_MODE_CHANGE_BY_APPRAISER = new ErrorCode(1_042_008_028,
            "你是项目（{}）的承办评估师之一，不能变更本项目或本报告的复核档位。"
                    + "让承办人自己关掉自己那份报告的机器复核，等于让他自己给自己签发；"
                    + "请联系本机构的技术负责人操作");

    /**
     * 只有<b>草稿</b>状态的报告能改报告级复核档位
     *
     * <p>🔴 拦的是「改一份已经交出去的报告的档位」。
     * {@code review_mode_effective} 在创建那一刻冻结、之后永不随配置变更而变
     * （§11.9.2.3），而报告级变更是<b>唯一</b>会重算它的入口
     * （{@link QlzgWaiveScopeEnum#prospectiveOnly()} 对 {@code REPORT} 返回假）。
     * 放开到 FINALIZED 的后果是：一份已定稿、可能已经交给委托方的报告，
     * 它的「当时是按哪一档过的闸」可以被事后改写 ——
     * 而 {@code qlzg_review} 那一行还记着改之前的 {@code gate_c_mode}，
     * 两处对不上，且都对不上纸质报告。
     *
     * <p>⚠️ VOIDED 同样拦：作废报告的档位是它作废时的历史事实，
     * 改它没有任何用途，只会让档案自相矛盾
     */
    ErrorCode REVIEW_MODE_REPORT_NOT_DRAFT = new ErrorCode(1_042_008_029,
            "报告（{}）当前状态是「{}」，只有草稿状态的报告能变更报告级复核档位。"
                    + "已定稿的报告「当时按哪一档过的闸」是历史事实，事后改写会让"
                    + "报告上的档位与复核记录里的 gate_c_mode 对不上");

    /**
     * 机构内控配置在本次提交期间被<b>另一个人</b>改过了
     *
     * <p>🔴 这是四处 CAS 失败共用的翻译：
     * {@code QlzgOrgReviewConfigMapper#casReviewMode}（机构级档位）、
     * {@code QlzgProjectMapper#casReviewMode}（项目级档位）、
     * {@code QlzgReportMapper#updateReviewModeSnapshot}（报告级四列快照，
     * 它的 {@code WHERE status = 'DRAFT'} 同时也是一次 CAS）、
     * 以及 {@code QlzgReviewWaiverMapper#revoke}（撤销留痕行）。
     * 不拦的后果是留痕表里出现<b>两行都在生效期内</b>的机构级行
     * （两个技术负责人同时提交，各自的「撤销当前生效行」都只看见对方提交之前的状态），
     * 于是 {@code QlzgReviewModeResolver#findAuthorizingWaiver}
     * 挑哪一行取决于 {@code create_time} 的秒级顺序 ——
     * 而这两行的 {@code to_mode} 可以是相反的（一个 OFF、一个 ENFORCE）。
     * 报告上记的 {@code review_waiver_id} 会指向<b>另一个</b>决定，
     * 而那个 id 是质询现场要念出来的。
     *
     * <p>⚠️ 文案要求用户<b>刷新后重试</b>，不是「再点一次」：
     * 再点一次用的还是他页面上那个旧值，会把对方的变更覆盖掉
     *
     * <p>🔴 只有一个占位符，填的是「服务端观察到了什么」，
     * 而<b>不是</b>「你读到的是 X、库里现在是 Y」这种固定形状 ——
     * 本码被四处 CAS 共用（机构级配置行、项目级档位列、报告级四列快照、
     * 以及撤销留痕行），四处的「旧值」形状各不相同：
     * 前两处是一个档位串，第三处还牵涉报告状态，第四处压根没有「旧值」
     * （它只知道那一行已经被别人回填了 {@code effective_to}）。
     * 写死成两个占位符的话，第四处只能填两句假话凑数，
     * 而用户看到的是一句<b>看起来精确、其实与他遇到的事无关</b>的解释。
     */
    ErrorCode REVIEW_MODE_CONFIG_CONCURRENT = new ErrorCode(1_042_008_030,
            "机构内控配置在你提交期间被另一个人改过了（{}）。"
                    + "请刷新页面、在新的当前值上重新选择后再提交——"
                    + "直接重试会用你页面上的旧值覆盖掉对方的变更");

    /**
     * 🔴 闸 C 的<b>第三道</b>判据，与 {@link #GATE_C_BLOCKED} 各拦一件事、<b>不许合并</b>
     *
     * <p>那次运行<b>没跑完</b>：至少一条规则的 {@code expr} 求值失败
     * （引用了词表外的事实名、事实查不到、aviator 运行期异常），
     * 于是 {@code qlzg_review.run_status = FAILED}、{@code passed IS NULL}。
     *
     * <p>🔴 它必须排在 BLOCK 计数<b>之前</b>判，理由只有一句但很贵：
     * FAILED 时 {@code block_count} 完全可能是 0 ——
     * 装载炸在第 1 条，后面的压根没跑。只看 BLOCK 计数的话，
     * 「复核炸了」会被当成「复核通过」，报告照样定稿，全程 200 无异常，
     * 而档案里那一行写着 {@code passed IS NULL}，30 年后没有人会去读它。
     *
     * <p>🔴 它<b>不复用</b> {@link #GATE_C_BLOCKED}：那条的文案写死了
     * 「还有 N 条 BLOCK 未清零」并叫人「逐条处置」，
     * 而这一次<b>没有任何一条可以处置</b> —— 复核明细每一行都是灰色问号。
     * 照着那条报错去点，用户会发现自己点不动任何东西，
     * 进而认为平台在胡说（与 {@link #REPORT_VALUE_MISSING} 那条同一类代价）。
     *
     * <p>⚠️ 只在 <b>ENFORCE</b> 档下抛。ADVISORY 档照跑不拦是
     * §11.9.2.5 那张表的字面规定（「闸 C 拦截 ❌ 不拦」），
     * 而 FAILED 这一行仍然如实写进 {@code run_status}，
     * 报告页显示灰色问号 —— 降级降的是<b>拦截</b>，不是<b>记录</b>。
     *
     * <p>🔴 只有一个占位符，填「哪几条炸了」的规则码清单（截断到前若干个）：
     * 排查的人要的是「去改哪几条规则的 expr」，
     * 而只给一个条数的话他还得自己打开工作台逐行找灰问号
     */
    ErrorCode REVIEW_RUN_FAILED = new ErrorCode(1_042_008_031,
            "本次机器复核没能跑完：{} 条规则求值失败，结论未知，报告不能定稿。"
                    + "这不是「复核通过」——请到复核工作台看那几条灰色问号，"
                    + "修好规则表达式或补齐缺失的数据后再定稿");

    /**
     * 逐条豁免 / 撤销豁免时，那一行明细不存在
     *
     * <p>🔴 <b>不复用</b> {@link #REVIEW_NOT_EXISTS}：那条说的是<b>运行头</b>
     * （{@code qlzg_review}），这条说的是<b>明细行</b>（{@code qlzg_review_run}）。
     * 两张表、两个 id 空间，而工作台上点的是明细行 ——
     * 报「复核运行记录不存在」会让排查的人去查运行头为什么没了，
     * 而运行头好端端在那儿
     */
    ErrorCode REVIEW_RUN_ROW_NOT_EXISTS = new ErrorCode(1_042_008_032,
            "复核明细行不存在，或不属于本机构");

    /**
     * 豁免一条 BLOCK 时理由不合格
     *
     * <p>🔴 规格与 {@link #REVIEW_WAIVER_REASON_REQUIRED} 一致（非空白、≥ 10 字），
     * 但<b>刻意不复用那个码</b>：那条说的是「关闭或降级复核」这个动作，
     * 这条说的是「放行这一条命中」。两者在<b>不同的页面</b>上、
     * 由<b>不同的人</b>做（前者是技术负责人改机构内控，后者是技术负责人处置一份报告），
     * 客户端要按码把提示挂到不同的输入框上。
     *
     * <p>🔴 最短字数取自 {@code QlzgReviewWaiverDO#REASON_MIN_LENGTH}（同一个常量）：
     * 两处各写一个数字的话，「界面上写着至少 10 字、后端收下了 5 字」
     * 正是那条注释点名要防的表现。
     *
     * <p>⚠️ 不接受口头 / 线下审批代替（§11.9.2.7 第 5 条）。
     * 🔴 「无法复核的豁免等于没有豁免」—— 30 年后档案里那一行
     * 是我方唯一能回答「当时为什么放行」的东西
     */
    ErrorCode REVIEW_RUN_WAIVE_REASON_REQUIRED = new ErrorCode(1_042_008_033,
            "豁免这一条命中必须写明理由（不少于 {} 字），不能留空白，"
                    + "也不接受「已线下审批」这类指向别处的说法");

    /**
     * 那一行<b>已经被豁免过</b>了（{@code markWaived} 的 CAS 返回 0）
     *
     * <p>🔴 不允许覆盖，理由写在 {@code QlzgReviewRunMapper#markWaived} 上：
     * 覆盖会丢掉<b>第一次</b>的理由原文，而那份原文是 30 年后唯一能回答
     * 「当时是谁、为什么放行」的东西。改理由的正确路径是先撤销、再重新豁免 ——
     * 于是「先放行、后收回、又放行」三步在库里各留一行痕迹
     */
    ErrorCode REVIEW_RUN_ALREADY_WAIVED = new ErrorCode(1_042_008_034,
            "这一条已经被豁免过了，原理由不予覆盖。如需改写理由请先撤销豁免再重新提交——"
                    + "撤销不会抹掉「谁曾经放行过」这个事实");

    /**
     * 试图豁免一条<b>没有命中</b>的明细行
     *
     * <p>🔴 未命中的行在工作台上是一条绿勾，它上面没有「豁免」按钮 ——
     * 所以这个码只可能来自直接调接口。拦它的理由不是防攻击，
     * 是防<b>档案里出现一行自相矛盾的记录</b>：
     * {@code hit = 0} 且 {@code waived = 1} 的意思是「这条没问题，但我们放行了它」，
     * 30 年后念这一行的人无法判断当年到底有没有问题
     */
    ErrorCode REVIEW_RUN_NOT_HIT = new ErrorCode(1_042_008_035,
            "规则「{}」本次并未命中，没有需要豁免的东西");

    /**
     * 撤销一次<b>本来就不存在</b>的豁免（{@code revokeWaived} 的 CAS 返回 0）
     *
     * <p>⚠️ 与 {@link #REVIEW_RUN_ALREADY_WAIVED} 是同一次并发提交的两面：
     * 两个人同时点撤销，一个成功、一个收到这条
     */
    ErrorCode REVIEW_RUN_NOT_WAIVED = new ErrorCode(1_042_008_036,
            "这一条当前不是已豁免状态，无需撤销");

    /**
     * 承办评估师本人不得豁免自己那份报告上的命中（§11.9.1 纪律 4）
     *
     * <p>🔴 它<b>不是</b> {@link #REVIEW_MODE_CHANGE_BY_APPRAISER} 的重复：
     * 那条拦的是「改复核档位」，这条拦的是「放行一条 BLOCK」。
     * 两个动作在<b>不同的页面</b>上，而报错要把人指回他刚才点的那个按钮。
     *
     * <p>🔴 权限点<b>不足以</b>代替这道校验：一个人可以同时持有
     * 「技术负责人」角色与某个项目的承办评估师身份
     * （{@code QlzgWaiveScopeEnum#checkableAgainstProjectAppraisers()} 的注释
     * 明确承认这种重叠存在）。此时 {@code qlzg:review:waive} 校验通过，
     * 而放行的正是<b>他自己做的那份报告</b> —— 责任落到人的那条纪律
     * （《资产评估法》第二十六条）就此空转，且全程 200 无异常。
     *
     * <p>⚠️ {@code appraiser_user_ids} 为空时<b>放行</b>，口径与
     * {@code QlzgReviewModeServiceImpl#assertNotAppraiser} 完全一致：
     * 一个还没指派承办评估师的项目，没有「自己放行自己那份」这回事
     */
    ErrorCode REVIEW_RUN_WAIVE_BY_APPRAISER = new ErrorCode(1_042_008_037,
            "你是项目「{}」的承办评估师之一，不能豁免自己那份报告上的复核命中。"
                    + "请由技术负责人处置——放行自己做的东西等于没有人复核");

    /**
     * 试图豁免一条<b>不是 BLOCK 级</b>的命中（WARN / INFO）
     *
     * <p>🔴 与 {@link #REVIEW_RUN_NOT_HIT} 是同一类缺陷的两个方向，
     * 拦的理由也一样是<b>档案里的假事实</b>，而不是防攻击：
     * WARN / INFO 本来就不进 {@code blockCountUnwaived}、压根不拦定稿，
     * 给它写一个 {@code waived = 1} 的意思是「有人放行了它」——
     * 而它从没挡过任何人。30 年后念这一行的人会去查当年是谁、为什么放行，
     * 而那个问题<b>没有答案</b>，因为它当年不需要被放行。
     *
     * <p>🔴 它还污染一个<b>要用来改规则</b>的统计：索引 {@code idx_rule_hit}
     * 的注释写着「哪条规则最常被豁免，说明它该改了」。
     * 把从不需要放行的 WARN 也算进「被豁免」的话，
     * 那个信号就被稀释了 —— 而它是运维决定「这条规则是不是判得太严」的唯一依据。
     *
     * <p>⚠️ 于是工作台上「豁免」按钮<b>只</b>出现在 BLOCK 且命中的行上
     * （{@code QlzgReviewRunMapper#selectBlockingRows} 就是那个清单的读法），
     * 本码只可能来自直接调接口
     */
    ErrorCode REVIEW_RUN_WAIVE_NOT_BLOCK = new ErrorCode(1_042_008_038,
            "规则「{}」这一条命中不是 BLOCK 级，它本来就不拦定稿，没有需要豁免的东西");

    /**
     * 豁免理由超过列宽（{@code qlzg_review_run.waive_reason varchar(500)}）
     *
     * <p>🔴 这一条<b>刻意不是</b> {@code @Size(max = 500)}，也不与
     * {@link #REVIEW_RUN_WAIVE_REASON_REQUIRED} 合并。
     * 不写在 VO 上的理由全文见
     * {@code QlzgReviewWaiverDO#REASON_MAX_LENGTH}：Bean Validation 在进 Controller
     * 之前就把请求打回去，于是「承办评估师本人不得豁免」那道校验永远轮不到，
     * 一个既持技术负责人角色、又是本项目承办评估师的人要先被退回一次字数、
     * 再撞一堵他改不动的墙。
     *
     * <p>🔴 不与「字数不够」合并的理由：那一条的原文是「至少 {} 字」，
     * 拿它去回一个写了 600 字的人，他会去找「我到底哪里没写够」——
     * 两个方向相反的失败共用一句话，等于两句话都没说。
     *
     * <p>⚠️ 少了它，超限的理由会让 MySQL 抛
     * {@code Data too long for column 'waive_reason'}，
     * 全局异常处理器把它变成「系统异常」，用户看不出是自己写多了 ——
     * 而这一格恰恰是最容易写多的地方（他要说服技术负责人放行的正是这一条）
     */
    ErrorCode REVIEW_RUN_WAIVE_REASON_TOO_LONG = new ErrorCode(1_042_008_039,
            "豁免理由最多 {} 个字符（当前 {} 个），请缩短后重新提交——"
                    + "这一行是要留 30 年的档案，超长部分不会被截断保存");

    // ---------- 以下 10 条是 I5-e 规则配置页的保存期校验 ----------
    // 🔴 它们的共同纪律：全部拦在【保存时】，不留到复核运行时。
    //    复核跑在状态迁移的唯一入口上（§9.4 纪律 3），一条配错的规则炸在那里的表现是
    //    「报告提交不了、报错指着复核引擎」，而真相是三天前有人在配置页点的那一下 ——
    //    没人会往那个方向查（§11.9.1 纪律 2 的原话）。

    /**
     * 平台预置规则（{@code tenant_id = 0}）对机构<b>只读</b>
     *
     * <p>🔴 这一条不是权限设计，是 schema 的既成事实：{@code uk_rule_code} 是
     * {@code rule_code} <b>单列</b>全局唯一（不含 {@code tenant_id}），
     * 所以机构<b>无法</b>为 R33 建一条自己的覆盖行 —— 那条路在建表那天就堵死了
     * （{@code QlzgReviewRuleDO} 类注释第三条）。
     *
     * <p>🔴 于是配置页<b>必须</b>把这件事说出来：预置行的阈值区显示只读，
     * 旁边一句「如需本机构口径，请新建机构内部规则」。
     * 让保存按钮静默无效的话，用户会当成「平台坏了」——
     * 而一个点了没反应的按钮比一句报错难排查得多。
     */
    ErrorCode REVIEW_RULE_PLATFORM_IMMUTABLE = new ErrorCode(1_042_008_040,
            "规则「{}」是平台预置的，本机构只能查看、不能{}。"
                    + "需要本机构自己的口径请新建一条机构内部规则（uk_rule_code 是全局唯一的，"
                    + "所以「为本机构改一条预置规则」这条路在表结构上就不存在）");

    /**
     * {@code rule_code} 撞上了已存在的行
     *
     * <p>🔴 查重<b>跨全部租户</b>：那个唯一索引不含 {@code tenant_id}，
     * 也不含 {@code deleted} —— 软删过的码照样占着。
     * 按本租户查的话，机构会看到「保存成功」之后的一个 MySQL 唯一键异常，
     * 而那句异常里的索引名对用户毫无意义。
     *
     * <p>⚠️ 「软删过的码也占着」是刻意不修的：{@code qlzg_review_run.rule_code}
     * 是<b>裸 varchar</b> 引用（规则行可以被删，历史命中记录必须仍读得懂），
     * 放开重用会让两条不同时期的规则共用一个码，
     * 而档案里那一批命中记录从此<b>无法归属</b>
     */
    ErrorCode REVIEW_RULE_CODE_DUPLICATE = new ErrorCode(1_042_008_041,
            "规则码「{}」已被占用（含平台预置规则与本机构已删除的规则——uk_rule_code 不含 deleted）。"
                    + "请换一个码；历史命中记录按裸 rule_code 引用规则，重用会让两批记录无法归属");

    /**
     * {@code rule_code} 的形状不对
     *
     * <p>🔴 判据刻意<b>只</b>管形状，不管语义：大写字母开头、只含大写字母数字下划线连字符、
     * 2–16 字符（列宽 {@code varchar(16)}，脚本 05 建表时定的）。
     * 不要求 {@code R} 开头 —— 机构自建规则用 {@code ORG-01} 这类码是完全合理的，
     * 而强制 {@code R\d\d} 会把它推进平台的编号空间里，
     * 于是「R49」看起来像平台第 49 条规则，实际是本机构自己写的一条。
     *
     * <p>⚠️ 连字符<b>允许</b>在 {@code rule_code} 里，但<b>不许</b>出现在 {@code expr} 的事实路径里
     * （aviator 解析不了 {@code sections.S07-1.textLen}，见 {@code QlzgRuleExprPaths#PATH}）。
     * 两处的口径不同不是矛盾：一个是行标识、一个是变量名
     */
    ErrorCode REVIEW_RULE_CODE_INVALID = new ErrorCode(1_042_008_042,
            "规则码「{}」形状不合法：必须以大写字母开头、只含大写字母/数字/下划线/连字符、2–16 个字符。"
                    + "不要求以 R 开头——机构自建规则用 ORG-01 这类码更好，"
                    + "R49 会让人以为它是平台的第 49 条规则");

    /**
     * 更新时想改 {@code rule_code}
     *
     * <p>🔴 与 {@code QlzgFieldDefDO#fieldKey} 不可改是同一条纪律，而这里的后果更重：
     * {@code qlzg_review_run.rule_code} 存的是<b>快照</b>，改了定义行的码之后，
     * 历史那一批明细行的 {@code rule_code} 指向一个<b>不再存在</b>的码 ——
     * 复核工作台上「规则名」那一列会空掉，而档案里那一行仍然写着旧码。
     * 那正是「历史命中记录必须仍读得懂」这句承诺的反面。
     *
     * <p>⚠️ 出路是<b>删掉再建</b>：那会在 {@code rule_set_version} 上留下一个真实的变化点，
     * 而「改码」应当留下变化点 —— 它确实换了规则的身份证
     */
    ErrorCode REVIEW_RULE_CODE_IMMUTABLE = new ErrorCode(1_042_008_043,
            "规则码创建后不可修改（原「{}」，提交「{}」）。历史命中记录按裸 rule_code 引用规则，"
                    + "改码会让那一批明细行指向一个不再存在的码。要换码请删除后重建");

    /**
     * {@code expr} 为空
     *
     * <p>🔴 不复用 {@link #REVIEW_RULE_EXPR_INVALID}：那条的文案写死了「无法编译：{}」，
     * 拿它去回一个什么都没写的人，他会去找自己的语法错在哪里 —— 而他压根没写表达式。
     *
     * <p>🔴 也不许「存成 {@code NULL} 以后再说」：一条 {@code enabled = 1} 而没有 expr 的规则
     * 在运行期会被 {@code QlzgRuleRunner} 判成 {@code error} 行 → 运行头 FAILED →
     * <b>全机构所有报告定不了稿</b>。那是运维事故，必须在保存时就堵住。
     * （运行期那道兜底留着，因为绕过配置页直接改库是可能的）
     */
    ErrorCode REVIEW_RULE_EXPR_REQUIRED = new ErrorCode(1_042_008_044,
            "规则「{}」必须给出判定表达式（expr）。只存自然语言描述等于规则改一次要发一次版，"
                    + "而留空更坏：一条启用了却没有判据的规则会让每一份报告都复核失败");

    /**
     * {@code expr_params} 不是合法的 JSON 对象
     *
     * <p>🔴 拦在保存期的理由与 {@link #REVIEW_RULE_EXPR_REQUIRED} 相同，而这里的后果更隐蔽：
     * {@code QlzgRuleRunner#paramsOf} 对解析失败<b>不吞异常</b>，它冒到运行期那道 catch 里
     * 变成一条 {@code error} 行 —— 界面上是「复核失败」，
     * 而 {@code error_msg} 里躺着一段 JSON 解析器的原文。
     * 配置的人看到的是「系统坏了」，真相是他少写了一个引号。
     *
     * <p>⚠️ 要求的是<b>对象</b>不是任意 JSON：{@code [1,2]} 与 {@code "abc"} 都能被解析，
     * 而它们的键<b>原样平铺</b>到 {@code p} 这个根下时压根没有键可铺
     */
    ErrorCode REVIEW_RULE_EXPR_PARAMS_INVALID = new ErrorCode(1_042_008_045,
            "规则「{}」的阈值参数不是合法的 JSON 对象（{}）。"
                    + "它的键会原样平铺到 p 这个根下（{\"maxDays\":180} → expr 里写 p.maxDays），"
                    + "所以必须是对象，不能是数组或字符串");

    /**
     * {@code expr} 或模板里引用了 {@code p.<key>}，而 {@code expr_params} 里没有那个键
     *
     * <p>🔴 这是「机构改了阈值、复核结果跟着变」（§11.9.1 纪律 1）的<b>反面</b>校验：
     * 缺键在运行期是 aviator 抛 {@code Could not find variable p.maxDays}，
     * 落成一条 {@code error} 行 —— 一次运行 FAILED，全机构的报告定不了稿。
     *
     * <p>⚠️ 它<b>不</b>反过来查「声明了没人读的键」：那种键是无害的
     * （R12 与 R32 共用 {@code maxDays} 这个名字、值不同，多出来的一个是另一条规则的），
     * 而报它的后果是配置页上一片红、没有一处是真问题 ——
     * 一个恒红的校验会被下一个人直接删掉
     */
    ErrorCode REVIEW_RULE_EXPR_PARAM_MISSING = new ErrorCode(1_042_008_046,
            "规则「{}」引用了阈值 p.{}，但 expr_params 里没有这个键。"
                    + "运行期它会查不到变量、整次复核判为 FAILED，所以必须在保存时补上");

    /**
     * {@code banPhrases} / {@code compoundPhrases} 不是<b>非空字符串数组</b>
     *
     * <p>🔴 这两个键是 {@code expr_params} 里唯一由 <b>Java</b>（而不是 expr）读的键
     * （{@code QlzgRuleFacts#JAVA_READ_PARAMS}），它们分别供
     * {@code calc.determinationReasonBanOnly}（R08 的后半判据）与
     * {@code sections.S02.containsCompoundPurpose}（R22 的后半判据）。
     *
     * <p>🔴 <b>空数组必须拒</b>，而这一条比「缺键」更重要：
     * 空词表让 {@code isBanOnly} 退化成「剔完标点还剩不剩字」，
     * 于是 R08 <b>只判长度</b>、界面上却仍显示「多方法取舍理由非空」。
     * 半条检查比没有检查更坏，因为它在命中清单上显示成一条完整的规则
     * （{@code QlzgRuleFacts} 类注释第二段）。
     *
     * <p>⚠️ 触发条件是「expr 或模板引用了那个<b>事实</b>」，不是「expr_params 里有那个键」——
     * 键在 expr 里一次都不出现，这正是它需要单独校验的原因
     */
    ErrorCode REVIEW_RULE_EXPR_PARAM_NOT_PHRASES = new ErrorCode(1_042_008_047,
            "规则「{}」引用了事实「{}」，它需要 expr_params.{} 是一张【非空】字符串数组（当前：{}）。"
                    + "空词表会让这条判据退化成「剔完标点还剩不剩字」——"
                    + "半条检查比没有检查更坏，因为它在清单上显示成一条完整的规则");

    /**
     * 模板里的 {@code ${...}} 既不是已知事实、也不是 {@code p.<已有的键>}
     *
     * <p>🔴 拦的是「界面上出现一句带 {@code ${x}} 的命中提示」这件事。
     * {@code QlzgRuleExprSandbox#renderTemplate} 对查不到的占位符<b>原样留着</b>
     * （那是刻意的：留着才看得出是哪个变量没供上），
     * 于是拼错一个键名的后果是评估师在 BLOCK 清单上读到
     * 「建筑面积 ${fields.building_area.rendered} 与…」。
     *
     * <p>⚠️ 运行期<b>刻意不拦</b>这一条：{@code error_msg} 是留给「判定失败」的，
     * 而文案没渲染全不是判定失败 —— 拦下来会把一次笔误升级成
     * 「整次复核 FAILED、全机构定不了稿」。所以它<b>只有</b>保存期这一道
     */
    ErrorCode REVIEW_RULE_TEMPLATE_PLACEHOLDER_UNKNOWN = new ErrorCode(1_042_008_048,
            "规则「{}」的{}里出现了 ${}，它既不是本引擎认识的事实、也不是 expr_params 里的键。"
                    + "渲染时它会【原样】印在命中提示上（例如「建筑面积 ${x} 与…」），"
                    + "所以必须在保存时改对");

    /**
     * 机构自建规则的法域不是 {@code ORG_INTERNAL}
     *
     * <p>🔴 拦的是「一条机构私规在 30 年档案里宣称自己有法律授权」这件事。
     * {@code law_domain} 是 §4.7 那把六级梯子：{@code LAW} 最硬、{@code ORG_INTERNAL} 最软，
     * 它决定 {@code severity} 的上限，也决定质询现场「这条拦截凭什么」。
     * 让机构把自己的内部习惯标成 {@code LAW} 的后果是：
     * 档案里那一行写着「依据《资产评估法》」，而真相是「张三上周定的规矩」。
     *
     * <p>⚠️ 顺带解决一个将来的坑：{@link QlzgLawDomainEnum#requiresExternalClause()}
     * 对非 {@code ORG_INTERNAL} 一律返回 true，I19 的 G-04 会据此把
     * 「{@code clause_ref} 在 {@code qlzg_standard_clause} 里查不到」的规则判成孤儿删掉。
     * 机构自建的规则本来就填不出一个能查到的外部条款，
     * 不拦住的话它会在 I19 上线当天被静默清除。
     *
     * <p>🔴 {@code ORG_INTERNAL} <b>照样可以是 BLOCK</b>（种子脚本里 R04 就是）：
     * 「本所的报告必须按这个格式编号」是硬性的，它只是没有外部法源。
     * 被压在 WARN 的只有 {@code EXPERT_GUIDE}，见 {@link #REVIEW_RULE_SEVERITY_NOT_ALLOWED}
     */
    ErrorCode REVIEW_RULE_LAW_DOMAIN_FORCED = new ErrorCode(1_042_008_049,
            "机构自建规则的法域只能是 ORG_INTERNAL（提交的是「{}」）。"
                    + "法域是《资产评估法》那把六级梯子，标成 LAW / REGULATION 等于让一条机构私规"
                    + "在 30 年档案里宣称自己有法律授权；而 ORG_INTERNAL 照样可以配 BLOCK——"
                    + "「本所的报告必须按这个格式编号」是硬性的，它只是没有外部法源");

    /**
     * {@code severity} / {@code law_domain} / {@code target_kind} 三列里出现了一个枚举认不出的值
     *
     * <p>🔴 这一条存在的唯一理由是：那三个枚举的 {@code of(...)} <b>一律静默回落</b> ——
     * {@code QlzgRuleSeverityEnum.of} 认不出来给 {@code BLOCK}、
     * {@code QlzgLawDomainEnum.of} 给 {@code LAW}、{@code QlzgRuleTargetKindEnum.of} 给 {@code REPORT}。
     * 回落是<b>读出侧</b>的正确纪律（库里躺着一行手工写坏的数据时，往严的一侧倒比往软的一侧倒好），
     * 但在<b>写入侧</b>照抄它就等于把一次拼写错误存进 30 年档案：
     * 技术负责人想配 {@code WARNING}，存进去的是 {@code BLOCK}，
     * 界面上回显的也是 {@code BLOCK}（因为读出的正是存下的那个值）——
     * 他会以为「这系统的默认值怎么这么严」，而不会想到是自己少打了两个字。
     *
     * <p>⚠️ 所以保存路径<b>不用</b> {@code of(...)}，而是逐个 {@code values()} 精确比对，
     * 比不中就走这一条。三条列共用一个错误码是刻意的：
     * 「值不在枚举里」这件事在三列上是同一个错，而三个几乎一样的码会让号段白涨三位。
     */
    ErrorCode REVIEW_RULE_ENUM_VALUE_UNKNOWN = new ErrorCode(1_042_008_050,
            "规则「{}」的{}「{}」不是合法取值，合法的只有：{}");

    /**
     * {@code expr} 引用了一个<b>词表里根本没有</b>的事实名（配置期）
     *
     * <p>🔴 它与相邻三条各管一格，四格合起来才是完整的：
     * <table border="1">
     *   <tr><th></th><th>词表外的名字</th><th>词表内但本版本没有数据源</th></tr>
     *   <tr><td>运行期</td><td>{@link #REVIEW_RULE_FACT_MISSING}（沙箱求值时抛）</td>
     *       <td>{@code QlzgRuleRunner} 的 {@code error} 行（不抛码）</td></tr>
     *   <tr><td>配置期</td><td><b>本条</b></td><td>{@link #REVIEW_RULE_FACT_UNAVAILABLE}</td></tr>
     * </table>
     *
     * <p>🔴 不复用 {@link #REVIEW_RULE_FACT_MISSING}：那条的文案写死了
     * 「本次复核运行整体判为 FAILED」—— 在保存那一刻<b>还没有任何一次运行</b>，
     * 拿它回一个正在填表的人，他会去翻一份不存在的复核记录。
     *
     * <p>⚠️ 也不复用 {@link #REVIEW_RULE_EXPR_UNKNOWN_ROOT}：那一条由
     * {@code QlzgRuleExprSandbox#compile} 抛，管的是<b>根</b>不认识
     * （{@code missingRequiredCount} 这种漏写前缀的单段名）。
     * 本条管的是根认识、<b>叶子</b>不存在（{@code sections.missingRequireCount}，少一个 d）——
     * 而这一种恰恰<b>编译得过</b>：aviator 对点号路径只在求值时才发现取不到值。
     * 所以它是配置期唯一能拦住这一类的地方，漏了就要等到运行期，
     * 而运行期的表现是这个机构的<b>每一份</b>报告都定不了稿。
     */
    ErrorCode REVIEW_RULE_FACT_UNKNOWN = new ErrorCode(1_042_008_051,
            "规则「{}」引用了事实「{}」，它不在本引擎的事实词表里。"
                    + "常见原因是拼错了一个字母——这种表达式【编译得过】，"
                    + "只在求值时才发现取不到值，而那时它会把这个机构的每一份报告都卡在定稿上。"
                    + "可用事实的清单见规则配置页的「可用事实」页签");

    // ========== 计量与配额 1-042-009-000 ==========

    ErrorCode METERING_CAP_EXCEEDED = new ErrorCode(1_042_009_000,
            "本报告已用 {} token，达到单份上限 {}，已停止后续生成。"
                    + "本次触发在渲染之前，不会产生半个文件；已消耗部分如实结算");
    ErrorCode QUOTA_EXCEEDED = new ErrorCode(1_042_009_001,
            "本机构「{}」配额已用尽（{} / {}），请联系管理员扩容或等待下一计费周期");
    ErrorCode QUOTA_NOT_EXISTS = new ErrorCode(1_042_009_002, "配额记录不存在");
    ErrorCode FILE_USAGE_LOG_IMMUTABLE = new ErrorCode(1_042_009_003,
            "文件计量日志是计费证据，只能追加，不提供修改与删除入口");
    ErrorCode PRESIGN_NOT_ALLOWED = new ErrorCode(1_042_009_004, "无权为该文件签发{}链接");

    // ========== 扩展字段 1-042-010-000 ==========

    ErrorCode FIELD_DEF_NOT_EXISTS = new ErrorCode(1_042_010_000, "扩展字段定义不存在");
    ErrorCode FIELD_DEF_KEY_DUPLICATE = new ErrorCode(1_042_010_001,
            "同一实体类型下字段标识「{}」已存在");
    ErrorCode FIELD_DEF_REQUIRED_MISSING = new ErrorCode(1_042_010_002, "「{}」为必填项，请补全");
    ErrorCode FIELD_DEF_VALIDATE_FAILED = new ErrorCode(1_042_010_003, "「{}」校验不通过：{}");
    ErrorCode EXT_FIELD_USE_FORM_DESIGN = new ErrorCode(1_042_010_004,
            "扩展字段不支持「分组」控件。需要分组与子表请改用低代码表单设计器——"
                    + "扩展字段的定位是给主表加几个机构自定义列，不是重建一套表单");
    ErrorCode EXT_FIELD_RULE_VISIBLE_FORBIDDEN = new ErrorCode(1_042_010_005,
            "扩展字段定义里出现了 rule_visible=1 的行，拒绝启动。规则判定字段必须是静态列");
    ErrorCode FIELD_DEF_ENTITY_TYPE_INVALID = new ErrorCode(1_042_010_006,
            "宿主实体类型「{}」不支持扩展字段。只有项目、标的、委托方、资料、报告这五类可以加");
    ErrorCode FIELD_DEF_KEY_INVALID = new ErrorCode(1_042_010_007,
            "字段标识「{}」不合法：只能用小写字母开头，后接小写字母、数字或下划线，长度 2-63");
    ErrorCode FIELD_DEF_KEY_IMMUTABLE = new ErrorCode(1_042_010_008,
            "字段标识创建后不可修改。改了会让已存数据里的这个字段变成孤儿——"
                    + "界面上它还显示着名字，值却再也读不出来。需要换标识请停用旧字段、另建一个");
    ErrorCode FIELD_DEF_WIDGET_UNSUPPORTED = new ErrorCode(1_042_010_009,
            "控件类型「{}」不在控件契约里，或契约里标了不支持。渲染器认不出它，存进去也显示不出来");
    ErrorCode FIELD_DEF_WIDGET_INCOMPATIBLE = new ErrorCode(1_042_010_010,
            "控件类型不能从「{}」改成「{}」：已有数据的值类型对不上，而历史行里的 JSON 无法回头校验。"
                    + "同族之间可以改（单行文本↔多行文本、数字↔滑块、下拉↔单选）");
    ErrorCode FIELD_DEF_SCENE_INVALID = new ErrorCode(1_042_010_011,
            "渲染场景「{}」不合法，只支持 FORM（新增/编辑）、DETAIL（详情）、BOTH（两者）");
    ErrorCode FIELD_DEF_VALIDATE_JSON_INVALID = new ErrorCode(1_042_010_012,
            "字段「{}」的校验规则不是合法的条件组：{}。校验规则必须写明 must 与 message");
    ErrorCode FIELD_DEF_PLATFORM_ROW_IMMUTABLE = new ErrorCode(1_042_010_013,
            "「{}」是平台预置字段，{}。机构可以另建自己的字段，但不能改动平台的那一份——"
                    + "所有机构共用同一份定义，才谈得上口径一致");
    ErrorCode FIELD_DEF_DELETE_FORBIDDEN = new ErrorCode(1_042_010_014,
            "扩展字段不提供删除，只能停用。30 年档案里的报告可能引用了它，"
                    + "删掉定义之后那些报告上的字段就成了没有名字的值");
    ErrorCode FIELD_DEF_ENTITY_TYPE_IMMUTABLE = new ErrorCode(1_042_010_015,
            "字段不能从「{}」挪到「{}」：值存在各宿主表自己的 ext_json 列里，"
                    + "换了宿主等于把已填的值留在旧表里。需要请在新宿主上另建一个同名字段");
    ErrorCode EXT_FIELD_KEY_UNKNOWN = new ErrorCode(1_042_010_016,
            "「{}」不是本机构在{}上定义过的扩展字段。已停用的字段不报这句——"
                    + "它的值仍在库里、详情页仍显示，只是本次提交上来的那一份会被忽略");
    ErrorCode EXT_FIELD_VALUE_INVALID = new ErrorCode(1_042_010_017,
            "「{}」的值不合法：{}");
    ErrorCode EXT_FIELD_WIDGET_NOT_STORABLE = new ErrorCode(1_042_010_018,
            "控件「{}」不能用作扩展字段：{}。扩展字段的定位是给主表加几个机构自定义列，"
                    + "值必须是能原样存进 JSON 列的普通标量或数组");
    ErrorCode FIELD_DEF_VALIDATE_REF_UNKNOWN = new ErrorCode(1_042_010_019,
            "字段「{}」的校验规则引用了「{}」，而它不是同一宿主上启用中的扩展字段"
                    + "（不存在，或已被停用）。扩展字段的校验规则只能引用兄弟扩展字段——"
                    + "引用宿主静态列的话，求值时那个键在数据里根本不存在，条件会静默按 null 判定；"
                    + "引用已停用的兄弟也一样：停用之后它的值不再被写入，这条规则从此永远判不出来");
    ErrorCode FIELD_DEF_DISABLE_REFERENCED = new ErrorCode(1_042_010_020,
            "「{}」还不能停用：{}的校验规则引用着它。先把那几条规则里对它的引用去掉，再停用本字段——"
                    + "直接停用的后果是那些规则静默失效（求值时取不到它的值，"
                    + "「操作数没填就不检查」会把整条规则跳过），而界面上它们看着还配着");

    // ========== 溯源 1-042-011-000 ==========

    ErrorCode PROVENANCE_NOT_EXISTS = new ErrorCode(1_042_011_000, "溯源记录不存在");
    ErrorCode PROVENANCE_IMMUTABLE = new ErrorCode(1_042_011_001,
            "溯源记录存的是原文快照，只能追加不能修改——指针会失效，快照不会，改了就不再是证据");
    // 🔴 002–009 是 I6-a 加的，全部落在【写】路径上（QlzgProvenanceServiceImpl#create）。
    //    八条拦的是同一种失败模式的两半：
    //    ① 「一行看起来正常的溯源，三年后答不出任何问题」——缺快照、缺定位符、缺算式、缺条款号。
    //       这类缺失【不报错】：面板照样弹出来，只是那一格里是空的，
    //       而评估师会把它当成「这个数没有依据」，去改结论而不是去补依据。
    //    ② 「一行自相矛盾的溯源」——给政府发布文件填置信度、给 AI 段落不填置信度。
    //       前者渲染成「本依据置信度 95%」，后者让 R16 的确认队列失去排序依据。
    //    所以一律当场拒绝，不留一行静默失效的证据。
    // 🔴 刻意【没有】「未知的来源类型」这一条：CreateCommand 收的是枚举不是字符串，
    //    内部写入方拼错类型在编译期就过不去。留一条永远不会被抛的码，
    //    下一个读 ErrorCodeConstants 的人会以为「原来还能从外面传字符串进来」
    ErrorCode PROVENANCE_SOURCE_TYPE_RESERVED = new ErrorCode(1_042_011_002,
            "「{}」类溯源是预留枚举位，{}。现在写进去，溯源面板会渲染出一个"
                    + "没有图标、没有文案、也没有跳转目标的类型，而那一行看起来是正常数据");
    ErrorCode PROVENANCE_SNAPSHOT_TEXT_REQUIRED = new ErrorCode(1_042_011_003,
            "{} 类溯源必须带原文快照文本。指针会失效——资料被删、案例来源网站下线、参数库改版，"
                    + "而报告里的每一个数字仍要能自证出处；少了快照，这一行三年后什么都答不出");
    ErrorCode PROVENANCE_LOCATOR_REQUIRED = new ErrorCode(1_042_011_004,
            "{} 类溯源必须带定位符：{}");
    ErrorCode PROVENANCE_FORMULA_REQUIRED = new ErrorCode(1_042_011_005,
            "CALC 类溯源必须带算式文本。「来源：测算 #{}」不足以自证——"
                    + "质询现场的标准动作是「你重算一遍给我看」，而 15 年后系统还在不在是另一个问题");
    ErrorCode PROVENANCE_CLAUSE_REF_REQUIRED = new ErrorCode(1_042_011_006,
            "TEMPLATE 类溯源必须带准则条款号（写在算式文本那一列）：一段正文出自报告模板，"
                    + "就得答得出它是按哪一条准则这么写的，否则模板改版时无人知道哪一段要跟着改");
    ErrorCode PROVENANCE_CONFIDENCE_NOT_APPLICABLE = new ErrorCode(1_042_011_007,
            "{} 类溯源不能带置信度：只有 AI 生成的内容才有置信度，其余各类的依据是确定的。"
                    + "给一份政府发布文件填 0.95 会渲染成「本依据置信度 95%」，"
                    + "那会让评估师以为所有依据都是估出来的");
    ErrorCode PROVENANCE_CONFIDENCE_REQUIRED = new ErrorCode(1_042_011_008,
            "AI 类溯源必须带置信度（0.0000 – 1.0000）：它是「这段文字有多可信」的唯一记录，"
                    + "而 AI 段落全部要进 R16 的人工确认队列，没有置信度就排不出先后");
    ErrorCode PROVENANCE_CONFIDENCE_OUT_OF_RANGE = new ErrorCode(1_042_011_009,
            "置信度「{}」超出 0.0000 – 1.0000");
    // 🔴 010 与上面九条不是一类：那九条拦的是【写】，这一条拦的是【引用】。
    //    字段的 provenance_id 由前端回传（它只是把读到的编号原样送回来），
    //    于是「引用另一份报告的证据」在传输上是合法的。
    //    不拦的后果不是崩，是【静默的错误档案】：弹层照样弹出、
    //    内容照样 100% 来自 qlzg_provenance（D8② 形式上成立），
    //    而它显示的原文属于另一个标的 —— 比不弹更坏
    ErrorCode PROVENANCE_NOT_IN_REPORT = new ErrorCode(1_042_011_010,
            "溯源记录「{}」不属于报告「{}」，不能挂到它的字段上："
                    + "挂上去之后弹层会显示出处的原文，而那份原文是别的标的的");

    // ========== 话术库 1-042-012-000 ==========

    ErrorCode PHRASE_NOT_EXISTS = new ErrorCode(1_042_012_000, "话术不存在");
    ErrorCode PHRASE_NOT_APPROVED = new ErrorCode(1_042_012_001,
            "话术「{}」未通过审核，不会进入候选列表——未审核的话术会污染报告");
    ErrorCode PHRASE_TRIGGER_EXPR_INVALID = new ErrorCode(1_042_012_002, "话术「{}」的触发条件不是合法 JSON：{}");
    // 🔴 003–011 是 I4-c 加的。其中 004 / 005 / 006 三条堵的是同一种失败模式：
    //    「话术还在库里、管理页还看得见，但永远进不了候选列表」——
    //    而候选列表是空的这件事不报错，评估师只会以为机构没配话术。
    //    所以判据一律落在写路径上，宁可当场拒绝也不留一条静默失效的行。
    //    （品类码不存在走 CATEGORY_NOT_EXISTS，不另立一条：QlzgCategoryService#getVisibleCategory
    //      已经会抛它，而那句「评估品类「{}」不存在」对这个场景已经说清楚了。）
    ErrorCode PHRASE_PLATFORM_ROW_IMMUTABLE = new ErrorCode(1_042_012_003,
            "平台公共话术「{}」不可修改——请复制一份成机构自有话术再改");
    ErrorCode PHRASE_TRIGGER_KEY_NOT_INDEXED = new ErrorCode(1_042_012_004,
            "话术「{}」的触发条件用了键「{}」，它不在品类「{}」的可检索属性里。"
                    + "写错的键不会报错、只会永远不命中，这条话术就再也排不到前面");
    ErrorCode PHRASE_SECTION_UNKNOWN = new ErrorCode(1_042_012_005,
            "话术「{}」挂的章节码「{}」不在报告章节树里。留空才是「不限章节」，"
                    + "填一个不存在的码会让它在任何一节的候选列表里都不出现");
    ErrorCode PHRASE_PLACEHOLDER_UNKNOWN = new ErrorCode(1_042_012_006,
            "话术「{}」的正文里用了占位符「{}」，它既不在品类属性里也不在报告字段里，"
                    + "插入报告时永远取不到值");
    /**
     * 🔴 文案里必须把【两个】命名空间都点出来，不能只说「在当前标的上」
     *
     * <p>{@code buildContext} 的取数顺序是 ① 报告字段（{@code putIfAbsent}，所以它优先）
     * ② 标的属性索引（兜底）。只说「标的」会把评估师引到标的属性页上去找一个
     * <b>根本不是标的属性</b>的键 —— 平台话术里的 {@code client_name}、
     * {@code subject_desc}、{@code purpose} 全都只能来自报告字段，
     * 它们在标的属性里永远不存在，照着那句话找是找不到的。
     * 与 {@link #PHRASE_PLACEHOLDER_UNKNOWN} 保持同一个口径（那一条说的就是「既不在……也不在……」）
     */
    ErrorCode PHRASE_PLACEHOLDER_UNRESOLVED = new ErrorCode(1_042_012_007,
            "话术「{}」插入失败：正文里的「{}」取不到值——报告字段与标的属性两处都没有它。"
                    + "先在报告里把同名的那一格填出来（报告字段优先于标的属性），"
                    + "或把这个属性补进标的。{}");
    ErrorCode PHRASE_DELETE_USED_FORBIDDEN = new ErrorCode(1_042_012_008,
            "话术「{}」已被插入过 {} 份报告，不能删除——历史报告的溯源指向它，"
                    + "删掉之后那条溯源查不到原文。要让它不再出现在候选里，请驳回审核");
    ErrorCode PHRASE_CONTENT_TEMPLATE_SYNTAX = new ErrorCode(1_042_012_009,
            "话术「{}」的正文里有 {}，那是报告模板的双花括号语法。"
                    + "话术正文是要整段塞进一个字段的值，poi-tl 不会再扫它一遍，"
                    + "照这样存下去，最终报告里印的就是字面量。请改成单花括号，或删掉这对括号");
    // 🔴 一条带 {} 载体的通用码，专门装「提交本身不合法」这类不值得单立一条的情形
    //    （正文清空、审核状态传了枚举外的值）。刻意【不】用 GlobalErrorCodeConstants.BAD_REQUEST：
    //    那条的文案是死的「请求参数不正确」，评估师看不出到底哪个字段错了，
    //    而这两处的具体原因都在服务端手里、说一句就能省他一次来回试。
    ErrorCode PHRASE_REQUEST_INVALID = new ErrorCode(1_042_012_010, "话术「{}」的这次提交不合法：{}");
    // 🔴 与 003 刻意分成两条，虽然两边拦的都是平台行：003 拦的是【改】，本条拦的是【审】，
    //    而两者给出的出路不同 —— 改的出路是「复制一份再改」，审的出路是「复制一份，那份归你审」。
    //    合成一条（文案取 003）的后果是：技术负责人在管理页点「通过」，
    //    收到一句「不可修改——请复制一份成机构自有话术再改」，
    //    而他并没有想改任何东西，只会以为按钮坏了。
    //    🔴 这条之所以存在，是因为 56 条平台种子一律以 DRAFT 出厂（见脚本 19 头注释），
    //    而候选列表那道 SQL 闸只取 APPROVED —— 不给机构一条走得通的审核路径，
    //    结果就是候选面板对每个机构都恒空、HTTP 200、日志干净。
    ErrorCode PHRASE_PLATFORM_REVIEW_FORBIDDEN = new ErrorCode(1_042_012_011,
            "平台公共话术「{}」由平台审核，机构不能审它。"
                    + "要在本机构用它，请复制成机构自有话术——复制出来的那份是草稿，归你审");

    // ========== 准则与监管 1-042-013-000 ==========

    ErrorCode STANDARD_NOT_EXISTS = new ErrorCode(1_042_013_000, "准则不存在");
    ErrorCode STANDARD_CLAUSE_NOT_EXISTS = new ErrorCode(1_042_013_001, "准则条款不存在");
    ErrorCode STANDARD_SUPERSEDED = new ErrorCode(1_042_013_002,
            "引用的准则「{}」已于 {} 废止，由「{}」取代。引用废止准则是报告硬伤");
    ErrorCode STANDARD_EXPIRING = new ErrorCode(1_042_013_003,
            "引用的准则「{}」将于 {} 失效（{} 天内），新版文号为「{}」，请确认是否换版");

    // ========== 签章与归档 1-042-014-000 ==========
    // 🔴 三级审核、签章与归档已移出 MVP（方案 V5 三轮要求 6，排 I30 / I31）。
    //    号段先占住，MVP 期不会抛这里的任何一条。

    // ========== 项目进度 1-042-015-000 ==========
    // 🔴 项目进度移出 MVP（方案 V5 三轮要求 8，排 I32）。号段先占住。

    // ========== 文件直下（presign-get）1-042-016-000 ==========

    /**
     * 文件编号取不到行
     *
     * <p>🔴 「不存在」与「属于别的机构」<b>刻意合成同一条</b>：{@code FileApi#getFileList}
     * 对两者都只返回空列表，而分成两条错误码等于给探测者一个「这个编号存在吗」的判定器。
     * 评估报告的文件名里常带着委托方名字，泄露「存在」本身就已经是泄露
     */
    ErrorCode FILE_PRESIGN_NOT_EXISTS = new ErrorCode(1_042_016_000,
            "文件（{}）不存在，或者不属于本机构");

    /**
     * 这一类文件不允许签发直链
     *
     * <p>🔴 公章图 / 签名图（{@code QLZG_SEAL}）走这一条：一个泄露的直链
     * 等于交付一枚可复制的印章，所以它<b>只能</b>走服务端鉴权代理（§14.4，I30）。
     * 平台通用文件（{@code INFRA_COMMON}）也走这一条 —— 头像与富文本图片
     * 不是评估执业资料，把它们放进这个端点等于给整桶文件开一个统一的签发口
     *
     * <p>⚠️ 报告模板（{@code QLZG_TEMPLATE}）<b>也</b>走这一条，但理由与上面两条不同：
     * 平台预置模板是 {@code tenant_id = 0} 的行，它的 docx 归<b>平台租户</b>，
     * infra 那道租户校验（§1.9 B2）会如实拒绝一个普通机构 ——
     * 而要让「平台级公开文件」过去，就得放宽本仓<b>唯一一处</b>文件可见性判据。
     * 模板设计器另有 {@code QlzgTemplateDesignServiceImpl#downloadUrl} 那条内部通路，
     * 且 §11.14.1 的采集点表里压根没有「模板」这一行，所以不受理是<b>如实</b>的
     */
    ErrorCode FILE_PRESIGN_BIZ_TYPE_FORBIDDEN = new ErrorCode(1_042_016_001,
            "这一类文件（{}）不允许签发下载直链：{}");

    /**
     * 没有任何业务记录认领这个文件
     *
     * <p>🔴 这是<b>默认拒绝</b>那一条。判据是「反查」：由文件编号去找认领它的业务行
     * （资料 / 报告 / 案例佐证三张表），找不到就不签。
     * 反过来（让前端传 {@code bizId} 进来）等于把授权判据交给调用方声明 ——
     * 而声明错了不报错，只是把别人项目里的文件签了出去
     */
    ErrorCode FILE_PRESIGN_OWNER_NOT_FOUND = new ErrorCode(1_042_016_002,
            "找不到认领文件（{}）的业务记录，已拒绝签发直链");

    /**
     * 这一类文件不支持声明的这个用途
     *
     * <p>🔴 用途（{@code action}）由调用方声明、服务端按 {@code biz_type} 校验，
     * 因为「下载」与「预览」在账单上是两行、两个价（§11.14.1）。
     * 不校验的话，把批量取件一律声明成 {@code PREVIEW} 就能落到便宜的那一档，
     * 而两个数都在库里、都合法，没有任何机制发现它被填错了
     */
    ErrorCode FILE_PRESIGN_ACTION_NOT_ALLOWED = new ErrorCode(1_042_016_003,
            "文件（{}）不支持用途「{}」，本类文件允许的用途是：{}");
}
