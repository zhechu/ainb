package cn.enlev.ainb.module.infra.framework.sourcehygiene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 计量模块的十条「读代码读不出来、但一旦破了账单就错」的纪律，用扫源码的方式钉死。
 *
 * <h3>为什么是扫源码，不是运行时断言</h3>
 * 这十条都是<b>结构性</b>约束：违规的那行代码在功能测试里往往是<b>绿的</b>
 * （删一行计量流水，接口返回 200、页面刷新正常），只有在客户拿对账单来质疑时才暴露。
 * 运行时断言要等到那一刻才失败，而那时数据已经没了。
 *
 * <p>方案 §11.14.1 判据 2 的原话是「只追加表的 UPDATE 只能来自指定 Job，
 * <b>且这件事要能被机器验证</b>」。{@code AgentUsageLogMapper} 的注释里写着
 * 「架构测试可以在将来补一条扫描来钉死这点」——这里就把那条补上，不再留给将来。
 *
 * <h3>十条分三组</h3>
 * <ul>
 *   <li><b>引用白名单</b>（前三条）：谁能拿到这三张计量表的 Mapper。这是最外层的一堵墙，
 *       因为 {@code deleteById} / {@code updateById} 是从 MyBatis-Plus <b>继承</b>来的、
 *       技术上一直存在，逐个方法名去枚举必然漏；</li>
 *   <li><b>事务与 SQL 口径</b>（第四、五条）：计量不许开新事务（纪律 ① 要求同生共死）；
 *       手写 SQL 碰 {@code infra_file} 必须自己写 {@code deleted = 0}（逻辑删除插件不管注解里的 SQL）；</li>
 *   <li><b>守卫 A1 / A2</b>（后五条，方案 §11.14.1 判据 2 与判据 1）：
 *       A1 钉死计费两列 {@code actual_bytes} / {@code meter_kind} 的<b>唯一</b>写入路径
 *       ——「没有 setter、没有继承来的 update、只有一条带 {@code WHERE meter_kind='INTENT'} 门的 @Update」；
 *       A2 把「过堆」（把文件字节读进后端内存）的门收成两份白名单。
 *       🔴 A2 那两条只扫 {@code src/main}，理由写在 {@link #assertCallSiteWhitelist} 上。</li>
 * </ul>
 *
 * <h3>🔴 扫源码的守卫必须自带「不空转」的证明</h3>
 * 一条扫源码的断言有两种失败方式：<b>红了</b>（有人违规）与<b>假绿</b>（认法失效，
 * 扫描域悄悄变成空集）。后者更危险，因为它长得跟「一切正常」一模一样。
 * 所以每条守卫都配了一个下限（{@code scanned >= N}）、一个等号（A1② 那一条：
 * 碰计费两列的注解 SQL 必须<b>恰好</b>是一条，扫到 0 条就是认法失效）或一段自检
 * （{@link #requiresNewDetectorIsNotVacuous()}、{@link #referenceDetectorIsNotVacuous()}、
 * {@link #billingAndDoorDetectorsAreNotVacuous()}），
 * 先证明「该抓的抓得到」，再谈「没抓到就是干净的」。
 *
 * <p>⚠️ 同理，<b>红得没道理的守卫比没有守卫更糟</b>：它会被下一个人「修」成
 * 把触发它的那段注释删掉，于是规则和它的理由一起消失。
 * {@link #stripComments} 存在的全部理由就是不让这件事发生 ——
 * 源码里有两处注释在解释「为什么不能用 REQUIRES_NEW」，它们必须被放过；
 * 而白名单那几条也同样要先剔注释，否则<b>凡是注释里提了一句某个 Mapper 名字的文件
 * 都会被要求进白名单</b>，那份白名单就不再是「能改这张表的代码路径全集」了。
 * 本仓光是<b>注释</b>里提到 {@code actual_bytes} / {@code meter_kind} 的地方就有四十多处
 * （它们全都在解释这条纪律），A1 若不先剔注释，第一秒就是红的。
 *
 * @author 走进新时代
 */
public class MeteringAppendOnlyGuardTest {

    /**
     * 允许引用 {@code FileUsageLogMapper} 的文件
     *
     * <p>🔴 这条禁令管的是「谁能碰这张表」，不是「谁调了 deleteById」。
     * 后者的写法太多（{@code mapper.deleteById} / {@code delete(wrapper)} / 通过
     * {@code IService} 转一手 / 在 XML 里写），逐个枚举必然漏；
     * 而<b>把引用面收成一份白名单</b>是唯一能穷尽的做法。
     *
     * <p>为什么必须收：{@code BaseMapperX} 从 MyBatis-Plus 继承来的 {@code deleteById} /
     * {@code updateById} 在技术上一直存在，只是 {@code FileUsageLogMapper} 自己不声明。
     * 任何一个 Controller 或别的 Service 只要注入这个 mapper，就能把一行收费依据删掉——
     * 而 {@code infra_file_usage_log} 连 {@code deleted} 列都没有，那是一条真 DELETE，
     * 事后<b>无法与「本来就没这笔」区分</b>（§10.8 弱引用那一节的原话）。
     *
     * <p>🔴 对账 Job（I6）<b>不在这份白名单里，也刻意不加进去</b>：
     * {@code FileUsageReconcileServiceImpl} 走的是 {@code FileUsageLogService} 的
     * {@code listIntentForReconcile} / {@code reconcileActualBytes}，一次都不直接碰 Mapper。
     * 唯一会改这张表的那条 {@code @Update} 就住在 Mapper 自己身上，
     * 而<b>只有 Service 能调到它</b> —— 白名单窄一格，能改账的路就少一条。
     *
     * <p>⚠️ 每一个例外条目下面都写着它<b>只读还是也写</b>，加新的时候照这个格式写。
     * 目前生产代码里只有一个例外（{@code MeteringBillServiceImpl}，纯读），
     * 其余全是测试 —— 而测试之所以能进白名单，靠的正是
     * 「{@code FileUsageLogService} 刻意只写不读，所以想验落库结果只有 Mapper 这一条路」。
     */
    private static final Set<String> FILE_USAGE_LOG_MAPPER_ALLOWED = Set.of(
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/dal/mysql/metering/FileUsageLogMapper.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/metering/FileUsageLogServiceImpl.java",
            // 🔴 账单 Service（对账页）：它要的是【聚合】，而 FileUsageLogService 是刻意只写不读的
            //    （接口上只有一个 createUsageLog，理由写在它的类注释里）。于是那四条 @Select
            //    与两条明细查询只能从 Mapper 上直接调 —— 全部是 SELECT，一次都不写。
            //    ⚠️ 存储那一侧走的是 StorageSnapshotService#getSnapshot，所以那份白名单里没有本文件；
            //    两个维度形状不同不是疏忽，是「有读口的走 Service、没读口的走 Mapper」这条判断的结果
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/metering/MeteringBillServiceImpl.java",
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/service/metering/FileUsageLogServiceImplTest.java",
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/framework/sourcehygiene/MeteringAppendOnlyGuardTest.java",
            // 🔴 为什么这一个测试可以碰这张表：它要断言的正是「计量行【落库了】没有」——
            //    §11.14.1 判据 1「3 批 6 份必须是 6 行」、判据 2「秒传命中记 0 字节但仍是一行」、
            //    #12「业务回滚时计量行跟着没了」。Mock 证不了这些：Mock 只能证明「有人调了 insert」，
            //    证明不了「表里有 6 行」。而 FileUsageLogService 是【刻意只写不读】的
            //    （接口上只有一个 createUsageLog，见它的类注释），
            //    所以想读落库结果就只有 Mapper 这一条路 —— 这不是绕过了纪律，是纪律本身留的读口。
            //    ⚠️ 它只 selectList，一次都不写；哪天这里出现 insert/update/delete，就是真出事了
            "enlev-module-qlzg/src/test/java/cn/enlev/ainb/module/qlzg/service/material/QlzgMaterialServiceImplTest.java",
            // 🔴 这一个测试比上面那个多一件事：它【故意】直接调 Mapper 的
            //    reconcileActualBytes 与 insert，因为要验的正是那条 @Update 本身 ——
            //    「WHERE 里带 meter_kind='INTENT' 所以第二趟改不动」与
            //    「SET 只碰 actual_bytes / meter_kind / updater，意图值和事件时间一个不动」
            //    这两件事只能由真 SQL 在真库上证明，Mock 与 Service 层都看不见 WHERE。
            //    造数据也走 Mapper 而不是 createUsageLog：后者会去取当前登录用户，
            //    而对账 Job 跑的时候【没有】登录用户（@TenantIgnore + Quartz 线程）
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/service/metering/FileUsageReconcileServiceImplTest.java",
            // ⚠️ 与上一个同一种理由、验的是另一件事：它断言「签发那一刻记下的 bytes 就是文件总大小」
            //    与「对账之后 actual_bytes 与日志字节一致」，两头都要读落库结果。只 selectListByPresignIds
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/service/metering/PresignMeteringReconcileTest.java",
            // ⚠️ 它要验的是「被拒的下载【不该】留下计量行」与「放行的下载留下的是 RELAY 行」——
            //    一个「必须有 0 行」的断言只能读表，读不到就证明不了。只 selectList
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/controller/admin/file/DirectDownloadWhitelistTest.java",
            // 🔴 账单四条聚合是【手写 SQL】，而手写 SQL 的错全部是「跑起来才知道」的那一类：
            //    列名拼错、别名与 UsageBillGroup 对不上、GROUP BY 少一列、SUM 漏了 COALESCE。
            //    Mock 会把被测对象本身 stub 掉，一律全绿。本类唯一会写的是 insert（造数据），
            //    它测的就是这个 Mapper，没有别的入口可走
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/dal/mysql/metering/FileUsageLogMapperBillTest.java",
            // ⚠️ 账单 Service 的单元测试，@MockitoBean 掉两个 Mapper 来喂分组数据。
            //    它一次都不真跑 SQL —— 真跑 SQL 的是上面那个 FileUsageLogMapperBillTest
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/service/metering/MeteringBillServiceImplTest.java"
    );

    /**
     * 允许引用 {@code FileUsageOrphanMapper} 的文件
     *
     * <p>这张表存的是「关联不回计量流水的对象存储访问日志行」，本身就是一条安全告警：
     * 有人在用不是我们签发的 URL 访问桶。它同样是只追加的（无 {@code update_time} /
     * {@code deleted}），而删掉一行的后果是<b>把一次可疑访问抹成没发生过</b> ——
     * 与删计量流水同一种不可辨认：事后无法区分「没有这条告警」和「告警被清了」。
     *
     * <p>{@code FileUsageOrphanMapper} 的类注释里承诺「继承来的 delete/update 由
     * {@code MeteringAppendOnlyGuardTest} 的引用白名单挡着」，这一条就是把那句承诺兑现。
     */
    private static final Set<String> FILE_USAGE_ORPHAN_MAPPER_ALLOWED = Set.of(
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/dal/mysql/metering/FileUsageOrphanMapper.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/metering/FileUsageReconcileServiceImpl.java",
            // 🔴 账单 Service 只调 selectCountInPeriod：孤儿行在页面上是【一行红字告警】，
            //    永远不折进金额（MeteringBillRespVO#orphanCount 的注释）。纯读，一次都不写
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/metering/MeteringBillServiceImpl.java",
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/service/metering/FileUsageReconcileServiceImplTest.java",
            // ⚠️ 与上面那个账单测试成对：它要钉的正是「孤儿数【不进】合计」，
            //    所以必须能把那个数喂成一个非 0 的值。@MockitoBean，不真跑 SQL
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/service/metering/MeteringBillServiceImplTest.java",
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/framework/sourcehygiene/MeteringAppendOnlyGuardTest.java"
    );

    /**
     * 允许引用 {@code StorageSnapshotMapper} 的文件
     *
     * <p>{@code accumulateSample} 是全表唯一的 UPDATE 入口，而这张表<b>跨月即冻结</b>：
     * 往历史行上加量等于篡改已出账的月份。所以引用面同样要收成一份。
     */
    private static final Set<String> STORAGE_SNAPSHOT_MAPPER_ALLOWED = Set.of(
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/dal/mysql/metering/StorageSnapshotMapper.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/metering/StorageSnapshotServiceImpl.java",
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/service/metering/StorageSnapshotServiceImplTest.java",
            "enlev-module-infra/src/test/java/cn/enlev/ainb/module/infra/framework/sourcehygiene/MeteringAppendOnlyGuardTest.java"
    );

    /** 手写 SQL 里认「基表 infra_file」的正则：后面不能跟 {@code _}，否则会误伤 infra_file_config 等 */
    private static final Pattern INFRA_FILE_TABLE = Pattern.compile("infra_file(?!_)");

    /** 计量 Service 所在的目录，用来限定 REQUIRES_NEW 那条禁令的扫描域 */
    private static final String METERING_SERVICE_SEGMENT = "/service/metering/";

    /**
     * 认「真的把传播级别写成了 REQUIRES_NEW」的那一行
     *
     * <p>两种写法都收：{@code Propagation.REQUIRES_NEW} 是常规写法；
     * 后一支是<b>静态导入</b>了枚举常量的写法（{@code propagation = REQUIRES_NEW}），
     * 只认前一种就会漏。
     *
     * <p>🔴 不认光秃秃的 {@code REQUIRES_NEW}：那会命中<b>解释为什么不能用它的注释</b>
     * —— {@code FileUsageLogService} 与它的 Impl 各有一处这样的注释。
     * 一条「因为在注释里解释了这条纪律而变红」的守卫，下一个人的处置是把注释删掉，
     * 于是规则连同它的理由一起消失，守卫反而促成了它要防的事。
     */
    private static final Pattern REQUIRES_NEW_USAGE = Pattern.compile(
            "Propagation\\s*\\.\\s*REQUIRES_NEW|propagation\\s*=\\s*REQUIRES_NEW");

    /**
     * 计量 Service 的文件数下限，防止扫描域悄悄变空
     *
     * <p>🔴 这是个<b>下限</b>而不是等号：加了新文件不用回来改它，只有「扫到的比现有的还少」
     * 才说明认法失效了（目录改名、或者 Windows 上 {@code relativize} 没把分隔符统一成
     * {@code /}，那条 REQUIRES_NEW 禁令就会静默空转）。数字取自 I6 之后的实际文件数，
     * 宁可略低也不要贴着写 —— 贴着写的下限每加一个文件就得改一次，
     * 而「改一个数字」正是最容易被顺手做掉、连带把守卫的意义一起改没的动作。
     */
    private static final int METERING_SERVICE_FILE_FLOOR = 12;

    // ==========================================================================================
    // 守卫 A1 —— 方案 §11.14.1 判据 2：「只追加表的 UPDATE 只能来自指定 Job，
    //               且这件事要能被机器验证」。这里守的是那两列计费口径本身
    // ==========================================================================================

    /** 全仓唯一允许出现「碰计费两列的注解 SQL」的文件 */
    private static final String FILE_USAGE_LOG_MAPPER_PATH =
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/dal/mysql/metering/FileUsageLogMapper.java";

    /** 计费两列。{@code bytes} 不在里面 —— 它是意图值，写入时就要有，改它的路另有守卫（引用白名单） */
    private static final Pattern BILLING_COLUMN = Pattern.compile("actual_bytes|meter_kind");

    /**
     * 「不可逆」那道门：{@code WHERE} 之后必须出现 {@code meter_kind = 'INTENT'}
     *
     * <p>🔴 只在 {@code WHERE} <b>之后</b>找，不是整句里找：{@code SET} 那一半也含
     * {@code meter_kind}（置成 RECONCILED），整句匹配的话一句
     * {@code SET meter_kind = 'INTENT'} 就能把这条守卫骗过去 ——
     * 而它恰恰是最危险的一种写法（把已对账的行改回待对账，于是重跑一次就能再改一遍账）。
     */
    private static final Pattern RECONCILE_GATE = Pattern.compile("meter_kind\\s*=\\s*'INTENT'");

    /**
     * DO 上那个回填用的 setter
     *
     * <p>🔴 生产代码里<b>一次都不许出现</b>，所以这条没有白名单。理由不是风格：
     * 走 setter + {@code updateById} 的那条路<b>没有 {@code WHERE meter_kind='INTENT'} 这道门</b>，
     * 于是「已经对过账的行」可以被改第二次，判据 2 的不可逆性就此消失，
     * 而代码看上去只是「顺手把值补上」。
     * 全仓唯一写 {@code actual_bytes} 的路是
     * {@code FileUsageLogMapper#reconcileActualBytes} 那条 {@code @Update}，它用
     * {@code #{actualBytes}} 传参、压根不经过 DO。
     */
    private static final Pattern SET_ACTUAL_BYTES = Pattern.compile("\\bsetActualBytes\\s*\\(");

    /**
     * MyBatis-Plus 从 {@code BaseMapper} 继承来的通用变更方法
     *
     * <p>🔴 认的是<b>字段名 + 方法名</b>，不是光秃秃的方法名：这三个 Service 里
     * 完全可能出现 {@code redisTemplate.delete(key)} 这类无害调用，
     * 只认方法名会让守卫在健康代码上变红 —— 而红得没道理的守卫会被下一个人直接删掉。
     *
     * <p>⚠️ 于是留下的唯一绕法是把字段改名。那是<b>一次评审看得见的显式动作</b>
     * （diff 里三个字段名一起变），与「悄悄多一处 {@code updateById}」不是一类风险，
     * 这里不再为它加一层机制。外层的引用白名单是真正的墙：能拿到这三个 Mapper 的
     * 生产文件总共只有三个。
     */
    private static final Pattern FILE_USAGE_LOG_MUTATION = Pattern.compile(
            "\\bfileUsageLogMapper\\s*\\.\\s*(updateById|update|deleteById|delete|deleteBatchIds|deleteByMap)\\s*\\(");

    /**
     * 同上，但语义更硬：孤儿表存的是「有人在用不是我们签发的 URL 访问桶」这条安全告警，
     * 而<b>入侵痕迹不能由被入侵的那一方自己抹掉</b>。它只许 {@code insert*} 与 {@code select*}
     */
    private static final Pattern ORPHAN_MUTATION = Pattern.compile(
            "\\bfileUsageOrphanMapper\\s*\\.\\s*(updateById|update|deleteById|delete|deleteBatchIds|deleteByMap)\\s*\\(");

    // ==========================================================================================
    // 守卫 A2 —— 方案 §11.14.1 判据 1：过堆（把文件字节读进后端内存）的路只剩白名单那几条
    // ==========================================================================================

    /**
     * 流式读字节的两个门：{@code FileApi/FileService#getFileContentStream}（跨模块的那一层）
     * 与 {@code FileClient#getContentStream}（存储客户端那一层）
     *
     * <p>🔴 收这两个名字而不是收 {@code FileClient#getContent}：{@code getContent} 这个名字
     * 在本仓被短信模板、站内信模板、话术、知识库段落等十几处无关的 DO 用着，
     * 按名字扫必然一片误报。而 {@code getContent} 在生产代码里<b>唯一</b>的可达路径是
     * {@code getContentStream} 的 default 实现（{@code new ByteArrayInputStream(getContent(path))}），
     * 所以守住流式那一层就等于守住了它 —— 想绕开就得直接注入 {@code FileClient}，
     * 那是下面 {@link #CLIENT_DOOR} 守的事。
     */
    private static final Pattern STREAM_DOOR = Pattern.compile(
            "\\b(?:getFileContentStream|getContentStream)\\s*\\(");

    /**
     * 裸客户端的两个门：拿到 {@code FileClient} 本体就等于拿到 {@code getContent}
     */
    private static final Pattern CLIENT_DOOR = Pattern.compile(
            "\\b(?:getFileClient|getMasterFileClient)\\s*\\(");

    /**
     * 允许把文件字节读进后端堆的文件（守卫 A2 之一）
     *
     * <p>九个文件分四类，每一类都对应一个<b>不得不</b>过堆的理由：
     * <ul>
     *   <li>声明与实现（{@code FileApi} / {@code FileApiImpl} / {@code FileService} /
     *       {@code FileServiceImpl} / {@code FileClient} / {@code S3FileClient}）—— 门本身；</li>
     *   <li>{@code FileController} —— 那条 {@code @PermitAll} + {@code @TenantIgnore} 的
     *       中转下载路由。🔴 它是<b>唯一</b>面向前端的过堆出口，而它前面站着
     *       {@code FileService#isRelayDownloadAllowed}（biz_type 白名单 + 一次性 {@code relay_token}）、
     *       单次 200 MB 上限、以及 {@code meter_kind='RELAY'} 的实测计量；</li>
     *   <li>qlzg 的两个抽取点（{@code QlzgMaterialExtractServiceImpl} 的 Tika 抽正文、
     *       {@code QlzgTemplateDesignServiceImpl} 的 docx 解析）—— 服务端要读文件内容才能干活，
     *       物理上没有「让浏览器直连对象存储」的替代方案。两者都用 try-with-resources。</li>
     * </ul>
     *
     * <p>🔴 方案判据 1 原文点的是 {@code SealImageController} 与 {@code FileUsageReconcileJob}，
     * 两者在本仓<b>都不成立</b>：前者压根不存在（公章图走的是 {@code FileController} 那条通用路由 +
     * {@code biz_type='QLZG_SEAL'} 白名单），后者只读访问日志、一个字节都不下。
     * 按 §11.14.1 判据 5 的口径「文档与代码冲突时代码赢」，这里守的是实际形状。
     */
    private static final Set<String> STREAM_DOOR_ALLOWED = Set.of(
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/api/file/FileApi.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/api/file/FileApiImpl.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/controller/admin/file/FileController.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/framework/file/core/client/FileClient.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/framework/file/core/client/s3/S3FileClient.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/file/FileService.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/file/FileServiceImpl.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/material/QlzgMaterialExtractServiceImpl.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/template/QlzgTemplateDesignServiceImpl.java"
    );

    /**
     * 允许拿到 {@code FileClient} 本体的文件（守卫 A2 之二）
     *
     * <p>六个文件里只有两个真会读字节：{@code FileServiceImpl}（那道唯一的闸）与
     * {@code FilePhysicalDeleteJob}（它要的是 {@code delete}，不是 {@code getContent}）。
     * 其余四个是工厂与配置的声明/实现。
     *
     * <p>⚠️ 这份白名单比 {@link #STREAM_DOOR_ALLOWED} 更容易被无意扩大 ——
     * 「我想上传一个文件」也会走 {@code getMasterFileClient()}。所以它的报错文案里
     * 明确指路：上传请走 {@code FileApi#uploadFile}，下载请走 presign 或那条中转路由，
     * 而不是自己拿客户端。
     */
    private static final Set<String> CLIENT_DOOR_ALLOWED = Set.of(
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/framework/file/core/client/FileClientFactory.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/framework/file/core/client/FileClientFactoryImpl.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/job/file/FilePhysicalDeleteJob.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/file/FileConfigService.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/file/FileConfigServiceImpl.java",
            "enlev-module-infra/src/main/java/cn/enlev/ainb/module/infra/service/file/FileServiceImpl.java"
    );

    /**
     * {@code src/main} 的文件数下限，防止 A1 / A2 的扫描域悄悄变空
     *
     * <p>实测 2026-11-04 全仓 {@code src/main/java} 下有 <b>2619</b> 个 .java，
     * 这里取 1500 —— 与 {@link #METERING_SERVICE_FILE_FLOOR} 同一个道理：
     * 下限要挡的是「认法失效」（{@code hasSegment(p,"main")} 写错、{@code javaSources} 抛异常被吞、
     * 或者仓库根认到了子模块上），那种情况下扫到的是 0 或者几十，1500 足以把它照出来；
     * 而贴着 2619 写会让每删几个类都要回来改这个数字。
     */
    private static final int MAIN_SOURCE_FILE_FLOOR = 1500;

    @Test
    @DisplayName("🔴 计量流水 Mapper 只允许被它的 Service 引用——任何一处多出来的引用都是一条能删收费证据的路")
    void fileUsageLogMapperHasSingleWriteEntryPoint() {
        assertReferenceWhitelist("FileUsageLogMapper", FILE_USAGE_LOG_MAPPER_ALLOWED);
    }

    @Test
    @DisplayName("🔴 孤儿日志 Mapper 只允许被对账 Service 引用——删一行等于把一次可疑访问抹成没发生过")
    void fileUsageOrphanMapperHasSingleWriteEntryPoint() {
        assertReferenceWhitelist("FileUsageOrphanMapper", FILE_USAGE_ORPHAN_MAPPER_ALLOWED);
    }

    @Test
    @DisplayName("🔴 存储快照 Mapper 只允许被它的 Service 引用——accumulateSample 是全表唯一的 UPDATE 入口")
    void storageSnapshotMapperHasSingleWriteEntryPoint() {
        assertReferenceWhitelist("StorageSnapshotMapper", STORAGE_SNAPSHOT_MAPPER_ALLOWED);
    }

    @Test
    @DisplayName("🔴 计量 Service 不许开新事务——纪律 ① 要求计量与业务同一个事务，一起回滚")
    void meteringServicesNeverOpenNewTransaction() {
        List<String> offenders = new ArrayList<>();
        int scanned = 0;
        for (Path file : javaSources()) {
            String relative = relativize(file);
            if (!relative.contains(METERING_SERVICE_SEGMENT)) {
                continue;
            }
            scanned++;
            offenders.addAll(findRequiresNew(readText(file), relative));
        }
        // 🔴 域不能是空的：一条也没扫到时，上面的绿是假的（例如目录改了名、
        //    或者 Windows 上的路径分隔符没被 relativize 统一成 /）
        assertTrue(scanned >= METERING_SERVICE_FILE_FLOOR,
                "只扫到 " + scanned + " 个计量 Service 文件，少于现有的 "
                        + METERING_SERVICE_FILE_FLOOR + " 个 —— 扫描域认法失效了，这条守卫正在空转");
        assertTrue(offenders.isEmpty(), () -> "计量 Service 里出现了 REQUIRES_NEW：" + offenders + "\n"
                + "计量开新事务的表现是「业务回滚了、计量流水留下了」——账上多出一笔从未发生的用量。\n"
                + "反过来（计量失败、业务不回滚）也同样是错的，方案 §11.14.1 纪律 ① 选的是同生共死：\n"
                + "一次因数据库抖动而失败的上传用户可以重试，一笔悄悄漏记的流量谁都找不回来。\n"
                + "⚠️ 如果确实需要在失败路径上记一笔（例如下载签发成功但业务后续失败），\n"
                + "正确做法是<b>调用方</b>自己开新事务再调 createUsageLog，而不是在 Service 上标 REQUIRES_NEW——\n"
                + "后者会让所有调用点一起变成独立事务，包括那些本该同生共死的。");
    }

    @Test
    @DisplayName("自检：REQUIRES_NEW 的认法不空转——真注解要认出来，注释里的字样要放过")
    void requiresNewDetectorIsNotVacuous() {
        // 正例：真的标了。认不出来 = 守卫形同不存在
        assertEquals(1, findRequiresNew(
                "@Transactional(propagation = Propagation.REQUIRES_NEW)\npublic Long x() { return 1L; }\n",
                "A.java").size(), "常规写法必须认出来");
        // 静态导入那一支：命中的是<b>用</b>它的那一行，import 本身不算
        assertEquals(List.of("A.java:3"), findRequiresNew(
                "package p;\n"
                        + "import static org.springframework.transaction.annotation.Propagation.REQUIRES_NEW;\n"
                        + "@Transactional(propagation = REQUIRES_NEW)\npublic Long x() { return 1L; }\n",
                "A.java"), "静态导入的写法也必须认出来，且行号要指到注解那一行");
        // 只 import 不用，不算违规（IDE 留下的无用 import 不该让守卫变红）
        assertTrue(findRequiresNew(
                "package p;\n"
                        + "import static org.springframework.transaction.annotation.Propagation.REQUIRES_NEW;\n"
                        + "public Long x() { return 1L; }\n", "A.java").isEmpty(),
                "光有 import 不算违规");
        // 反例：注释里解释这条纪律。这两段是本仓<b>真实存在</b>的注释，
        // 认成违规就会逼人把它们删掉，连同规则的理由一起
        assertTrue(findRequiresNew(
                "// 🔴 刻意不加 @Transactional(propagation = REQUIRES_NEW)、也不 try-catch\n"
                        + "fileUsageLogMapper.insert(usageLog);\n", "A.java").isEmpty(),
                "行注释里的字样不算违规");
        assertTrue(findRequiresNew(
                " * 一旦这里变成 {@code REQUIRES_NEW}，纪律 ① 就在最要紧的成功路径上失效了。\n",
                "A.java").isEmpty(), "Javadoc 里的字样不算违规");
        // 块注释的续行不以 * 开头 —— 「跳过以 // 或 * 开头的行」那种偷懒认法在这里会漏
        assertTrue(findRequiresNew(
                "/* 不许写成 propagation = Propagation.REQUIRES_NEW，\n"
                        + "   因为纪律 ① 要求同生共死 */\npublic Long x() { return 1L; }\n",
                "A.java").isEmpty(), "跨行块注释里的字样不算违规");
        // ⚠️ 字符串字面量里的字样<b>算</b>命中，这是取舍的结果、不是漏洞：
        //    stripComments 必须把字面量原样留着，否则下面那条 SQL 守卫就读不出 @Select 里的 SQL 了。
        //    代价是「计量 Service 的某段提示文案里正好写了 Propagation.REQUIRES_NEW」会被误报——
        //    这种文案不存在，为它再加一层「匹配时跳过字面量」的机制不值得
        assertEquals(1, findRequiresNew(
                "String hint = \"不要用 Propagation.REQUIRES_NEW\";\n", "A.java").size(),
                "字符串里的字样算命中，理由见上");
        // 🔴 而「字面量被原样保留」正是 SQL 守卫能工作的前提。
        //    谁要是把 stripComments「优化」成连字符串内容一起剔掉，那条守卫就会悄悄空转 ——
        //    所以这里连 SQL 的<b>文本</b>一起断言，只断言条数是看不出内容被吃掉的
        assertEquals(List.of("SELECT id FROM infra_file WHERE deleted = 0"),
                annotationSqls(stripComments(
                                "/* 注释里也可以写 @Select(\"x\") 这样的例子 */\n"
                                        + "@Select(\"SELECT id FROM infra_file WHERE deleted = 0\")\n"),
                        "Select"),
                "剔注释不许顺手把字符串内容也剔掉");
        // 行号要对得上：报错信息里的 文件:行号 要能直接点过去
        assertEquals("A.java:3", findRequiresNew(
                "package p;\n\n@Transactional(propagation = Propagation.REQUIRES_NEW)\n",
                "A.java").get(0), "注释被替成等长空白后，行号必须仍然准确");
    }

    @Test
    @DisplayName("🔴 手写 SQL 碰 infra_file 就必须自己写 deleted = 0——逻辑删除插件不管注解里的 SQL")
    void rawSqlOnInfraFileAlwaysFiltersLogicDelete() {
        List<String> offenders = new ArrayList<>();
        int scanned = 0;
        for (Path file : javaSources()) {
            // 与 REQUIRES_NEW 那条守卫共用同一个「先剔注释」的机制。
            // annotationSqls 里那个 isAtLineStart 只能挡掉 {@code * @Select(…)} 这种带星号的写法，
            // 挡不住 Javadoc 里 <pre> 块内顶格写的示例 SQL —— 那会被当成真查询扫进来，
            // 少写一个 deleted 就红。两条守卫用两套认法，等于留两个各自不同的盲点
            String text = stripComments(readText(file));
            for (String annotation : List.of("Select", "Update", "Delete")) {
                for (String sql : annotationSqls(text, annotation)) {
                    if (!INFRA_FILE_TABLE.matcher(sql).find()) {
                        continue;
                    }
                    scanned++;
                    if (!sql.contains("deleted")) {
                        offenders.add(relativize(file) + " @" + annotation + ": " + oneLine(sql));
                    }
                }
            }
        }
        // 🔴 域不能是空的：本类存在的理由就是 FileMapper 那 6 条聚合查询，
        //    一条都没扫到说明认法失效了（例如注解换了写法），此时的绿是假的
        assertTrue(scanned >= 6,
                "只扫到 " + scanned + " 条碰 infra_file 的手写 SQL，少于 FileMapper 现有的 6 条 —— "
                        + "annotationSqls 的认法失效了，这条守卫正在空转");
        assertTrue(offenders.isEmpty(), () -> "下面的手写 SQL 碰了 infra_file 却没过滤逻辑删除：\n  "
                + String.join("\n  ", offenders) + "\n"
                + "MyBatis-Plus 的逻辑删除只在它自己生成的语句里拼 AND deleted = 0，"
                + "@Select / @Update 注解里的 SQL 是原样发出去的。\n"
                + "少写这一个条件的后果是「已经删掉的文件继续算进客户的存储账单」——"
                + "字节早已从对象存储里删了，钱还在收，而且没有任何一处会报错。");
    }

    @Test
    @DisplayName("🔴 守卫 A1①：生产代码里一次都不许出现 setActualBytes——回填只能走那条带 WHERE 门的 @Update")
    void productionCodeNeverCallsTheBillingSetter() {
        List<String> offenders = findInMainSources(SET_ACTUAL_BYTES);
        assertTrue(offenders.isEmpty(), () -> "src/main 里出现了 setActualBytes：" + offenders + "\n"
                + "计费两列（actual_bytes / meter_kind）在生产代码里【只有一条】写入路径："
                + "FileUsageLogMapper#reconcileActualBytes 那条 @Update，它用 #{actualBytes} 传参、压根不经过 DO。\n"
                + "🔴 走 setter + updateById 看着只是「顺手把值补上」，实际丢的是那道门："
                + "@Update 的 WHERE 带 meter_kind='INTENT'，所以已经对过账的行改不动第二次；"
                + "updateById 没有这个条件，重跑一次对账就能把已出账月份的数改一遍 —— 而两次都返回成功。\n"
                + "确实要回填，调 FileUsageLogService#reconcileActualBytes；"
                + "要改口径，改那条 @Update 并同步改本守卫，不要新开一条路。");
    }

    @Test
    @DisplayName("🔴 守卫 A1②：全仓只有一条注解 SQL 碰计费两列，而它的 WHERE 必须带 meter_kind='INTENT'")
    void onlyOneSqlTouchesBillingColumnsAndItCarriesTheGate() {
        List<String> offenders = new ArrayList<>();
        List<String> sqls = new ArrayList<>();
        for (Path file : javaSources()) {
            String relative = relativize(file);
            String text = stripComments(readText(file));
            // 🔴 刻意不扫 @Select：读 meter_kind 是对账页与出账口径的正当需要，
            //    把它们一起收进白名单只会让这份白名单变成「提到过这两列的文件全集」，
            //    而下一个人再往里加一条 UPDATE 时，那条 UPDATE 会显得合群
            for (String annotation : List.of("Insert", "Update", "Delete")) {
                for (String sql : annotationSqls(text, annotation)) {
                    if (!BILLING_COLUMN.matcher(sql).find()) {
                        continue;
                    }
                    sqls.add(relative + " @" + annotation);
                    if (!relative.equals(FILE_USAGE_LOG_MAPPER_PATH)) {
                        offenders.add(relative + " @" + annotation + ": " + oneLine(sql));
                    } else if (!hasReconcileGate(sql)) {
                        offenders.add(relative + " @" + annotation + " 的 WHERE 里没有 meter_kind='INTENT': "
                                + oneLine(sql));
                    }
                }
            }
        }
        // 🔴 这里用【等号】而不是下限：本仓碰计费两列的注解 SQL 就该是那一条，
        //    多一条已经被上面的白名单判掉了，少一条（例如那条 @Update 被改写成 XML 或
        //    改成 LambdaUpdateWrapper）说明认法失效了 —— 此时的绿是假的，
        //    而「UPDATE 从注解挪到 XML」正是绕过本守卫最省事的一种改法
        assertEquals(List.of(FILE_USAGE_LOG_MAPPER_PATH + " @Update"), sqls,
                "碰 actual_bytes / meter_kind 的注解 SQL 应当恰好是 FileUsageLogMapper 那一条 @Update。"
                        + "扫到 0 条 = annotationSqls 的认法失效了（这条守卫正在空转）；"
                        + "那条 UPDATE 被挪进 XML 或用 LambdaUpdateWrapper 改写，也会让这里变成 0 条 —— "
                        + "两种都要回来同步改本守卫，不要让它静静地什么都不看");
        assertTrue(offenders.isEmpty(), () -> "碰计费两列的注解 SQL 不合规：\n  "
                + String.join("\n  ", offenders) + "\n"
                + "方案 §11.14.1 判据 2 要求「只追加表的 UPDATE 只能来自指定 Job，且这件事要能被机器验证」。\n"
                + "🔴 WHERE 里那一句 meter_kind='INTENT' 是【不可逆】的全部实现："
                + "对账把「签发了但日志里没有」的行 actual_bytes 清零（测试 #35 ③），"
                + "清过之后谁来都救不回来。少了这道门，重跑一次对账就能把已出账月份改一遍，"
                + "而每一次都返回成功、日志里一行异常都没有。");
    }

    @Test
    @DisplayName("🔴 守卫 A1③：计量 Mapper 不许被调继承来的 update / delete——绕过那条 @Update 就等于绕过 WHERE 门")
    void meteringMappersAreNeverCalledWithInheritedMutators() {
        List<String> offenders = new ArrayList<>();
        offenders.addAll(findInMainSources(FILE_USAGE_LOG_MUTATION));
        offenders.addAll(findInMainSources(ORPHAN_MUTATION));
        assertTrue(offenders.isEmpty(), () -> "src/main 里用继承来的方法改了计量表：" + offenders + "\n"
                + "BaseMapperX 从 MyBatis-Plus 继承来的 updateById / update / deleteById / delete "
                + "在技术上一直存在，只是这三张表的 Mapper 自己不声明它们 —— 拦住靠的是引用白名单加这一条。\n"
                + "🔴 计量流水：删一行 = 少收一笔钱，且事后【无法与「本来就没这笔」区分】"
                + "（infra_file_usage_log 连 deleted 列都没有，那是一条真 DELETE）。\n"
                + "🔴 孤儿日志：删一行 = 把「有人在用不是我们签发的 URL 访问桶」这条告警抹成没发生过，"
                + "而入侵痕迹不能由被入侵的那一方自己抹掉。处置告警的正确动作是查清楚 + 在对账页上标记已处置。\n"
                + "存储快照的 accumulateSample 是它自己声明的唯一 UPDATE 入口，走 Service 调它，不要改走 updateById。");
    }

    @Test
    @DisplayName("🔴 守卫 A2①：把文件字节读进后端堆的文件必须恰好在白名单里")
    void streamDoorIsWhitelisted() {
        assertCallSiteWhitelist("流式读字节（getFileContentStream / getContentStream）",
                STREAM_DOOR, STREAM_DOOR_ALLOWED);
    }

    @Test
    @DisplayName("🔴 守卫 A2②：拿到裸 FileClient 的文件必须恰好在白名单里")
    void clientDoorIsWhitelisted() {
        assertCallSiteWhitelist("裸存储客户端（getFileClient / getMasterFileClient）",
                CLIENT_DOOR, CLIENT_DOOR_ALLOWED);
    }

    @Test
    @DisplayName("自检：A1 / A2 的认法不空转——扫描域非空，六条正则该抓的抓得到、不该抓的放过")
    void billingAndDoorDetectorsAreNotVacuous() {
        // ① 扫描域：mainSources 为空时，上面三条 A1 禁令与两条 A2 白名单【全部】是假绿
        assertTrue(mainSources().size() >= MAIN_SOURCE_FILE_FLOOR,
                "只扫到 " + mainSources().size() + " 个 src/main 文件，少于现有的 "
                        + MAIN_SOURCE_FILE_FLOOR + " 个 —— mainSources 的认法失效了，五条守卫正在空转");

        // ② SET_ACTUAL_BYTES：正例、注释放过、相似名字放过
        assertEquals(List.of("A.java:1"), findInText(SET_ACTUAL_BYTES,
                "usageLog.setActualBytes(0L);\n", "A.java"), "真的调了 setter 必须认出来");
        assertTrue(findInText(SET_ACTUAL_BYTES,
                "// 🔴 别写 usageLog.setActualBytes(0)，它只能由对账 Job 回填\n", "A.java").isEmpty(),
                "注释里解释这条纪律不算违规——认成违规就会逼人把注释删掉");
        assertTrue(findInText(SET_ACTUAL_BYTES,
                "log.setActualBytesSum(1L);\nlog.setBytes(2L);\n", "A.java").isEmpty(),
                "更长或更短的方法名不算命中");

        // ③ RECONCILE_GATE：🔴 只在 WHERE 之后找。整句匹配的话，
        //    SET meter_kind='INTENT'（把已对账的行改回待对账，于是重跑一次就能再改一遍账）就能骗过去
        assertTrue(hasReconcileGate("UPDATE t SET actual_bytes = #{a}, meter_kind = 'RECONCILED' "
                + "WHERE id = #{id} AND meter_kind = 'INTENT'"), "本仓那条真 SQL 必须过关");
        assertTrue(!hasReconcileGate("UPDATE t SET actual_bytes = #{a}, meter_kind = 'RECONCILED' "
                + "WHERE id = #{id}"), "少了那道门的写法必须判不过——这正是守卫要抓的东西");
        assertTrue(!hasReconcileGate("UPDATE t SET meter_kind = 'INTENT' WHERE id = #{id}"),
                "把门写在 SET 里不算门");
        assertTrue(!hasReconcileGate("UPDATE t SET actual_bytes = #{a}"), "没有 WHERE 的整表更新不算门");
        assertTrue(BILLING_COLUMN.matcher("SET actual_bytes = 1").find()
                        && BILLING_COLUMN.matcher("SET meter_kind = 'X'").find(),
                "两列都要认出来");
        assertTrue(!BILLING_COLUMN.matcher("SET bytes = 1").find(),
                "bytes 是意图值、写入时就要有，不在本守卫的射程里");

        // ④ 两条 Mapper 变更禁令：认的是【字段名 + 方法名】，不是光秃秃的方法名
        assertEquals(List.of("A.java:1"), findInText(FILE_USAGE_LOG_MUTATION,
                "fileUsageLogMapper.updateById(log);\n", "A.java"), "updateById 必须认出来");
        // 🔴 这一条是【实测踩出来的】，不是凑数的反例：findInText 第一版按行切、逐行匹配，
        //    在这里返回空列表 —— 而正则里的 \s* 本来就吃换行，切断它的是外层那个 split。
        //    漏的方向是假绿：一行换行排版的 updateById 就能让 A1③ 什么都不看，
        //    而守卫【绿】着，没人会发现
        assertEquals(List.of("A.java:1"), findInText(FILE_USAGE_LOG_MUTATION,
                "fileUsageLogMapper\n        .delete(wrapper);\n", "A.java"),
                "换行与缩进也要认出来（本仓的链式调用常这么排版），行号要指到调用起点那一行");
        assertTrue(findInText(FILE_USAGE_LOG_MUTATION,
                "fileUsageLogMapper.insert(log);\n"
                        + "fileUsageLogMapper.selectListForReconcile(from, to);\n"
                        + "fileUsageLogMapper.reconcileActualBytes(1L, 0L, \"x\");\n", "A.java").isEmpty(),
                "insert / select / 那条唯一合法的 @Update 入口都不算违规");
        assertTrue(findInText(ORPHAN_MUTATION,
                "redisTemplate.delete(key);\nstringRedisTemplate.delete(k2);\n", "A.java").isEmpty(),
                "别的 Bean 上的同名方法不算违规——只认方法名的守卫会在健康代码上变红，"
                        + "而红得没道理的守卫会被下一个人直接删掉");
        assertEquals(List.of("A.java:1"), findInText(ORPHAN_MUTATION,
                "fileUsageOrphanMapper.deleteById(1L);\n", "A.java"), "孤儿表的 deleteById 必须认出来");

        // ⑤ A2 的两条门：认得出真调用，也认得出「只是声明」
        assertEquals(List.of("A.java:1"), findInText(STREAM_DOOR,
                "try (InputStream in = fileApi.getFileContentStream(1L, \"p\")) {}\n", "A.java"),
                "跨模块那一层的门必须认出来");
        assertEquals(List.of("A.java:1"), findInText(STREAM_DOOR,
                "return client.getContentStream(path);\n", "A.java"),
                "存储客户端那一层的门必须认出来");
        assertTrue(findInText(STREAM_DOOR, "byte[] b = client.getContent(path);\n", "A.java").isEmpty(),
                "getContent 刻意不收：这个名字在本仓被短信模板、站内信模板、话术、知识库段落等"
                        + "十几处无关的 DO 用着，按名字扫必然一片误报；而它在生产代码里唯一的可达路径是"
                        + " getContentStream 的 default 实现，守住流式那一层就等于守住了它");
        assertEquals(List.of("A.java:1"), findInText(CLIENT_DOOR,
                "FileClient c = fileConfigService.getMasterFileClient();\n", "A.java"), "主客户端必须认出来");
        assertTrue(findInText(CLIENT_DOOR, "FileClient c = getFileClientAsserted(id);\n", "A.java").isEmpty(),
                "更长的方法名不算命中");

        // ⑥ 白名单的认法：真调用要认出来、注释里的要放过、白名单之外的文件要进「多出来的」那一栏。
        //    这三件事一起构成 A2 的全部机制，认法失效时 A2 的两条测试会【绿】着什么都不看
        Pattern probe = Pattern.compile("\\bprobeDoor\\s*\\(");
        assertEquals(List.of("a/Foo.java"), callSiteFiles(probe, List.of(
                        new Source("a/Foo.java", "client.probeDoor(1);\n"),
                        new Source("b/Bar.java", "// 注释里提一句 probeDoor(2)\n"),
                        new Source("c/Baz.java", "client.probeDoorX(3);\n"))),
                "只有真调用算命中：注释里的放过（否则会逼人删注释），更长方法名的放过（否则恒红）");
    }

    // ========== 扫描 ==========

    /**
     * 断言「<b>在代码里</b>引用了某个类型的文件」恰好等于白名单
     *
     * <p>认法是<b>词边界匹配类型名</b>，覆盖 import、字段声明、局部变量转型、
     * 反射用的字符串字面量。不用「有没有 import」来认：同一个包下的类不需要 import，那样会漏。
     *
     * <p>🔴 匹配的是 {@link #stripComments} 之后的文本，也就是<b>注释里提一句不算引用</b>。
     * 这不是放松，是让白名单继续保持它唯一有用的含义 ——
     * 「能改这张表的<b>代码路径</b>全集」。本仓有 6 处纯注释提到
     * {@code FileUsageLogMapper}（其中 {@code FileAccessLogSource} 与
     * {@code FileUsageOrphanMapper} 的类注释里各有一处 {@code {@code …}}），
     * 把它们收进白名单等于宣称「这两个文件能写计量流水」，而它们连 Mapper 都拿不到；
     * 更糟的是<b>下一个想加引用的人会照抄这些条目</b>，白名单就此失去可信度。
     *
     * <p>⚠️ 反过来也不必担心「有人在注释里藏一段真代码」：那不会被编译，改不了任何一行账。
     */
    private static void assertReferenceWhitelist(String typeName, Set<String> allowed) {
        List<String> unexpected = new ArrayList<>();
        List<String> missing = new ArrayList<>(allowed);
        for (Path file : javaSources()) {
            String relative = relativize(file);
            if (allowed.contains(relative)) {
                missing.remove(relative);
            }
            if (mentionsInCode(readText(file), typeName) && !allowed.contains(relative)) {
                unexpected.add(relative);
            }
        }
        // 白名单里的文件如果不存在，说明它被改名或删掉了 —— 白名单悄悄失去看守对象，
        // 而下一个人会以为「有守卫」
        assertTrue(missing.isEmpty(), () -> typeName + " 的引用白名单里有文件已不存在：" + missing
                + "。请同步更新白名单，不要留着一条指向空气的条目");
        assertTrue(unexpected.isEmpty(), () -> typeName + " 被白名单之外的文件引用了：\n  "
                + String.join("\n  ", unexpected) + "\n"
                + "这张表是收费依据，多一处引用就多一条能改它的路。"
                + "要读要写都走对应的 Service（对账 Service 就是这么做的：它一次都没碰 Mapper）；"
                + "确实需要直接引用，把文件加进白名单，并在注释与提交信息里写清"
                + "为什么它可以碰这张表、以及它只读还是也写。");
    }

    /**
     * 断言「<b>在代码里</b>命中某条正则的 {@code src/main} 文件」恰好等于白名单
     *
     * <p>与 {@link #assertReferenceWhitelist} 一样是<b>双向</b>的：多出来的文件报出来，
     * 白名单里指向空气的条目也报出来。后者同样重要 —— 文件被改名或删掉之后，
     * 白名单还在「看守」一个不存在的路径，而下一个人会以为这里有守卫。
     *
     * <p>🔴 扫描域<b>只有 {@code src/main}</b>，这与引用白名单（主源码 + 测试源码都扫）刻意不同：
     * A2 管的是「生产环境里有哪些路会把文件字节读进后端堆」，而测试里读一次字节
     * 既不吃线上内存、也不构成一条用户可达的路。把测试一起收进来会让白名单变成
     * 「所有碰过 FileService 的测试类」，那份名单每加一个测试就要改一次，
     * 于是它会被当成噪音维护，连带真正的九条生产路径一起失去可信度。
     */
    private static void assertCallSiteWhitelist(String label, Pattern pattern, Set<String> allowed) {
        List<Source> sources = mainSources().stream()
                .map(file -> new Source(relativize(file), readText(file)))
                .toList();
        List<String> unexpected = callSiteFiles(pattern, sources).stream()
                .filter(path -> !allowed.contains(path))
                .toList();
        Set<String> existing = new HashSet<>();
        sources.forEach(source -> existing.add(source.path()));
        List<String> missing = allowed.stream().filter(path -> !existing.contains(path)).toList();
        assertTrue(missing.isEmpty(), () -> label + " 的白名单里有文件已不存在：" + missing
                + "。请同步更新白名单，不要留着一条指向空气的条目");
        assertTrue(unexpected.isEmpty(), () -> label + " 出现在白名单之外的生产文件里：\n  "
                + String.join("\n  ", unexpected) + "\n"
                + "方案 §11.14.1 判据 1 要求过堆（把文件字节读进后端内存）的路收得越窄越好："
                + "一条 200 MB 的下载过堆，并发几十路就能把堆吃穿，而它【不报错】——只是 Full GC 与超时。\n"
                + "下载请走 presign 直下（{@code FileService#presignGetUrl}，顺带落一行计量），"
                + "或走 FileController 那条带 biz_type 白名单与单次上限的中转路由；"
                + "上传请走 {@code FileApi#uploadFile}。\n"
                + "确实非过堆不可（服务端要读内容才能干活，例如抽正文、解析 docx），"
                + "把文件加进白名单并在注释与提交信息里写清理由、以及是否用了 try-with-resources。");
    }

    /** 哪些文件（剔掉注释之后）命中了这条正则，按扫描顺序返回 */
    private static List<String> callSiteFiles(Pattern pattern, List<Source> sources) {
        List<String> hits = new ArrayList<>();
        for (Source source : sources) {
            if (pattern.matcher(stripComments(source.text())).find()) {
                hits.add(source.path());
            }
        }
        return hits;
    }

    /** 一份待扫的源码：仓库相对路径 + 原文。抽出来是为了让认法能脱离文件系统做自检 */
    private record Source(String path, String text) {
    }

    /** {@code src/main} 下的 .java —— 守卫 A1 / A2 的扫描域 */
    private static List<Path> mainSources() {
        return javaSources().stream().filter(file -> hasSegment(file, "main")).toList();
    }

    /** 在 {@code src/main} 里找命中某条正则的行，返回 {@code 文件:行号} */
    private static List<String> findInMainSources(Pattern pattern) {
        List<String> hits = new ArrayList<>();
        for (Path file : mainSources()) {
            hits.addAll(findInText(pattern, readText(file), relativize(file)));
        }
        return hits;
    }

    /**
     * 在一段源码里找命中某条正则的位置（先剔注释），返回 {@code 文件:行号}
     *
     * <p>🔴 按<b>整段文本</b>匹配、不按行匹配：链式调用常换行排版
     * （{@code fileUsageLogMapper\n.delete(wrapper);}），而正则里的 {@code \s*} 本来就吃换行。
     * 按行切一切就把它切断了 —— 漏的方向是<b>假绿</b>，正是本类最要防的那种失效。
     * （{@link #findRequiresNew} 是<b>刻意</b>按行的，它要跳过 import 行，那是另一件事。）
     *
     * <p>行号由匹配起点之前的换行数算出。{@link #stripComments} 把注释替成<b>等长</b>空白，
     * 所以剔过注释的文本与原文逐字符对齐，算出来的行号能直接点过去。
     */
    private static List<String> findInText(Pattern pattern, String text, String relative) {
        List<String> hits = new ArrayList<>();
        String stripped = stripComments(text);
        Matcher matcher = pattern.matcher(stripped);
        while (matcher.find()) {
            int line = 1;
            for (int i = 0; i < matcher.start(); i++) {
                if (stripped.charAt(i) == '\n') {
                    line++;
                }
            }
            hits.add(relative + ":" + line);
        }
        return hits;
    }

    /**
     * 一条 SQL 的 {@code WHERE} <b>之后</b>有没有那道不可逆门
     *
     * <p>🔴 只看 {@code WHERE} 之后：整句匹配的话，{@code SET meter_kind = 'INTENT'}
     * 就能把守卫骗过去，而那恰恰是最危险的一种写法 ——
     * 把已对账的行改回待对账，于是重跑一次就能再改一遍账。
     *
     * <p>⚠️ 用 {@code indexOf} 找<b>第一个</b> {@code WHERE}，不解析子查询。
     * 这条 SQL 现在只有一个 {@code WHERE}、也没有子查询；真哪天写成
     * {@code … WHERE id IN (SELECT …)} 这种形状，本守卫会退化成「整句里有没有那道门」——
     * 那仍然是<b>更严</b>的方向（门必须在场），不会放过一条没门的 UPDATE。
     */
    private static boolean hasReconcileGate(String sql) {
        int where = sql.toUpperCase().indexOf("WHERE");
        return where >= 0 && RECONCILE_GATE.matcher(sql.substring(where)).find();
    }

    /**
     * 代码里（剔掉注释之后）有没有出现这个词
     *
     * <p>🔴 词边界是必须的：{@code FileUsageLogMapper} 不能把假想中的
     * {@code FileUsageLogMapperX} 一起认下来，否则白名单会因为一个无关类名而变红。
     */
    private static boolean mentionsInCode(String text, String typeName) {
        return Pattern.compile("\\b" + Pattern.quote(typeName) + "\\b")
                .matcher(stripComments(text)).find();
    }

    @Test
    @DisplayName("自检：引用的认法不空转——真引用要认出来，注释里提一句要放过")
    void referenceDetectorIsNotVacuous() {
        // 正例：import、@Resource 字段、局部变量转型、方法参数类型。
        // 认不出任何一种 = 白名单形同不存在，而它会是【绿】的
        assertTrue(mentionsInCode(
                "package p;\nimport cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageLogMapper;\n",
                "FileUsageLogMapper"), "import 必须认出来");
        assertTrue(mentionsInCode(
                "@Resource\nprivate FileUsageLogMapper fileUsageLogMapper;\n",
                "FileUsageLogMapper"), "字段声明必须认出来（同包下不需要 import，只认 import 就会漏）");
        assertTrue(mentionsInCode(
                "public void f(FileUsageLogMapper mapper) { mapper.deleteById(1L); }\n",
                "FileUsageLogMapper"), "参数类型必须认出来");
        // 🔴 字符串字面量算命中，而且【字面量里的 // 不是行注释的开始】。
        //    谁要是把 stripComments 里那句 copyLiteral「优化」掉，"https://…" 之后的半行
        //    会被当成行注释整段剔掉，一个真引用就此消失 —— 而守卫只会【变绿】，没人会发现。
        //    （字面量必须原样留着还有第二个理由：下面那条 SQL 守卫要从 @Select 的字面量里读 SQL）
        assertTrue(mentionsInCode(
                "String doc = \"https://x/infra/FileUsageLogMapper\";\n",
                "FileUsageLogMapper"), "字面量里的类名算命中，且字面量里的 // 不把它截掉");
        // 反例：注释里提一句。这两种写法在本仓真实存在（{@code …} 与 {@link …}），
        // 认成引用就会逼人把【解释纪律的注释】删掉，或者往白名单里塞一堆碰不到表的文件
        assertTrue(!mentionsInCode(
                "/** 它走的是 {@code FileUsageLogMapper#reconcileActualBytes}，见 {@link FileUsageLogMapper} */\n"
                        + "public class A {}\n",
                "FileUsageLogMapper"), "Javadoc 里的 {@code} / {@link} 不算引用");
        assertTrue(!mentionsInCode(
                "// 🔴 别直接注入 FileUsageLogMapper，走 FileUsageLogService\npublic class A {}\n",
                "FileUsageLogMapper"), "行注释里的类名不算引用");
        assertTrue(!mentionsInCode(
                "/* 块注释的续行不以星号开头，\n   这里也提到了 FileUsageLogMapper */\npublic class A {}\n",
                "FileUsageLogMapper"), "跨行块注释里的类名不算引用（「跳过以 // 或 * 开头的行」那种认法在这里会漏）");
        // 词边界：相似类名不算。认成引用就会因为一个无关类让白名单变红，
        // 而红得没道理的守卫会被下一个人直接删掉
        assertTrue(!mentionsInCode(
                "private FileUsageLogMapperX other;\nprivate FileUsageOrphanMapper orphan;\n",
                "FileUsageLogMapper"), "更长的类名不算引用，别的 Mapper 也不算");
        // 🔴 剔注释之后【本类自己】仍然命中，靠的是 assertReferenceWhitelist 那一句里的字面量 ——
        //    也就是说这份自检顺带证明了「白名单里那个指向本文件的条目不是多余的」
        assertTrue(mentionsInCode("assertReferenceWhitelist(\"FileUsageLogMapper\", X);\n",
                "FileUsageLogMapper"), "本文件靠字符串字面量命中，所以它必须留在白名单里");
    }

    /**
     * 取出所有 {@code @Select(...)} / {@code @Update(...)} / {@code @Delete(...)} 里的 SQL 文本
     *
     * <p>要处理三件麻烦事：① SQL 常写成多行字符串相加（{@code "SELECT ... " + "FROM ..."}），
     * 所以得把括号内的所有字面量拼起来；② 括号可能出现在字面量里（{@code COUNT(*)}），
     * 所以要区分「在字符串内」与「在字符串外」；③ Javadoc 里可能提到 {@code @Select}，
     * 所以只认<b>行首</b>（前面只有空白）的那个 {@code @}。
     */
    private static List<String> annotationSqls(String text, String annotation) {
        List<String> result = new ArrayList<>();
        String marker = "@" + annotation + "(";
        int from = 0;
        while (true) {
            int start = text.indexOf(marker, from);
            if (start < 0) {
                return result;
            }
            from = start + marker.length();
            if (!isAtLineStart(text, start)) {
                continue;
            }
            int depth = 1;
            boolean inString = false;
            StringBuilder sql = new StringBuilder();
            int i = from;
            for (; i < text.length() && depth > 0; i++) {
                char c = text.charAt(i);
                if (inString) {
                    if (c == '\\') {
                        i++;
                    } else if (c == '"') {
                        inString = false;
                    } else {
                        sql.append(c);
                    }
                } else if (c == '"') {
                    inString = true;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                }
            }
            from = i;
            result.add(sql.toString());
        }
    }

    /** {@code @} 之前（同一行内）是否只有空白 */
    private static boolean isAtLineStart(String text, int at) {
        for (int i = at - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '\n') {
                return true;
            }
            if (!Character.isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }

    private static String oneLine(String sql) {
        String trimmed = sql.replaceAll("\\s+", " ").trim();
        return trimmed.length() <= 160 ? trimmed : trimmed.substring(0, 160) + "…";
    }

    /**
     * 找出源码里<b>真的</b>把传播级别写成 {@code REQUIRES_NEW} 的行，返回 {@code 文件:行号}
     *
     * <p>先把注释剔掉再匹配，见 {@link #stripComments}。
     */
    private static List<String> findRequiresNew(String text, String relative) {
        List<String> hits = new ArrayList<>();
        String[] lines = stripComments(text).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            // ⚠️ import 行不算：静态导入 {@code Propagation.REQUIRES_NEW} 本身不改传播级别，
            //    真用了它的那一行会被下面的匹配抓到。把 import 也算进来的话，
            //    报错信息会指向一行 import，读的人还得自己去找到底用在哪
            if (line.trim().startsWith("import ")) {
                continue;
            }
            if (REQUIRES_NEW_USAGE.matcher(line).find()) {
                hits.add(relative + ":" + (i + 1));
            }
        }
        return hits;
    }

    /**
     * 把注释替换成<b>等长</b>的空白，字符串与字符字面量原样留下
     *
     * <p>🔴 为什么不用「跳过以 {@code //} 或 {@code *} 开头的行」那种偷懒认法：
     * 它在<b>块注释的续行不以 {@code *} 开头</b>时会漏，而本仓的长注释里这种写法很常见。
     * 漏的后果不是「守卫变松」，是「守卫变吵」——注释里写了一句
     * {@code Propagation.REQUIRES_NEW} 就红，而红得没道理的守卫会被下一个人直接删掉注释了事。
     *
     * <p>🔴 替成等长空白而不是删掉，是为了<b>行号与列号都仍然对得上</b>：
     * 报错信息里的 {@code 文件:行号} 要能直接点过去。换行原样保留，其余一律替成空格。
     */
    private static String stripComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            boolean slash = c == '/' && i + 1 < text.length();
            if (slash && text.charAt(i + 1) == '/') {
                // 行注释：替到行尾，换行本身留着
                while (i < text.length() && text.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (slash && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                // 没闭合就一路吃到文件尾：源码本身已经坏了，这里不必替它操心
                end = end < 0 ? text.length() : end + 2;
                for (; i < end; i++) {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                }
            } else if (c == '"' || c == '\'') {
                i = copyLiteral(out, text, i);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /**
     * 原样抄一个字符串 / 字符字面量（含两端引号），返回抄完之后的位置
     *
     * <p>🔴 必须整段跳过：{@code "http://x"} 里的 {@code //} 不是行注释的开始，
     * {@code '/'} 里的引号也不是字面量的开始。不跳的话，一个 URL 就能把它后面
     * 半份文件全当成注释剔掉 —— 而剔掉之后守卫只会<b>变绿</b>，没人会发现。
     */
    private static int copyLiteral(StringBuilder out, String text, int from) {
        char quote = text.charAt(from);
        // 文本块 """ … """：里面什么都是内容，只有 """ 能结束它
        if (quote == '"' && text.startsWith("\"\"\"", from)) {
            int end = text.indexOf("\"\"\"", from + 3);
            end = end < 0 ? text.length() : end + 3;
            out.append(text, from, end);
            return end;
        }
        out.append(quote);
        int i = from + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            out.append(c);
            i++;
            if (c == '\\') {
                // 转义：连下一个字符一起抄，别把 \" 当成字面量结束
                if (i < text.length()) {
                    out.append(text.charAt(i));
                    i++;
                }
            } else if (c == quote || c == '\n') {
                // 普通字面量不跨行；真跨行说明源码本身有问题，就地收手
                break;
            }
        }
        return i;
    }

    /** 全仓所有 {@code src/main/java} 与 {@code src/test/java} 下的 .java（排除 target） */
    private static List<Path> javaSources() {
        Path root = repoRoot();
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .filter(p -> !hasSegment(p, "target"))
                    .filter(p -> hasSegment(p, "java") && (hasSegment(p, "main") || hasSegment(p, "test")))
                    .forEach(files::add);
        } catch (IOException e) {
            fail("扫不动仓库根 " + root.toAbsolutePath() + "：" + e
                    + "。扫失败必须大声报错 —— 静默返回空列表会让上面几条禁令假绿");
        }
        return files;
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不出 " + file.toAbsolutePath() + "：" + e
                    + "。读失败必须大声报错，不能静默跳过 —— 跳过就等于那个文件从此无人看守");
        }
    }

    private static boolean hasSegment(Path path, String segment) {
        for (Path part : path) {
            if (part.toString().equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static String relativize(Path file) {
        return repoRoot().relativize(file.toAbsolutePath()).toString().replace('\\', '/');
    }

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 找不到就 {@code fail}，绝不退化成「只扫本模块」——
     * 上面两条白名单要看守的是<b>全仓</b>的引用面，缩小到本模块就等于允许别的模块随便注入。
     */
    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParent()) {
            if (!Files.isRegularFile(dir.resolve("pom.xml"))) {
                continue;
            }
            try (Stream<Path> children = Files.list(dir)) {
                long modules = children.filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("enlev-module-"))
                        .count();
                if (modules >= 5) {
                    return dir;
                }
            } catch (IOException ignored) {
                // 这一层读不动就继续向上，最终由下面的 fail 兜住
            }
        }
        return fail("从 " + Paths.get("").toAbsolutePath() + " 向上 8 层都没找到仓库根"
                + "（认法：有 pom.xml 且直接子目录里 ≥5 个 enlev-module-*）");
    }

}
