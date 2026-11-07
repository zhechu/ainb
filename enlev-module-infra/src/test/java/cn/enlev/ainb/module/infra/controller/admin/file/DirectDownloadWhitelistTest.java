package cn.enlev.ainb.module.infra.controller.admin.file;

import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.ClientIpRateLimiterKeyResolver;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApiImpl;
import cn.enlev.ainb.module.infra.controller.app.file.AppFileController;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileConfigDO;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageLogMapper;
import cn.enlev.ainb.module.infra.dal.redis.file.FileRelayTokenRedisDAO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.framework.file.core.client.FileClient;
import cn.enlev.ainb.module.infra.framework.file.core.enums.FileStorageEnum;
import cn.enlev.ainb.module.infra.service.file.FileConfigService;
import cn.enlev.ainb.module.infra.service.file.FileServiceImpl;
import cn.enlev.ainb.module.infra.service.metering.FileUsageLogServiceImpl;
import cn.enlev.ainb.module.infra.service.metering.MeteringPriceResolver;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.io.ByteArrayInputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 测试 #36 {@code DirectDownloadWhitelistIT}（方案 §15.3）—— ①② 归 I6，③④⑤ 归 I0
 *
 * <h3>🔴 这一类守的是「一个 {@code @PermitAll} 路由的准入面到底有多大」</h3>
 * {@code GET /infra/file/{configId}/get/**} 是全仓<b>唯一</b>一条既不要登录、又忽略租户、
 * 还能把任意对象的字节吐出去的路由。它没有被删掉，因为有两种合法流量必须走它
 * （公章图的服务端注入、非 S3 存储物理上没有替代通道）。
 * 于是它的安全性<b>全部</b>压在一件事上：准入判据够窄。
 * 而判据的第一条是 {@link FileBizTypeEnum#isRelayWhitelisted()} 上的一个布尔字段 ——
 * 一次「顺手把 QLZG_REPORT 也放进白名单，前端预览就省事了」的改动，
 * 效果是<b>每一份评估报告都变成匿名可下载</b>，全程 200 无异常，没有任何测试会红。
 *
 * <p>所以这里的 ① ② 两组用例把判据从<b>两头同时</b>钉住：
 * 白名单里有什么（穷举断言，多一项就红）、白名单外的每一个取值走真控制器拿到什么
 * （真 403、且一个字节都没读）。
 *
 * <h3>🔴 第二条判据是「一枚有效的一次性令牌」，而它以前是「存储不支持 presign」</h3>
 * 老判据在私有化部署下<b>恒真</b>（主存储器就是 LOCAL），于是这条路对任何人敞开：
 * 2026-11-06 实测，不带登录态、不带 {@code tenant-id}，直接拉一份<b>别的租户</b>的
 * 评估报告 docx —— HTTP 200、6291 字节真的出去了，而且 {@code infra_file_usage_log}
 * 照记一行 RELAY（缺陷 #111：账单对得上，鉴权压根没发生）。
 *
 * <p>本类第 ②-b 组用例守的就是这个洞<b>不再回来</b>，其中
 * {@code noTokenIsForbiddenEvenWhenTheStorageCannotPresign} 是<b>最</b>要紧的一条：
 * 它把主存储桩成 LOCAL、放一份 {@code QLZG_REPORT}、不带任何令牌 ——
 * 这正是老代码放行、新代码必须 403 的那一组输入。
 *
 * <h3>⚠️ 与既有测试的分工</h3>
 * {@code FileControllerTest} 把 {@code FileService} 整个桩掉，测的是控制器的编排
 * （判据顺序、真状态码、计量时机、令牌有没有被原样递下去）；{@code FileServiceImplTest}
 * 那七条 {@code testIsRelayDownloadAllowed_*} 测的是判据本身的各个分支。
 * 🔴 两处都<b>没有</b>把「库里那一行的 {@code biz_type}」与「控制器吐出的状态码」连起来，
 * 也没有任何一处钉住白名单的<b>全集</b>。本类补的就是这两件事，
 * 所以它是真 H2 + 真 {@link FileServiceImpl} + 真 {@link FileController}。
 *
 * <h3>③④⑤ 是<b>声明级</b>断言，不是行为级</h3>
 * 「未登录 401」「超阈值 429」这两句都由框架兑现（Spring Security 的 token 链、
 * {@code @RateLimiter} 的 AOP），要在测试里复现得起一个真的 Web 上下文加真的 Redis。
 * 本类退一步只钉<b>声明</b>：注解在不在、键解析器是哪一个。
 * 🔴 这一步退得有道理：这三条要求对应的缺陷（B5 / B11）当初就是<b>注解写错</b>造成的
 * —— {@code upload} 与 {@code create} 挂着 {@code @PermitAll} 而 {@code presigned-url} 没挂，
 * 于是「匿名可以把文件塞进堆」这条最贵的路是敞开的。缺陷在声明层，守卫也就在声明层。
 *
 * <p>⚠️ ⑤「App 端补齐下载端点」<b>刻意不做</b>，本类断言的是它的<b>反面</b>：
 * App 端不得新增过堆下载端点。B5 的功能那一半（App 看不了报告）归 I27，
 * 补的是「调用 presign-get 的能力」—— App 直连对象存储，与 Web 同一条路。
 * 在 {@code AppFileController} 里加一个 download 接口，等于让「文件不走服务端中转」
 * 这条要求在移动端重新破一次。理由写在那个类的注释里，本类把它变成会红的东西。
 *
 * <h3>变异验证</h3>
 * 两处变异<b>同时</b>就位后只跑一趟（一趟省下三次全模块编译，而每条断言的报错都带文件名与行号，
 * 归因仍然可行）：① {@code FileBizTypeEnum.QLZG_REPORT} 的第三个构造参数改成 {@code true}；
 * ② 给 {@code AppFileController#uploadFile} 加一句全限定的
 * {@code @jakarta.annotation.security.PermitAll}（全限定是为了不动 import 块）。
 * 结果 {@code Tests run: 12, Failures: 3}，红的正是
 * {@code theWhitelistIsExactlyTheSealBizType}（穷举断言，白名单多一项）、
 * {@code everyBizTypeOutsideTheWhitelistIsForbiddenWithoutReadingAByte}（QLZG_REPORT 那一轮拿到 200）、
 * {@code appFileEndpointsRequireLogin}（upload 上多了 {@code @PermitAll}）。
 * 另外几条<b>刻意不红</b>：它们钉的是限流、令牌与 App 端不加下载端点，与这两处变异无关
 * —— 一个「改哪儿都全红」的测试类等于没有测试类。
 *
 * <p>🔴 第 ②-b 组（令牌）做过<b>单独一次</b>变异验证（实测 2026-11-06）：把
 * {@code FileServiceImpl#isRelayDownloadAllowed} 的第二条改回
 * {@code return !isStoragePresignCapable(configId);}（即缺陷 #111 的原样），
 * 结果 {@code Tests run: 12, Failures: 5}。其中三条报的是
 * {@code expected: <403> but was: <200>}（字节真的出去了）：
 * {@code noTokenIsForbiddenEvenWhenTheStorageCannotPresign}（#111 的<b>回归守卫</b>）、
 * {@code theSameTokenIsRejectedTheSecondTime}、{@code aTokenIsBoundToThePathItWasMintedFor}；
 * 另两条报 {@code <404>}，因为那两个用例<b>刻意</b>不桩存储流（它们要验的是
 * 「一个字节都不读」），判据一坏就走到 {@code getFileContentStream} 拿到 null。
 * ⚠️ 回归守卫那一条<b>是</b>桩了流的，正是为了让变异体报出 200 而不是 404 ——
 * 404 是脚手架的巧合，200 才是那个洞的样子。
 *
 * @author 走进新时代
 */
@DisplayName("测试 #36 DirectDownloadWhitelist：@PermitAll 过堆下载路由的准入面")
@Import({FileController.class, FileServiceImpl.class, FileUsageApiImpl.class, FileUsageLogServiceImpl.class})
public class DirectDownloadWhitelistTest extends BaseDbUnitTest {

    private static final Long CONFIG_ID = 10L;
    private static final Long TENANT_A = 812L;

    /** 那条中转路由的固定 403 文案，与 {@code FileController#writeForbidden} 一致 */
    private static final String FORBIDDEN_BODY = "该文件不允许通过此通道下载";

    private static final List<Class<? extends Annotation>> MAPPING_ANNOTATIONS = List.of(
            RequestMapping.class, GetMapping.class, PostMapping.class,
            PutMapping.class, DeleteMapping.class, PatchMapping.class);

    @Resource
    private FileController fileController;

    @Resource
    private FileMapper fileMapper;

    @Resource
    private FileUsageLogMapper fileUsageLogMapper;

    @MockitoBean
    private FileConfigService fileConfigService;

    /**
     * 🔴 桩掉，不真装 —— 它是 {@code FileServiceImpl} → {@code FileUsageLogServiceImpl} 这条
     * 注入链的末端依赖（三合一账单按流水重算单价时要它），而本类断的是<b>准入面</b>：
     * 白名单里有什么、白名单外的每一个取值拿到什么状态码。单价一分钱都不参与判据。
     *
     * <p>⚠️ 少了这一行不是「测试变弱」，是<b>整个类起不来</b>：
     * {@code NoSuchBeanDefinitionException: No qualifying bean of type 'MeteringPriceResolver'}，
     * 八条用例全报 BeanCreation 错。同一种处置见 {@code PresignMeteringReconcileTest}
     * （那边连注释都写着「取单价那一支由 MeteringPriceResolverTest 单独钉」）
     */
    @MockitoBean
    private MeteringPriceResolver meteringPriceResolver;

    /**
     * 🔴 中转令牌必须桩掉：这个上下文里没有 Redis。
     *
     * <p>⚠️ 于是「一条 {@code DEL} 同时兑现持有与绑定一致、且是原子的」这件事在本类里
     * <b>验不了</b>，要靠真机端到端（D19③ / #35④）。本类能验的是<b>控制器与判据之间</b>
     * 那一段：令牌在不在、绑定对不对、用过之后还认不认。
     * 而这一段恰好是缺陷 #111 的洞所在 —— 老代码这里<b>一个令牌都不要</b>。
     */
    @MockitoBean
    private FileRelayTokenRedisDAO fileRelayTokenRedisDAO;

    // ==================== 造数据 ====================

    /**
     * 把主存储桩成指定的介质
     *
     * <p>🔴 桩成什么现在<b>不再影响准入判据</b>（老判据的第二条读它，那正是缺陷 #111）。
     * 它现在只影响两件小事：① 计量行上的 {@code storage_kind} 那一列
     * （{@code FileUsageApiImpl#resolveStorageKind} 反查配置得来）；
     * ② 用例本身在<b>模拟哪一种部署</b> —— 而这一件是本组用例的全部要点：
     * 令牌那几条一律桩成 {@code LOCAL}，因为那是私有化部署的常态、
     * 也是老代码恒放行的那一种。桩成 S3 的话，「不带令牌被拒」这个结果
     * 在老代码下同样成立，用例就白写了。
     */
    private void givenStorage(FileStorageEnum storage) {
        FileConfigDO config = new FileConfigDO();
        config.setId(CONFIG_ID);
        config.setStorage(storage.getStorage());
        when(fileConfigService.getFileConfig(CONFIG_ID)).thenReturn(config);
    }

    private FileDO insertFile(String bizType, String path, long size) {
        FileDO file = new FileDO();
        file.setConfigId(CONFIG_ID);
        file.setName(path.substring(path.lastIndexOf('/') + 1));
        file.setPath(path);
        file.setUrl("http://127.0.0.1:9000/enlev/" + path);
        file.setType("image/png");
        file.setSize(size);
        file.setBizType(bizType);
        file.setTenantId(TENANT_A);
        fileMapper.insert(file);
        return file;
    }

    private MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/admin-api/infra/file/" + CONFIG_ID + "/get/" + path);
        return request;
    }

    private static List<Method> handlerMethods(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> MAPPING_ANNOTATIONS.stream().anyMatch(method::isAnnotationPresent))
                .sorted(Comparator.comparing(Method::getName))
                .toList();
    }

    private static Method handler(Class<?> type, String name) {
        return handlerMethods(type).stream()
                .filter(method -> method.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError(type.getSimpleName() + " 里找不到端点 " + name));
    }

    // ==================== ① 白名单外的每一个取值都是真 403，且一个字节都没读 ====================

    @Test
    @DisplayName("🔴 ① 白名单外的每一个 biz_type 都拿到真 403，且存储那边一个字节都没被读")
    void everyBizTypeOutsideTheWhitelistIsForbiddenWithoutReadingAByte() throws Exception {
        // 🔴 刻意桩成 LOCAL 而不是 S3：LOCAL 是私有化部署的常态，也正是老判据
        //    「存储不支持 presign 就放行」恒真的那一种。在 S3 下这条用例新老代码都绿，
        //    在 LOCAL 下它才真的钉住「介质不能 presign ≠ 匿名可下载」
        givenStorage(FileStorageEnum.LOCAL);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getFileClient(CONFIG_ID)).thenReturn(client);

        List<String> denied = new ArrayList<>();
        int index = 0;
        for (FileBizTypeEnum bizType : FileBizTypeEnum.values()) {
            if (bizType.isRelayWhitelisted()) {
                continue;
            }
            // 🔴 每个取值用各自的路径：selectLatestByConfigIdAndPath 取 id 最大者，
            //    共用一个路径的话后面插的行会把前面的盖掉，循环就退化成只测最后一个
            String path = "qlzg/deny/20261104/" + (++index) + ".png";
            insertFile(bizType.getBizType(), path, 2048L);
            MockHttpServletResponse response = new MockHttpServletResponse();

            fileController.getFileContent(request(path), response, CONFIG_ID, null);

            assertEquals(403, response.getStatus(), bizType + " 应该被拒");
            assertEquals(FORBIDDEN_BODY, response.getContentAsString());
            denied.add(bizType.getBizType());
        }

        // 🔴 穷举断言：这一句是「非空自检」。denied 为空时上面的循环什么都没做也会通过，
        //    而它为空只有一种可能 —— 白名单被放宽到了全部取值，那恰恰是最该红的时候
        assertEquals(6, denied.size(), "枚举里 7 个取值，白名单只该放走 1 个：" + denied);
        assertTrue(denied.contains(FileBizTypeEnum.QLZG_REPORT.getBizType()), denied.toString());
        assertTrue(denied.contains(FileBizTypeEnum.QLZG_MATERIAL.getBizType()), denied.toString());
        verify(client, never()).getContentStream(any());
        assertEquals(0, fileUsageLogMapper.selectList().size(), "被拒的下载不该留下任何计量行");
    }

    @Test
    @DisplayName("🔴 ① 认不出来的 biz_type 兜到 INFRA_COMMON，于是同样被拒（of 是朝安全那边兜的）")
    void unknownBizTypeIsDeniedToo() throws Exception {
        givenStorage(FileStorageEnum.LOCAL);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getFileClient(CONFIG_ID)).thenReturn(client);
        // 库里这一列是 NOT NULL，但存量行是在建列之前写入的、靠 DEFAULT 兜住；
        // 而且「值认不出来」不只有 NULL 一种 —— 拼错的、以及将来新加还没发版的取值都算
        insertFile("QLZG_MATERAIL", "qlzg/deny/20261104/typo.png", 2048L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        fileController.getFileContent(request("qlzg/deny/20261104/typo.png"), response, CONFIG_ID, null);

        assertEquals(403, response.getStatus());
        verify(client, never()).getContentStream(any());
    }

    // ==================== ② 加进白名单的那一个，且只有它，能过 ====================

    @Test
    @DisplayName("🔴 ② 白名单恰好是 {QLZG_SEAL}——多一项就等于把那一类文件放成匿名可下载")
    void theWhitelistIsExactlyTheSealBizType() {
        Set<String> whitelisted = new LinkedHashSet<>();
        for (FileBizTypeEnum bizType : FileBizTypeEnum.values()) {
            if (bizType.isRelayWhitelisted()) {
                whitelisted.add(bizType.getBizType());
            }
        }
        // 🔴 等号而不是 contains：这一条同时是「白名单没被清空」的证明。
        //    清空会让上面那条 403 用例更容易通过，但那不是安全，是公章图渲染不出来（I30 会炸）
        assertEquals(Set.of(FileBizTypeEnum.QLZG_SEAL.getBizType()), whitelisted,
                "过堆下载白名单变了。放进来之前请先读 §14.4 措施 1：这条路由是 @PermitAll + @TenantIgnore，"
                        + "白名单里的每一类文件都等于「任何人拿到 URL 就能下载任意租户的这一类文件」");
    }

    @Test
    @DisplayName("🔴 ② 白名单里的那一个能过：真吐字节，并落一行 RELAY 实测计量")
    void theWhitelistedBizTypeDownloadsAndIsMetered() throws Exception {
        givenStorage(FileStorageEnum.S3);
        byte[] content = new byte[]{1, 2, 3, 4, 5};
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getFileClient(CONFIG_ID)).thenReturn(client);
        when(client.getContentStream("qlzg/seal/20261104/a.png"))
                .thenReturn(new ByteArrayInputStream(content));
        insertFile(FileBizTypeEnum.QLZG_SEAL.getBizType(), "qlzg/seal/20261104/a.png", content.length);
        MockHttpServletResponse response = new MockHttpServletResponse();

        fileController.getFileContent(request("qlzg/seal/20261104/a.png"), response, CONFIG_ID, null);

        assertEquals(200, response.getStatus());
        assertArrayEquals(content, response.getContentAsByteArray());
        // 🔴 过堆路径的字节数是当场实测的，所以 meter_kind 是 RELAY、actual_bytes 恒空
        //    （它只能由对账 Job 写，而 RELAY 行压根不参与对账 —— §1.9：过堆的计量比直下更准）
        List<FileUsageLogDO> rows = fileUsageLogMapper.selectList();
        assertEquals(1, rows.size());
        FileUsageLogDO row = rows.get(0);
        assertEquals(FileUsageMeterKindEnum.RELAY.getMeterKind(), row.getMeterKind());
        assertEquals(content.length, row.getBytes());
        assertEquals(FileStorageEnum.S3.getStorage(), row.getStorageKind());
        assertEquals(TENANT_A, row.getTenantId());
        assertNull(row.getActualBytes(), "RELAY 行的实测值就在 bytes 里，actual_bytes 留给对账");
        // 🔴 白名单那一条【不碰令牌】：公章图由 I30 在渲染期从服务端本地读，
        //    压根不走 presign-get，也就拿不到令牌。判据顺序必须是「先 biz_type、后销令牌」
        verify(fileRelayTokenRedisDAO, never()).consume(any(), any(), any());
    }

    // ==================== ②-b 白名单外那一支：必须带一枚有效的一次性令牌 ====================

    /**
     * 🔴 这一条是缺陷 #111 的<b>回归守卫</b>，本类里最要紧的一条。
     *
     * <p>输入刻意凑成老代码<b>放行</b>的那一组：LOCAL 存储（不能 presign）+
     * {@code QLZG_REPORT}（不在 biz_type 白名单里）+ <b>不带任何令牌</b>。
     * 老判据的第二条是「存储器不支持 presign 就放行」，在这一组输入下恒真 ⇒ HTTP 200 ⇒
     * 一个匿名请求把别的租户的评估报告整个拉走。
     *
     * <p>⚠️ 而且它当时<b>不像是漏的</b>：{@code infra_file_usage_log} 照记一行 RELAY，
     * 账单对得上、日志里没有一条 WARN、状态码 200。所有平时用来发现问题的信号都是绿的。
     */
    @Test
    @DisplayName("🔴 ②-b 缺陷 #111 的回归守卫：LOCAL 存储 + 报告 + 不带令牌 = 403，一个字节都不读")
    void noTokenIsForbiddenEvenWhenTheStorageCannotPresign() throws Exception {
        givenStorage(FileStorageEnum.LOCAL);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getFileClient(CONFIG_ID)).thenReturn(client);
        // 🔴 刻意把流也桩上，虽然正确代码【永远读不到它】（下面那条 never() 钉着）。
        //    不桩的话，判据被改坏时请求会一路走到 getFileContentStream 拿到 null、
        //    报成 404 —— 那是测试脚手架的巧合，不是缺陷的样子。桩上之后变异体真的把
        //    6291 字节吐出来，红的消息就是「expected: <403> but was: <200>」，
        //    与 #111 实测到的现象逐字对得上（实测做过：见类注释末尾）
        when(client.getContentStream("qlzg/report/20261106/r1.docx"))
                .thenReturn(new ByteArrayInputStream(new byte[6291]));
        insertFile(FileBizTypeEnum.QLZG_REPORT.getBizType(), "qlzg/report/20261106/r1.docx", 6291L);
        MockHttpServletResponse response = new MockHttpServletResponse();

        fileController.getFileContent(request("qlzg/report/20261106/r1.docx"), response, CONFIG_ID, null);

        assertEquals(403, response.getStatus(),
                "介质不能 presign 不等于匿名可下载：这一组输入在缺陷 #111 下拿到的是 200 + 6291 字节");
        assertEquals(FORBIDDEN_BODY, response.getContentAsString());
        verify(client, never()).getContentStream(any());
        assertEquals(0, fileUsageLogMapper.selectList().size());
    }

    @Test
    @DisplayName("🔴 ②-b 带一枚有效令牌就能过：真吐字节，并落一行 RELAY 实测计量")
    void aValidTokenLetsANonWhitelistedFileThroughAndIsMetered() throws Exception {
        givenStorage(FileStorageEnum.LOCAL);
        byte[] content = new byte[]{9, 8, 7};
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getFileClient(CONFIG_ID)).thenReturn(client);
        when(client.getContentStream("qlzg/report/20261106/r1.docx"))
                .thenReturn(new ByteArrayInputStream(content));
        FileDO file = insertFile(FileBizTypeEnum.QLZG_REPORT.getBizType(),
                "qlzg/report/20261106/r1.docx", content.length);
        when(fileRelayTokenRedisDAO.consume("tok", CONFIG_ID, "qlzg/report/20261106/r1.docx"))
                .thenReturn(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        fileController.getFileContent(request("qlzg/report/20261106/r1.docx"), response, CONFIG_ID, "tok");

        assertEquals(200, response.getStatus());
        assertArrayEquals(content, response.getContentAsByteArray());
        // 🔴 令牌那一支与白名单那一支的计量口径【完全一致】：都是当场实测的 RELAY。
        //    放行方式变了，出账口径不能跟着变 —— 否则私有化部署的流量会落进另一档
        List<FileUsageLogDO> rows = fileUsageLogMapper.selectList();
        assertEquals(1, rows.size());
        assertEquals(FileUsageMeterKindEnum.RELAY.getMeterKind(), rows.get(0).getMeterKind());
        assertEquals(content.length, rows.get(0).getBytes());
        assertEquals(TENANT_A, rows.get(0).getTenantId());
        assertEquals(file.getId(), rows.get(0).getFileId());
    }

    /**
     * 🔴 一次一签（方案 D19③ / #35④）：同一个令牌第二次使用被拒。
     *
     * <p>⚠️ 本用例里「第二次被拒」是<b>桩出来的</b>（{@code thenReturn(true, false)}），
     * 因为上下文里没有 Redis。它钉的是<b>控制器与判据不在这一层做任何兜底</b> ——
     * 例如「令牌无效时退回按存储能力放行」这种看起来很自然的写法，
     * 会让本用例第二次拿到 200。真正的原子消费在
     * {@code FileRelayTokenRedisDAO#consume}（一条 {@code DEL}），归真机端到端验。
     */
    @Test
    @DisplayName("🔴 ②-b 同一个令牌第二次使用被拒——它是一张单程票，不是一张日票")
    void theSameTokenIsRejectedTheSecondTime() throws Exception {
        givenStorage(FileStorageEnum.LOCAL);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getFileClient(CONFIG_ID)).thenReturn(client);
        when(client.getContentStream("qlzg/report/20261106/r1.docx"))
                .thenReturn(new ByteArrayInputStream(new byte[]{1}),
                        new ByteArrayInputStream(new byte[]{2}));
        insertFile(FileBizTypeEnum.QLZG_REPORT.getBizType(), "qlzg/report/20261106/r1.docx", 1L);
        when(fileRelayTokenRedisDAO.consume("tok", CONFIG_ID, "qlzg/report/20261106/r1.docx"))
                .thenReturn(true).thenReturn(false);

        MockHttpServletResponse first = new MockHttpServletResponse();
        fileController.getFileContent(request("qlzg/report/20261106/r1.docx"), first, CONFIG_ID, "tok");
        MockHttpServletResponse second = new MockHttpServletResponse();
        fileController.getFileContent(request("qlzg/report/20261106/r1.docx"), second, CONFIG_ID, "tok");

        assertEquals(200, first.getStatus());
        assertEquals(403, second.getStatus(),
                "同一枚令牌能被用两次的话，它就不再是一次性的 —— 而它会被写进访问日志与 Referer");
        assertEquals(FORBIDDEN_BODY, second.getContentAsString());
        // 🔴 只读了一次存储：第二次连流都没开
        verify(client).getContentStream("qlzg/report/20261106/r1.docx");
    }

    /**
     * 令牌与 {@code (configId, path)} 绑死：拿 A 文件的令牌去开 B 文件必须 403。
     *
     * <p>🔴 这是「一次一签」之外<b>另一半</b>的约束。只做到「用过即废」的话，
     * 一枚从访问日志里捡来的令牌仍然能开它<b>本来</b>对应的那个文件（只要抢在正主之前），
     * 而绑定让它连这个都做不到 —— 捡到的令牌只对那一个 {@code (configId, path)} 有效，
     * 而正主要开的那个文件，正是这枚令牌唯一能开的文件。
     */
    @Test
    @DisplayName("🔴 ②-b 令牌绑死在 (configId, path) 上：换一个路径就是 403")
    void aTokenIsBoundToThePathItWasMintedFor() throws Exception {
        givenStorage(FileStorageEnum.LOCAL);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getFileClient(CONFIG_ID)).thenReturn(client);
        // 🔴 两个路径都要桩出流：漏桩 mine.docx 的表现是 404（getFileContentStream 返回 null），
        //    而 404 与「令牌被判据拒了」的 403 是两个完全不同的失败，混在一起会查错方向
        when(client.getContentStream("qlzg/report/20261106/mine.docx"))
                .thenReturn(new ByteArrayInputStream(new byte[]{1}));
        when(client.getContentStream("qlzg/report/20261106/yours.docx"))
                .thenReturn(new ByteArrayInputStream(new byte[]{2}));
        insertFile(FileBizTypeEnum.QLZG_REPORT.getBizType(), "qlzg/report/20261106/mine.docx", 10L);
        insertFile(FileBizTypeEnum.QLZG_REPORT.getBizType(), "qlzg/report/20261106/yours.docx", 10L);
        // 只给 mine.docx 铸过令牌
        when(fileRelayTokenRedisDAO.consume("tok", CONFIG_ID, "qlzg/report/20261106/mine.docx"))
                .thenReturn(true);

        MockHttpServletResponse mine = new MockHttpServletResponse();
        fileController.getFileContent(request("qlzg/report/20261106/mine.docx"), mine, CONFIG_ID, "tok");
        MockHttpServletResponse yours = new MockHttpServletResponse();
        fileController.getFileContent(request("qlzg/report/20261106/yours.docx"), yours, CONFIG_ID, "tok");

        assertEquals(200, mine.getStatus());
        assertEquals(403, yours.getStatus(), "令牌不能横向移动：path 是哈希进 Redis 的 key 的");
        verify(client, never()).getContentStream("qlzg/report/20261106/yours.docx");
    }

    // ==================== ③ App 端三个端点一律需要登录态 ====================

    @Test
    @DisplayName("🔴 ③ AppFileController 的端点一个都没有 @PermitAll——B11 那条「无需登录即可打挂服务」的入口已封")
    void appFileEndpointsRequireLogin() {
        List<Method> handlers = handlerMethods(AppFileController.class);
        // 🔴 先断言扫到了东西：反射型守卫最典型的假绿是「扫错类 / 扫到 0 个方法」，
        //    那样「一个 @PermitAll 都没有」会永远成立
        assertEquals(3, handlers.size(),
                "App 端应该恰好三个端点（upload / presigned-url / create），实际扫到 " + handlers);
        for (Method method : handlers) {
            assertFalse(method.isAnnotationPresent(PermitAll.class),
                    "AppFileController#" + method.getName() + " 挂着 @PermitAll。"
                            + "upload 是全量入堆的（IoUtil.readBytes），匿名可上传 = 8 个并发 500 MB 就是 4 GB 堆");
        }
    }

    // ==================== ④ presign-put 有限流，且键解析器与登录态匹配 ====================

    @Test
    @DisplayName("🔴 ④ 两个 presign-put 端点都有 @RateLimiter，且按用户限流（它们都要登录）")
    void presignPutIsRateLimitedOnBothControllers() {
        for (Class<?> type : List.of(FileController.class, AppFileController.class)) {
            Method method = handler(type, "getFilePresignedUrl");
            RateLimiter limiter = method.getAnnotation(RateLimiter.class);
            assertNotNull(limiter, type.getSimpleName() + "#getFilePresignedUrl 没有 @RateLimiter");
            // 🔴 按用户，不按 IP：这两个端点都要登录态，而办公网出口常常是同一个公网 IP，
            //    按 IP 限流会让一整栋楼共用一个桶
            assertEquals(UserRateLimiterKeyResolver.class, limiter.keyResolver(),
                    type.getSimpleName() + " 的 presign-put 限流键解析器不对");
        }
    }

    @Test
    @DisplayName("🔴 那条中转路由是 @PermitAll + @TenantIgnore，所以限流必须按 IP——按用户会把所有匿名请求折进同一个桶")
    void theRelayRouteIsAnonymousAndRateLimitedByClientIp() {
        Method method = handler(FileController.class, "getFileContent");
        assertTrue(method.isAnnotationPresent(PermitAll.class), "这条路的安全性全靠白名单，前提是它确实匿名可达");
        assertTrue(method.isAnnotationPresent(TenantIgnore.class));
        RateLimiter limiter = method.getAnnotation(RateLimiter.class);
        assertNotNull(limiter, "匿名可达且不限流 = 任何人都能把出口带宽刷满");
        assertEquals(ClientIpRateLimiterKeyResolver.class, limiter.keyResolver(),
                "没有用户身份，按用户限流会让所有匿名请求共用一个桶 —— 一次探测就把正常用户的公章图渲染一起限掉");
    }

    // ==================== ⑤ 的反面：App 端不得新增过堆下载端点 ====================

    @Test
    @DisplayName("🔴 ⑤ AppFileController 没有任何过堆下载端点——B5 的功能那一半归 I27，走 presign-get 直连")
    void appFileControllerHasNoRelayDownloadEndpoint() {
        for (Method method : handlerMethods(AppFileController.class)) {
            // 过堆下载端点的形状是固定的：返回 void、往 HttpServletResponse 里写字节。
            // 一个返回 CommonResult 的端点不可能在吐字节
            assertEquals(CommonResult.class, method.getReturnType(),
                    "AppFileController#" + method.getName() + " 的返回类型变了。"
                            + "本类要守的是「App 端不得新增过堆下载端点」，见类注释 ⑤ 那一段");
            for (Class<?> parameter : method.getParameterTypes()) {
                assertFalse(HttpServletResponse.class.isAssignableFrom(parameter),
                        "AppFileController#" + method.getName() + " 拿了 HttpServletResponse，"
                                + "这是在往响应流里写字节 —— App 端要看文件请调 presign-get 直连对象存储");
            }
        }
        // 🔴 同一个探测器指向 FileController 时必须【找得到】那条路由，
        //    否则上面这一圈「什么都没发现」可能是探测器坏了
        Method relay = handler(FileController.class, "getFileContent");
        assertEquals(void.class, relay.getReturnType());
        assertTrue(Arrays.asList(relay.getParameterTypes()).contains(HttpServletResponse.class));
    }

}
