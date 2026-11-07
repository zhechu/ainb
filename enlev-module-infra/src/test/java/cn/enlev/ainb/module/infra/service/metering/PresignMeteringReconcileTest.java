package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApiImpl;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileConfigDO;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageLogMapper;
import cn.enlev.ainb.module.infra.dal.redis.file.FileRelayTokenRedisDAO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.framework.file.core.client.s3.S3FileClient;
import cn.enlev.ainb.module.infra.framework.file.core.client.s3.S3FileClientConfig;
import cn.enlev.ainb.module.infra.framework.file.core.enums.FileStorageEnum;
import cn.enlev.ainb.module.infra.service.file.FileConfigService;
import cn.enlev.ainb.module.infra.service.file.FileServiceImpl;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 测试 #35 {@code PresignMeteringReconcileIT}（方案 §15.3）—— 归属 I6
 *
 * <h3>🔴 这一类测的是「链路」，不是「零件」</h3>
 * 签发那一侧（{@code FileServiceImpl}）与对账那一侧（{@code FileUsageReconcileServiceImpl}）
 * 各自都有很密的测试，但它们各自都<b>把对方 stub 掉了</b>：
 * {@code FileServiceImplTest} mock 掉 {@code FileUsageApi}，
 * {@code FileUsageReconcileServiceImplTest} mock 掉 {@code FileAccessLogSource} 且
 * 意图行是直接用 Mapper 插的。于是「签发时铸的那个号，到底能不能被对账认回来」
 * 这句话<b>在本类之前没有任何测试能证明</b> —— 而它一旦对不上，表现是
 * {@code actual_bytes} 永远 NULL、账单永远标「暂估」、判据 5 的完成率恒为 0，
 * 全程 200 无异常。
 *
 * <p>所以这里四个 Service 全是真的、Mapper 全是真的、H2 是真的，
 * 连访问日志都是<b>真写到磁盘再被真的 {@link LocalDirFileAccessLogSource} 读回来</b>的。
 * 唯一 mock 的是 {@link FileConfigService}（它背后是数据库里的存储配置，
 * 而本类要的是「一个能离线签名的 S3 客户端」，不是一份配置数据）。
 *
 * <h3>🔴 本类同时是 §11.14.1 判据 4 唯一的落地处</h3>
 * 判据 4 要求 {@code presign_id}「必须出现在 URL query 里<b>且与落库值相等</b>」。
 * {@code S3FileClientTest} 那两条只断言了「URL 里含这串字符」（{@code contains}），
 * 前半句；后半句「与落库值相等」需要一次真的签发 + 一次真的入库，只能在这里做。
 *
 * <p>⚠️ {@link #extractPresignIdFromUrl} 因此不只是测试工具：它是
 * <b>「部署侧那个日志规范化脚本必须实现的提取规则」的可执行副本</b>。
 * {@link FileAccessLogSource} 的接口注释把「厂商原始日志 → JSONL」整步交给了部署脚本，
 * 而本仓<b>没有</b>那个脚本（实测全仓 grep {@code access.jsonl} / {@code access-log-dir}
 * 在 md / sh / py / yaml 里 0 命中）。也就是说这条规则今天只活在两处：
 * {@code S3FileClient} 写入的那一端，和这里的读回来的一端。
 * 🔴 谁要写那个脚本，照这个方法抄；改了这个方法，就等于改了契约。
 *
 * <h3>⚠️ #35 六条要求里，本类只覆盖 ①②③ 与判据 4；另外三条的归属写在下面</h3>
 * <ul>
 *   <li><b>④「同一个 presign_id 第二次使用被拒」</b>：🔴 <b>刻意偏离方案的字面写法</b>。
 *       签名 URL 是无状态的，服务端<b>无法吊销</b>；能拒的只有对象存储自己（TTL 到期后 403）。
 *       所以「一次一签」在本仓的落地是「每次签发都铸一个新号」（见
 *       {@link #signingTheSameFileThreeTimesLeavesThreeIntentRows}），
 *       而 TTL 内被重复使用只能<b>数出来并 WARN</b>、字节照实累加 ——
 *       那一条已由 {@code FileUsageReconcileServiceImplTest#repeatedHitsOnOnePresignIdAreSummed}
 *       钉住，这里不重复。</li>
 *   <li><b>⑤「除该 Job 外任何代码写 actual_bytes → 守卫变红」</b>：是
 *       {@code MeteringAppendOnlyGuardTest} 的守卫 A1（三条断言），不是本类的用例。</li>
 *   <li><b>⑥「出账口径：已对账按 actual_bytes、未对账按 bytes 暂估并标注」</b>：
 *       依赖对账页的聚合查询，而 {@code FileUsageLogMapper} 里<b>刻意还没有</b>那批查询
 *       （它的类注释写了理由：先造一批没人调的方法只会得到「口径猜错了、再改一遍」）。
 *       🔴 归 I6-d 的计量对账页一起做。</li>
 * </ul>
 *
 * <h3>变异验证</h3>
 * 一次跑绿的链路测试最可能是假绿，所以把 {@code S3FileClient#presignIdCacheControl}
 * 改成只返回 {@code "private"}（即私有桶不再携带号）后重跑：实测
 * {@code Tests run: 6, Failures: 3, Errors: 1} —— 红的正是依赖私有桶载体的那四条
 * （判据 4 私有桶、提取器自检、全链路 ②③、拿不到日志），
 * 而 ①「签发三次三行」与公开桶那两条照绿（它们不经过那个载体）。
 * 说明这一类真的在<b>读签名 URL</b>，不是把同一个变量分别塞给两端再断言相等。
 *
 * @author 走进新时代
 */
@DisplayName("测试 #35 PresignMeteringReconcile：签发 → 签名 URL → 访问日志 → 对账回填 的真链路")
@Import({FileServiceImpl.class, FileUsageApiImpl.class, FileUsageLogServiceImpl.class,
        FileUsageReconcileServiceImpl.class, PresignMeteringReconcileTest.LogSourceConfig.class})
public class PresignMeteringReconcileTest extends BaseDbUnitTest {

    /**
     * 规范化后的访问日志目录
     *
     * <p>🔴 必须是一个<b>编译期就能算出来的固定路径</b>，不能在 {@code @BeforeEach} 里现造：
     * {@code SpringExtension} 在 {@code beforeAll} 阶段就把 ApplicationContext 装好了，
     * 那早于任何用户 {@code @BeforeAll} / {@code @BeforeEach}，
     * 所以 {@link LogSourceConfig} 那个 Bean 方法<b>读不到</b>测试方法里创建的目录。
     * 好在 {@link LocalDirFileAccessLogSource} 是在 {@code pull()} 时才 {@code Paths.get(dir)}，
     * 构造期目录不存在也没关系 —— 这恰好也是它在生产里的行为（漏配目录 = 拿不到日志）。
     */
    private static final Path LOG_DIR =
            Paths.get(System.getProperty("java.io.tmpdir"), "presign-metering-reconcile-test");

    /** 与 {@code FileMeteringProperties#accessLogFilePattern} 的默认值保持一致 */
    private static final String LOG_FILE_PATTERN = "{day}-access.jsonl";

    private static final Long CONFIG_ID = 1L;
    private static final Long TENANT_A = 811L;

    /** 私有桶的 domain，同时也就是 {@code infra_file.url} 的前缀 */
    private static final String PRIVATE_DOMAIN = "http://127.0.0.1:9000/enlev";
    /** 公开桶的 domain */
    private static final String PUBLIC_DOMAIN = "https://static.enlev.cn";

    @Resource
    private FileServiceImpl fileService;

    @Resource
    private FileUsageLogService fileUsageLogService;

    @Resource
    private FileUsageReconcileServiceImpl reconcileService;

    @Resource
    private FileUsageLogMapper fileUsageLogMapper;

    @Resource
    private FileMapper fileMapper;

    /**
     * 唯一被 mock 的协作者
     *
     * <p>🔴 两个方法都必须桩上：{@code getMasterFileClient()} 供签发用，
     * {@code getFileConfig(configId)} 供 {@link FileUsageApiImpl} 解析 {@code storage_kind} 用 ——
     * 后者返回 null 时它是<b>抛</b>（{@code IllegalArgumentException}），不是兜默认值，
     * 理由写在它那侧的注释里（落一个猜的介质会让这笔流量永久标「暂估」且无人知道为什么）
     */
    @MockitoBean
    private FileConfigService fileConfigService;

    /**
     * 🔴 必须 mock 掉：签发链路会经 {@code FileUsageLogServiceImpl#fillDefaults} 取单价快照，
     * 而它的实现要读 {@code infra_resource_quota}，那张表<b>不在</b> H2 的
     * {@code create_tables.sql} 里。不 mock 的后果是 ApplicationContext 起不来，
     * 六条用例全红 —— 而本类验的是「签发 → 签名 URL → 访问日志 → 对账回填」这条链路，
     * 与配额无关。取单价那一支由 {@code MeteringPriceResolverTest} 单独钉
     */
    @MockitoBean
    private MeteringPriceResolver meteringPriceResolver;

    /**
     * 🔴 必须 mock 掉，理由与上面两条同源而<b>更不直观</b>：本类一条用例都不碰中转令牌
     * （签发走的是真 {@link S3FileClient}，压根不会回落到 {@code relayFallback}），
     * 而 {@code @Resource} 是<b>类级别</b>的注入 —— 上下文里缺这个 Bean，
     * 整个测试类在<b>建实例那一刻</b>就失败，六条用例一个都跑不起来，
     * 报错是 {@code BeanCreationException}（一句和对账毫无关系的话）。
     *
     * <p>🔴 给 {@code FileServiceImpl} 加字段时，它有<b>四个</b>独立上下文要一起补：
     * {@code FileServiceImplTest} / {@code FileServiceImplRetentionTest} /
     * {@code DirectDownloadWhitelistTest} / 本类。
     * 一律先 {@code grep -rl "@Import({.*FileServiceImpl.class"} 找齐，别靠跑一遍去发现
     */
    @MockitoBean
    private FileRelayTokenRedisDAO fileRelayTokenRedisDAO;

    /**
     * 真的 {@link LocalDirFileAccessLogSource}
     *
     * <p>🔴 刻意不 mock：本类要证的正是「文件名的拼法」与「JSONL 的键名」这两处契约
     * 在写与读两端对得上。mock 掉它，{@code {day}} 的替换、{@code bytes_sent} 的取值、
     * 「文件不存在 = 拿不到」这三件事就全部退化成断言我自己 stub 的返回值
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class LogSourceConfig {

        @Bean
        FileAccessLogSource fileAccessLogSource() {
            // 第三个参数 false = 「空文件不算安静的一天」，与生产默认一致
            return new LocalDirFileAccessLogSource(LOG_DIR.toString(), LOG_FILE_PATTERN, false);
        }

    }

    @BeforeEach
    void cleanLogDir() throws IOException {
        Files.createDirectories(LOG_DIR);
        // 🔴 必须逐个测试清一遍：@Sql 的 clean.sql 只清数据库，不清磁盘，
        //    而所有用例写的都是同一个文件名（当天），上一个测试留下的那份
        //    会让「日志里没有这一号」变成「日志里有」—— 那是一条假绿
        try (Stream<Path> files = Files.list(LOG_DIR)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".jsonl")).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }

    @AfterAll
    static void removeLogDir() throws IOException {
        if (!Files.exists(LOG_DIR)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(LOG_DIR)) {
            for (Path path : walk.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    // ==================== 造数据 ====================

    /** 一个能<b>离线</b>签名的私有桶客户端（SigV4 是纯本地计算，不发网络请求） */
    private static S3FileClient privateBucketClient() {
        S3FileClientConfig config = new S3FileClientConfig();
        config.setAccessKey("admin");
        config.setAccessSecret("password");
        config.setBucket("enlev");
        config.setDomain(PRIVATE_DOMAIN);
        config.setEndpoint("http://127.0.0.1:9000");
        config.setEnablePathStyleAccess(true);
        config.setEnablePublicAccess(false);
        S3FileClient client = new S3FileClient(0L, config);
        client.init();
        return client;
    }

    /** 公开桶客户端：URL 没有签名，presign_id 直接挂明文 query 参数 */
    private static S3FileClient publicBucketClient() {
        S3FileClientConfig config = new S3FileClientConfig();
        config.setDomain(PUBLIC_DOMAIN);
        config.setEnablePublicAccess(true);
        return new S3FileClient(0L, config);
    }

    private void givenMasterClient(S3FileClient client) {
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        FileConfigDO fileConfig = new FileConfigDO();
        fileConfig.setId(CONFIG_ID);
        fileConfig.setStorage(FileStorageEnum.S3.getStorage());
        when(fileConfigService.getFileConfig(CONFIG_ID)).thenReturn(fileConfig);
    }

    /**
     * 插一行 {@code infra_file}
     *
     * @param path 对象键，同时用于拼 url 与写日志里的 object_key
     * @param size 声明大小 —— 它就是签发时落进 {@code bytes} 的<b>意图值</b>
     */
    private FileDO insertFile(String domain, String path, long size) {
        FileDO file = new FileDO();
        file.setConfigId(CONFIG_ID);
        file.setName(path.substring(path.lastIndexOf('/') + 1));
        file.setPath(path);
        // 🔴 url 必须是 domain + "/" + path 且不带你自己的 query：
        //    FileServiceImpl 签发前要用 removeUrlQuery 之后的值反查这一行，
        //    查不到的表现是「不比对租户、直接放行、且不计量」（外部地址那一支）
        file.setUrl(domain + "/" + path);
        file.setType("application/pdf");
        file.setSize(size);
        file.setBizType(FileBizTypeEnum.QLZG_REPORT.getBizType());
        // 🔴 tenant_id 必填：两个来源都为空时 recordPresignIntent 会 WARN 后跳过，
        //    于是链路断在「一行都没落」上，而对账那边看着一切正常
        file.setTenantId(TENANT_A);
        fileMapper.insert(file);
        return file;
    }

    private FilePresignedGetRespDTO presign(String url) {
        return fileService.presignGetUrl(url, 300,
                FileUsagePresignContext.of(FileUsageActionEnum.DOWNLOAD, 9001L));
    }

    /**
     * 写一份当天的规范化访问日志
     *
     * <p>🔴 手写 JSON 字符串、不用 {@code JsonUtils}：这一份要长得与
     * <b>部署脚本产出的那个文件</b>一模一样，用序列化器写出来的东西
     * 证明不了「脚本该按这个格式产出」
     */
    private void writeLog(LocalDate day, List<String> lines) throws IOException {
        Path file = LOG_DIR.resolve(LOG_FILE_PATTERN.replace("{day}", day.toString()));
        Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
    }

    private static String logLine(String presignId, String objectKey, long bytesSent, int httpStatus) {
        return "{\"presign_id\":\"" + presignId + "\",\"object_key\":\"" + objectKey
                + "\",\"bytes_sent\":" + bytesSent + ",\"http_status\":" + httpStatus
                + ",\"request_time\":\"2026-11-04 14:03:11\"}";
    }

    private List<FileUsageLogDO> rowsOf(List<String> presignIds) {
        return fileUsageLogMapper.selectListByPresignIds(presignIds);
    }

    private FileUsageLogDO rowOf(String presignId) {
        List<FileUsageLogDO> rows = rowsOf(List.of(presignId));
        assertEquals(1, rows.size(), "presign_id(" + presignId + ") 应该恰好对应一行流水");
        return rows.get(0);
    }

    // ==================== ① 签发 N 次 → N 行 INTENT ====================

    @Test
    @DisplayName("① 同一个文件签发三次 → 三行 INTENT、三个互不相同的号（一次一签）")
    void signingTheSameFileThreeTimesLeavesThreeIntentRows() {
        givenMasterClient(privateBucketClient());
        FileDO file = insertFile(PRIVATE_DOMAIN, "qlzg/report/20261104/r1.pdf", 5_000_000L);

        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            ids.add(presign(file.getUrl()).getPresignId());
        }

        assertEquals(3, new HashSet<>(ids).size(), "三个号必须互不相同：" + ids);
        List<FileUsageLogDO> rows = rowsOf(ids);
        assertEquals(3, rows.size(), "签发三次 = 三行流水，不去重、不复用");
        Set<Long> fileIds = new HashSet<>();
        for (FileUsageLogDO row : rows) {
            fileIds.add(row.getFileId());
            assertEquals(FileUsageMeterKindEnum.INTENT.getMeterKind(), row.getMeterKind());
            assertNull(row.getActualBytes(), "刚签发的行还没有实测值");
            // 意图值一律取库里那一行的声明大小，一个字节都不从请求里取
            assertEquals(5_000_000L, row.getBytes());
            assertEquals(FileStorageEnum.S3.getStorage(), row.getStorageKind());
            assertEquals(TENANT_A, row.getTenantId());
            assertEquals(FileUsageActionEnum.DOWNLOAD.getAction(), row.getAction());
        }
        assertEquals(Set.of(file.getId()), fileIds, "三行都归到同一个文件");
    }

    // ==================== 判据 4：号既在 URL 里，又与落库值相等 ====================

    @Test
    @DisplayName("🔴 判据 4（私有桶）：presign_id 参与签名地出现在 query 里，且与落库值逐字相等")
    void privateBucketUrlCarriesTheSameIdThatLandsInTheRow() {
        givenMasterClient(privateBucketClient());
        FileDO file = insertFile(PRIVATE_DOMAIN, "qlzg/report/20261104/r1.pdf", 5_000_000L);

        FilePresignedGetRespDTO resp = presign(file.getUrl());

        String fromUrl = extractPresignIdFromUrl(resp.getUrl());
        assertEquals(resp.getPresignId(), fromUrl, "URL 里提取出来的号必须与返回给调用方的号相等：" + resp.getUrl());
        assertEquals(resp.getPresignId(), rowOf(fromUrl).getPresignId(), "且与落库值相等");
        // 私有桶的载体是 response-cache-control（参与 SigV4），不是明文 presign_id 参数
        assertTrue(resp.getUrl().contains("response-cache-control="), resp.getUrl());
        assertTrue(resp.getUrl().contains("X-Amz-Signature="), resp.getUrl());
    }

    @Test
    @DisplayName("🔴 判据 4（公开桶）：presign_id 是明文 query 参数，同一个提取器认得出来")
    void publicBucketUrlCarriesTheSameIdThatLandsInTheRow() {
        givenMasterClient(publicBucketClient());
        FileDO file = insertFile(PUBLIC_DOMAIN, "qlzg/report/20261104/pub.pdf", 800_000L);

        FilePresignedGetRespDTO resp = presign(file.getUrl());

        String fromUrl = extractPresignIdFromUrl(resp.getUrl());
        assertEquals(resp.getPresignId(), fromUrl, resp.getUrl());
        assertEquals(resp.getPresignId(), rowOf(fromUrl).getPresignId());
        assertTrue(resp.getUrl().contains(S3FileClient.PRESIGN_ID_QUERY_KEY + "="), resp.getUrl());
        assertEquals(PUBLIC_DOMAIN + "/qlzg/report/20261104/pub.pdf?"
                + S3FileClient.PRESIGN_ID_QUERY_KEY + "=" + resp.getPresignId(), resp.getUrl());
    }

    /**
     * 提取器的<b>非空自检</b>
     *
     * <p>🔴 没有这一条，上面两条判据 4 的用例可能是假绿：一个「返回 query 里第一个参数值」
     * 或者「返回整段 query」的提取器同样能让 {@code assertEquals(resp.getPresignId(), fromUrl)}
     * 在公开桶那一支通过。这里把两种载体的<b>正例</b>与三种<b>负例</b>一起钉住：
     * 签过名但没带号的 URL、带签名参数但没有载体的 URL、压根没有 query 的 URL 一律返回 null
     */
    @Test
    @DisplayName("自检：提取器只认两种载体——签过名但没带号的 URL 必须返回 null")
    void extractorRecognisesOnlyTheTwoCarriers() {
        S3FileClient privateClient = privateBucketClient();
        String path = "qlzg/report/20261104/r1.pdf";

        String signed = privateClient.presignGetUrl(path, 300, "0123456789abcdef0123456789abcdef");
        assertEquals("0123456789abcdef0123456789abcdef", extractPresignIdFromUrl(signed), signed);

        // 负例一：同样签了名、但签发时没给号（上传后返回的访问地址走这条）
        String unsigned = privateClient.presignGetUrl(path, 300, null);
        assertTrue(unsigned.contains("X-Amz-Signature="), unsigned);
        assertNull(extractPresignIdFromUrl(unsigned), "有签名不等于有号：" + unsigned);

        // 负例二：有 query、但里面没有这两种载体
        assertNull(extractPresignIdFromUrl("https://static.enlev.cn/a.pdf?token=abc&t=1"));
        // 负例三：压根没有 query
        assertNull(extractPresignIdFromUrl("https://static.enlev.cn/a.pdf"));

        // 正例二：公开桶的明文参数
        assertEquals("fedcba9876543210fedcba9876543210", extractPresignIdFromUrl(
                "https://static.enlev.cn/a.pdf?" + S3FileClient.PRESIGN_ID_QUERY_KEY
                        + "=fedcba9876543210fedcba9876543210"));
    }

    // ==================== ②③ 全链路：日志里的字节数覆盖意图值，日志里没有的按 0 ====================

    @Test
    @DisplayName("🔴 ②③ 全链路：日志里的 bytes_sent 覆盖意图值（Range 下载比声明小），日志里没有的号回填 0")
    void logBytesReplaceTheIntentValueAndAbsentIdsAreZeroed() throws IOException {
        givenMasterClient(privateBucketClient());
        // r1 会被下载（且是 Range 请求：实发 1_234_567 < 声明 5_000_000），r2 签发了但没人点
        FileDO downloaded = insertFile(PRIVATE_DOMAIN, "qlzg/report/20261104/r1.pdf", 5_000_000L);
        FileDO neverClicked = insertFile(PRIVATE_DOMAIN, "qlzg/report/20261104/r2.pdf", 900_000L);

        String downloadedId = extractPresignIdFromUrl(presign(downloaded.getUrl()).getUrl());
        String neverClickedId = extractPresignIdFromUrl(presign(neverClicked.getUrl()).getUrl());
        assertNotEquals(downloadedId, neverClickedId);

        LocalDate day = LocalDate.now();
        // 🔴 日志里的号取自【签名 URL】，不是取自返回值 —— 这才是一条链路，
        //    而不是「我把同一个变量分别塞给两端再断言它们相等」
        writeLog(day, List.of(logLine(downloadedId, downloaded.getPath(), 1_234_567L, 200)));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(day);

        assertTrue(result.isAvailable(), result.getReason());
        assertEquals(2, result.getIntentRows());
        assertEquals(2, result.getReconciled());
        assertEquals(1, result.getZeroed());
        assertEquals(1, result.getUnmatched());
        assertEquals(1_234_567L, result.getReconciledBytes());
        assertEquals(0, result.getOrphanInserted(), "两个号都是我们自己签发的，不该落孤儿");

        FileUsageLogDO reconciled = rowOf(downloadedId);
        assertEquals(FileUsageMeterKindEnum.RECONCILED.getMeterKind(), reconciled.getMeterKind());
        // 🔴 这一句是对账存在的全部理由：实测值取代意图值。
        //    按意图值收钱 = 客户只看了报告的前四分之一页却被按整份收费
        assertEquals(1_234_567L, reconciled.getActualBytes());
        // 🔴 而意图值必须原样留着：两个数分开存、分开出账、分开对客解释
        assertEquals(5_000_000L, reconciled.getBytes());
        assertEquals(FileUsageLogDO.UPDATER_RECONCILE_JOB, reconciled.getUpdater());

        FileUsageLogDO zeroed = rowOf(neverClickedId);
        assertEquals(FileUsageMeterKindEnum.RECONCILED.getMeterKind(), zeroed.getMeterKind());
        assertEquals(0L, zeroed.getActualBytes(), "③ 签发了但没人下载 → 0，不是保留 900_000 的意图值");
        assertEquals(900_000L, zeroed.getBytes());
    }

    @Test
    @DisplayName("🔴 当天没有日志文件 → 整条链路停在 INTENT，actual_bytes 一个都不回填")
    void noLogFileLeavesTheWholeChainAtIntent() {
        givenMasterClient(privateBucketClient());
        FileDO file = insertFile(PRIVATE_DOMAIN, "qlzg/report/20261104/r1.pdf", 5_000_000L);
        String presignId = extractPresignIdFromUrl(presign(file.getUrl()).getUrl());

        // cleanLogDir 已经把目录清空了：这就是「导出脚本没跑」的样子
        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(LocalDate.now());

        assertEquals(false, result.isAvailable());
        assertEquals(0, result.getIntentRows(), "拿不到日志就一行都不许碰");
        assertEquals(0, result.getReconciled());

        FileUsageLogDO row = rowOf(presignId);
        assertEquals(FileUsageMeterKindEnum.INTENT.getMeterKind(), row.getMeterKind());
        assertNull(row.getActualBytes(), "账单上这一行标「暂估」，按意图值 5_000_000 计");
        assertEquals(5_000_000L, row.getBytes());
    }

    // ==================== 部署脚本那一侧的提取规则（判据 4 的可执行副本） ====================

    /**
     * 从签名 URL 里把 {@code presign_id} 提取回来
     *
     * <p>🔴 两种载体都要认，因为它们是<b>同一个桶的公开/私有配置</b>决定的，
     * 而不是我们能控制的：
     * <ol>
     *   <li><b>私有桶</b>：{@code response-cache-control=private%2C+enlev-presign-id=<号>}。
     *       整个值被 URL 编码过，所以要先解码再找 {@code enlev-presign-id=}。
     *       为什么不是明文的 {@code presign_id=}，见 {@code S3FileClient#presignIdCacheControl}
     *       （SigV4 会把签完再追加的参数判成 {@code SignatureDoesNotMatch}）。</li>
     *   <li><b>公开桶</b>：{@code ?presign_id=<号>}，明文。</li>
     * </ol>
     *
     * <p>⚠️ 只认一种的后果不是报错，是<b>换一次桶的公开/私有配置，整天的流量退回「暂估」</b>：
     * 提取不出来 → 日志行没有号 → 对账把它当孤儿（安全告警）而不是当匹配，
     * 同时当天所有意图行因为「日志里没有这一号」被回填成 0 —— 一次不可逆的少收钱。
     *
     * @return 号；URL 里没有这两种载体时返回 {@code null}
     */
    static String extractPresignIdFromUrl(String signedUrl) {
        if (signedUrl == null) {
            return null;
        }
        int queryStart = signedUrl.indexOf('?');
        if (queryStart < 0) {
            return null;
        }
        String directive = S3FileClient.PRESIGN_ID_DIRECTIVE + "=";
        for (String pair : signedUrl.substring(queryStart + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            // 载体二：公开桶的明文参数
            if (S3FileClient.PRESIGN_ID_QUERY_KEY.equals(key)) {
                return value;
            }
            // 载体一：私有桶藏在 Cache-Control 覆盖参数的值里
            if ("response-cache-control".equals(key)) {
                int at = value.indexOf(directive);
                if (at >= 0) {
                    return value.substring(at + directive.length()).trim();
                }
            }
        }
        return null;
    }

}
