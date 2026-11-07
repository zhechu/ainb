package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.security.core.LoginUser;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseDbAndRedisUnitTest;
import cn.enlev.ainb.module.infra.api.billtemplate.BillTemplateApi;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedUrlRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApiImpl;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileConfigDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageLogMapper;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.framework.file.core.enums.FileStorageEnum;
import cn.enlev.ainb.module.infra.service.file.FileConfigService;
import cn.enlev.ainb.module.infra.service.metering.FileUsageLogServiceImpl;
import cn.enlev.ainb.module.infra.service.metering.MeteringPriceResolver;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialClassifyReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialConfirmReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialConfirmRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialMissingRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPrepareReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPrepareRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.redis.QlzgMaterialUploadRedisDAO;
import cn.enlev.ainb.module.qlzg.dal.redis.QlzgRedisKeyConstants;
import cn.enlev.ainb.module.qlzg.enums.QlzgClassifySourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgMaterialCategoryEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import cn.enlev.ainb.module.qlzg.framework.QlzgDbUnitTestConfiguration;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleAssembly;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModulePresets;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMaterialChecklistItem;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgExtFieldValidator;
import cn.enlev.ainb.module.qlzg.service.no.QlzgNoGenerator;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgMaterialServiceImpl} 的 DB 级测试 —— 方案 §15.2 测试 #38 与 #12
 *
 * <h3>🔴 为什么这两个测试必须是 DB 级的，而不是 Mockito 级的</h3>
 * 两条断言的对象都是「<b>库里到底有没有这一行</b>」：
 * <ul>
 *   <li>#38 断言 ①：分 3 批传 6 个文件 → {@code infra_file_usage_log} 有 <b>6</b> 行，不是 3 行。
 *       Mock 出来的计量只有「被调了几次」，而「被调了 6 次」与「落了 6 行」是两件事 ——
 *       中间还隔着 {@code FileUsageLogServiceImpl} 那一整套必填校验与默认值补全，
 *       任何一项没过都是<b>少一行</b>，而少一行在 Mock 侧完全看不见。</li>
 *   <li>#12：业务回滚 → 计量记录也不存在（🔴 反之亦然）。
 *       「不存在」这个状态只有真表能断言。</li>
 * </ul>
 *
 * <h3>🔴 所以计量那一条链是【真的】，只 Mock 到存储为止</h3>
 * {@link FileUsageApiImpl} → {@link FileUsageLogServiceImpl} → {@link FileUsageLogMapper}
 * → H2 真表，全程不 Mock。被 Mock 的只有 {@link FileConfigService}（它要读
 * {@code infra_file_config}，那张表不属于本模块的测试范围），
 * 且它恰好是 #12「反之亦然」那一支的抓手：让它返回 null，
 * {@code FileUsageApiImpl#resolveStorageKind} 就会抛，而它抛在 {@code materialMapper.insert} <b>之后</b>。
 *
 * <h3>⚠️ Redis 是真的（jedis-mock），所以 key 会跨测试方法残留</h3>
 * {@code @Sql clean.sql} 只清数据库，不清 Redis。批次号预留计数器的 key 里编着
 * {@code projectId}，所以本类给每个测试方法分配一个<b>固定的、互不相同的</b>项目编号 ——
 * 换了 {@code @BeforeEach} 里随机生成 id 的写法（那是本仓多数 DB 测试的习惯），
 * 正是因为随机 id 会让「上一个测试留下的计数器」偶尔撞上这一个，
 * 于是断言 {@code -1} 的地方读到 {@code -2}，表现为<b>偶发</b>失败。
 *
 * @author 走进新时代
 */
@Import({
        QlzgMaterialServiceImpl.class,
        QlzgMaterialDisclosureBuilder.class,
        QlzgChecklistEvaluator.class,
        QlzgClientTypeResolver.class,
        QlzgNoGenerator.class,
        QlzgMaterialUploadRedisDAO.class,
        QlzgDbUnitTestConfiguration.class,
        // 🔴 计量链照生产的样子装起来，见类注释
        FileUsageApiImpl.class,
        FileUsageLogServiceImpl.class
})
public class QlzgMaterialServiceImplTest extends BaseDbAndRedisUnitTest {

    private static final Long TENANT_ID = 1L;
    private static final Long LOGIN_USER_ID = 1024L;
    private static final Long CONFIG_ID = 77L;
    private static final String CATEGORY_CODE = "HOUSE";

    /**
     * 12 项全 {@code required:true} 的必备资料清单
     *
     * <p>🔴 从 JSON 字符串解析，不是逐个 {@code new}：{@code item_code} / {@code min_count} /
     * {@code law_basis} 三个键靠 {@code @JsonAlias} 映射到驼峰字段上，
     * 手写 setter 会把这层映射整个绕过去 —— 而脚本 06 灌进库里的就是这种 snake_case 形态。
     * 绕过去之后，本测试仍然全绿，缺件检测却在真库上永远读到 {@code itemCode = null}。
     */
    private static final String CHECKLIST_JSON = """
            [
              {"item_code":"ENTRUST_CONTRACT","name":"评估委托合同","required":true,"law_basis":"资产评估法 第三十条"},
              {"item_code":"OWNERSHIP_CERT","name":"不动产权证","required":true,"law_basis":"GB/T 50291"},
              {"item_code":"LAND_GRANT_CONTRACT","name":"土地出让合同","required":true,"law_basis":"GB/T 50291"},
              {"item_code":"PLANNING_PERMIT","name":"建设用地规划许可证","required":true,"law_basis":"城乡规划法 第三十八条"},
              {"item_code":"BUILDING_PERMIT","name":"建设工程规划许可证","required":true,"law_basis":"城乡规划法 第四十条"},
              {"item_code":"SURVEY_PHOTO","name":"查勘照片","required":true,"law_basis":"资产评估法 第二十五条"},
              {"item_code":"SURVEY_RECORD","name":"查勘记录","required":true,"law_basis":"资产评估法 第二十五条"},
              {"item_code":"FINANCIAL_STATEMENT","name":"财务报表","required":true,"law_basis":"GB/T 50291"},
              {"item_code":"AUDIT_REPORT","name":"专项审计报告","required":true,"law_basis":"资产评估法 第三十条"},
              {"item_code":"PROMISE_LETTER","name":"委托方承诺函","required":true,"law_basis":"资产评估法 第二十六条"},
              {"item_code":"INTERNAL_CONTROL","name":"内控说明","required":true,"law_basis":"GB/T 50291"},
              {"item_code":"RIGHT_HOLDER_ID","name":"权利人身份证明","required":true,"law_basis":"GB/T 50291"}
            ]
            """;

    @Resource
    private QlzgMaterialServiceImpl materialService;

    @Resource
    private QlzgMaterialDisclosureBuilder disclosureBuilder;

    @Resource
    private QlzgNoGenerator noGenerator;

    @Resource
    private QlzgMaterialMapper materialMapper;

    @Resource
    private FileUsageLogMapper fileUsageLogMapper;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @MockitoBean
    private QlzgProjectService projectService;

    @MockitoBean
    private QlzgSubjectService subjectService;

    @MockitoBean
    private QlzgCategoryService categoryService;

    @MockitoBean
    private QlzgMaterialExtractService extractService;

    /**
     * 🔴 扩展字段的写入校验器在这里<b>刻意是 Mock</b>，不是真件
     *
     * <p>装真件要连 {@code QlzgFieldDefServiceImpl} + {@code WidgetContractRegistry} +
     * {@code FormValidationGuard} + H2 里的 {@code qlzg_field_def} 表一起装，
     * 而本测试的 12 条断言<b>没有一条</b>是关于扩展字段的（它们查的是计量行、批次号、
     * 缺件面板与回滚）。为一个没人断言的协作者把上下文撑大一圈，
     * 换来的是「上下文起不来时报错指向哪一处」这件事变得更难认。
     *
     * <p>它被真正装起来测的地方是 {@code ExtFieldLifecycleIT}（§15.2 测试 #39，I29-f）。
     *
     * <p>⚠️ 所以 {@code normalize} 在这里返回 null（Mockito 对未打桩方法的默认值）。
     * 本类没有任何一条路径会读它的返回值 —— 上传、归类、缺件、抽取都不碰 {@code ext_json}。
     * 将来若要在本类里测 {@code updateMaterialExt}，<b>必须</b>先给它打桩，
     * 否则「清空扩展字段」与「什么都没写」在断言里长得一模一样。
     */
    @MockitoBean
    private QlzgExtFieldValidator qlzgExtFieldValidator;

    @MockitoBean
    private FileApi fileApi;

    @MockitoBean
    private FileConfigService fileConfigService;

    @MockitoBean
    private BillTemplateApi billTemplateApi;

    /**
     * 🔴 计量链上<b>唯一</b>一个 Mock：其余（{@code FileUsageApiImpl} /
     * {@code FileUsageLogServiceImpl} / {@code FileUsageLogMapper}）都是真件
     *
     * <p>它要取单价快照就得走 {@code ResourceQuotaService#openPeriod} →
     * {@code infra_resource_quota}，而那张表<b>不在</b>本测试的 H2 建表语句里；
     * 装真件的代价是把整条配额链一起装进来，而本类 12 条断言<b>没有一条</b>看
     * {@code price_snapshot}（看它的是 {@code MeteringBillServiceImplTest}）。
     * <p>⚠️ 默认返回 {@code null}，所以这里落库的计量行 {@code price_snapshot} 一律为空 ——
     * 与生产上「配额没配单价」时的形状一致，不影响任何一条断言。
     * <p>同样的处置在 {@code FileUsageReconcileServiceImplTest} 与
     * {@code PresignMeteringReconcileTest} 里各有一处，理由逐字相同
     */
    @MockitoBean
    private MeteringPriceResolver meteringPriceResolver;

    /**
     * 中转上传时服务端「登记」出来的文件编号
     *
     * <p>🔴 从 50000 起、只增不减，且<b>不按测试方法重置</b>：
     * 每个方法各自 {@code new} 一个的话，两个方法登记出同一个 fileId，
     * 而 {@code infra_file_usage_log.file_id} 是弱引用、没有唯一约束 ——
     * 谁的行是谁的就只能靠 {@code biz_id} 反推，断言写起来会绕，绕错了也不报错。
     */
    private final AtomicLong fileIdSeq = new AtomicLong(50000L);

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(TENANT_ID);
        login();

        // 🔴 主存储是 LOCAL：那四种存储物理上没有 presign 接口。
        //    抛 UnsupportedOperationException 让 prepareUpload 走它自己的降级分支
        //    （uploadUrl 留空 → 前端改走 upload-relay），这也是私有化部署的常态
        when(fileApi.presignPutUrl(anyString(), anyString()))
                .thenThrow(new UnsupportedOperationException("LOCAL 存储不支持预签名"));

        when(fileApi.uploadFile(any(), anyString(), anyString(), any(), anyString())).thenAnswer(invocation -> {
            byte[] content = invocation.getArgument(0);
            String name = invocation.getArgument(1);
            String directory = invocation.getArgument(2);
            FileRespDTO uploaded = new FileRespDTO();
            uploaded.setId(fileIdSeq.incrementAndGet());
            uploaded.setConfigId(CONFIG_ID);
            uploaded.setName(name);
            uploaded.setPath(directory + "/" + name);
            uploaded.setUrl("http://127.0.0.1:48080/admin-api/infra/file/" + CONFIG_ID + "/get/" + name);
            uploaded.setType(invocation.getArgument(3));
            uploaded.setSize((long) content.length);
            return uploaded;
        });

        FileConfigDO config = new FileConfigDO();
        config.setId(CONFIG_ID);
        config.setStorage(FileStorageEnum.LOCAL.getStorage());
        when(fileConfigService.getFileConfig(any())).thenReturn(config);
    }

    @AfterEach
    void tearDown() {
        // 🔴 两个 ThreadLocal 都要清：租户上下文残留会让下一个测试类里
        //    「忘了设租户」这个本该炸的错悄悄通过；SecurityContext 残留会让
        //    validateWritable 的用户比对拿到上一个测试的登录人
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    // ==================== #38 断言 ①：计量按份记，不按批记 ====================

    @Test
    @DisplayName("#38① 分 3 批传 6 个文件 —— infra_file_usage_log 有 6 行，不是 3 行")
    void threeBatchesOfTwoFilesProduceSixMaterialRowsAndSixMeteringRows() {
        Long projectId = 9001L;
        project(projectId, QlzgProjectStatusEnum.INIT.getStatus());

        long expectedBytes = 0L;
        for (int batch = 1; batch <= 3; batch++) {
            String first = "第" + batch + "批-1.pdf";
            String second = "第" + batch + "批-2.pdf";
            expectedBytes += contentOf(first).length + contentOf(second).length;
            relayBatch(projectId, first, second);
        }

        List<QlzgMaterialDO> materials = materialMapper.selectListByProjectId(projectId);
        assertEquals(6, materials.size(), "3 批 × 2 份应当落 6 行资料");

        // 🔴 3 个批次号，每个恰好挂 2 份。「并成一批」与「散成 6 批」都是错的，
        //    而这两种错法在资料面板上分别是「补了三次看起来像一次交齐」与「一次交齐看起来像补了五次」
        Set<String> batchNumbers = new LinkedHashSet<>();
        for (QlzgMaterialDO material : materials) {
            batchNumbers.add(material.getUploadBatchNo());
            assertEquals(FileUsageClientTypeEnum.WEB.getClientType(), material.getUploaderClientType(),
                    "上传端在 prepare 时定一次、整批复用，6 份应当都是同一个端");
        }
        assertEquals(3, batchNumbers.size(), "3 次拖拽应当得到 3 个批次号，实际是 " + batchNumbers);
        for (String batchNumber : batchNumbers) {
            assertEquals(2, materials.stream().filter(m -> batchNumber.equals(m.getUploadBatchNo())).count(),
                    "批次 " + batchNumber + " 挂的份数不对");
        }

        List<FileUsageLogDO> usages = meteringRows();
        assertEquals(6, usages.size(),
                "🔴 计量按【份】记，不按【批】记：3 批 6 份必须是 6 行。"
                        + "少记的那 3 行是永久免费且无痕的 —— 账单对得上、审计对不上");
        long meteredBytes = 0L;
        for (FileUsageLogDO usage : usages) {
            assertEquals(FileBizTypeEnum.QLZG_MATERIAL.getBizType(), usage.getBizType());
            assertEquals(FileUsageActionEnum.UPLOAD.getAction(), usage.getAction());
            assertEquals(FileUsageDirectionEnum.IN.getDirection(), usage.getDirection());
            // 中转上传的字节数是服务端自己数出来的，当场就是准的，所以是 RELAY 不是 INTENT
            assertEquals(FileUsageMeterKindEnum.RELAY.getMeterKind(), usage.getMeterKind());
            assertEquals(FileStorageEnum.LOCAL.getStorage(), usage.getStorageKind(),
                    "storage_kind 由 configId 反查，不是调用方填的");
            assertEquals(FileUsageClientTypeEnum.WEB.getClientType(), usage.getClientType());
            assertEquals(TENANT_ID, usage.getTenantId(),
                    "🔴 一行无主的计费流水比一次失败的上传危险得多：统计不出来比统计不准更糟");
            assertNotNull(usage.getBizId(), "biz_id 是资料行编号，缺了就没法把账对回到具体哪份资料");
            meteredBytes += usage.getBytes();
        }
        assertEquals(expectedBytes, meteredBytes, "计量总字节数与实际上传的字节数对不上");

        // 🔴 每一行计量都要能对回到一份资料：biz_id 的集合与资料 id 的集合必须相同
        Set<Long> meteredMaterialIds = new HashSet<>();
        for (FileUsageLogDO usage : usages) {
            meteredMaterialIds.add(usage.getBizId());
        }
        Set<Long> materialIds = new HashSet<>();
        for (QlzgMaterialDO material : materials) {
            materialIds.add(material.getId());
        }
        assertEquals(materialIds, meteredMaterialIds, "有资料行没有对应的计量行，或有计量行没有对应的资料行");
    }

    // ==================== #38 断言 ②：批次号服务端生成 ====================

    @Test
    @DisplayName("#38② 批次号由服务端生成 —— 请求体里塞一个伪造的批次号，落库的是服务端那个")
    void forgedUploadBatchNoInTheRequestBodyIsIgnored() {
        Long projectId = 9002L;
        project(projectId, QlzgProjectStatusEnum.INIT.getStatus());

        // 🔴 走一遍真的 JSON 反序列化，而不是 new 一个 VO 再 setUploadBatchNo：
        //    这个字段【压根不存在】，set 不出来。而 JsonUtils 关掉了
        //    FAIL_ON_UNKNOWN_PROPERTIES，所以带伪造字段的请求体会被【静默接受】——
        //    伪造的值不是被拒绝，是无处可落。这两件事的区别很大：
        //    前者会在日志里留一条 WARN 让人以为有人在攻击，后者什么都不留
        String body = """
                {"projectId":%d,"uploadBatchNo":"999-19700101-99",
                 "files":[{"fileName":"伪造批次号.pdf","fileSize":1,"sha256":null,"mimeType":"application/pdf"}]}
                """.formatted(projectId);
        QlzgMaterialPrepareReqVO reqVO = JsonUtils.parseObject(body, QlzgMaterialPrepareReqVO.class);
        assertNotNull(reqVO);

        QlzgMaterialPrepareRespVO prepared = materialService.prepareUpload(reqVO);
        String expected = noGenerator.formatUploadBatchNo(projectId, LocalDate.now(), 1);
        assertEquals(expected, prepared.getUploadBatchNo(),
                "服务端发出的批次号应当是 " + expected + "，而不是请求体里伪造的那个");
        assertFalse(expected.contains("19700101"), "伪造的日期段被采纳了");

        QlzgMaterialConfirmRespVO confirmed = relay(prepared.getItems().get(0),
                "伪造批次号.pdf", contentOf("伪造批次号.pdf"));
        assertEquals(expected, confirmed.getUploadBatchNo(), "confirm 返回的批次号也必须是服务端那个");

        List<QlzgMaterialDO> materials = materialMapper.selectListByProjectId(projectId);
        assertEquals(1, materials.size());
        assertEquals(expected, materials.get(0).getUploadBatchNo(),
                "🔴 落库的必须是服务端生成的批次号：这一列存在的唯一理由就是不可伪造");
    }

    @Test
    @DisplayName("#38② 结构守卫 —— 任何【请求体】VO 都不许出现 uploadBatchNo 字段")
    void noRequestBodyVoCarriesAnUploadBatchNoField() {
        // 🔴 上一个测试证的是「伪造的值无处可落」，本测试证的是「将来也不会有地方可落」。
        //    只靠读注释守不住这件事：哪天有人为了「让前端能显示批次号」给 PrepareReqVO
        //    加一个 uploadBatchNo 字段，上一个测试会立刻变成假的 ——
        //    伪造的值有了落脚处，而 JsonUtils 不报未知字段，两边都静默。
        //
        // 🔴 守卫的范围是【@RequestBody 绑定的那些 VO】，不是「所有 *ReqVO」。
        //    这条线画得有讲究：请求体是客户端【写】进来的东西，而 GET 上那个查询 VO
        //    （QlzgMaterialPageReqVO）只用来【挑】要读哪些行 —— 它上面确实有一个
        //    uploadBatchNo，那是批次时间线点进去看「这一批都传了什么」的过滤条件，
        //    最坏也只能让调用方看到本来就有权限看的行（租户与数据权限照旧生效）。
        //    把过滤条件也算成「前端可指定批次号」，守卫就会一直红着，
        //    而一个一直红着的守卫等于没有守卫。
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        // 🔴 必须给扫描器一个【写明了形态】的 Environment：qlzg 的 Controller 上挂着
        //    @QlzgModuleGate，而 ClassPathScanningCandidateComponentProvider 在
        //    isCandidateComponent 里就会求值 @Conditional —— 默认那个 StandardEnvironment
        //    读不到 enlev.qlzg.modules，QlzgModuleAssembly 直接抛「没配」，
        //    整个测试报 BeanDefinitionStoreException（外层文案还指着某个 .class 文件，
        //    排查方向会被带偏）。
        // 🔴 形态取 STANDARD（MVP 的交付形态，也是四个预设里模块最多的那一档之一）：
        //    本守卫要的是「所有会被交付的 Controller 都扫到」，
        //    退化形态下少扫到的那几个 Controller 在那种部署里压根不存在，
        //    它们的请求体 VO 也就无从被伪造
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource(
                "form-under-test", Map.of(QlzgModuleAssembly.PROPERTY, QlzgModulePresets.STANDARD)));
        scanner.setEnvironment(environment);
        Set<BeanDefinition> candidates =
                scanner.findCandidateComponents("cn.enlev.ainb.module.qlzg.controller");

        Set<Class<?>> bodyVos = new LinkedHashSet<>();
        for (BeanDefinition candidate : candidates) {
            Class<?> controller;
            try {
                controller = Class.forName(candidate.getBeanClassName());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("扫到了却加载不了：" + candidate.getBeanClassName(), e);
            }
            for (Method method : controller.getDeclaredMethods()) {
                for (Parameter parameter : method.getParameters()) {
                    if (parameter.isAnnotationPresent(RequestBody.class)) {
                        bodyVos.add(parameter.getType());
                    }
                }
            }
        }

        // 🔴 先证扫描本身不是空的：包名写错、或哪天 Controller 上的注解换了，
        //    findCandidateComponents 就返回空集，于是下面那个 for 一次都不进，测试全绿 ——
        //    一个永远通过的守卫比没有守卫更坏
        assertTrue(bodyVos.contains(QlzgMaterialPrepareReqVO.class),
                "没扫到 prepare 的请求体，说明包名或过滤条件失效了，本测试已经是空转：" + bodyVos);
        assertTrue(bodyVos.contains(QlzgMaterialConfirmReqVO.class),
                "没扫到 confirm 的请求体，同上：" + bodyVos);
        assertTrue(bodyVos.size() > 5, "只扫到 " + bodyVos.size() + " 个请求体 VO，扫描范围明显不对：" + bodyVos);
        assertFalse(bodyVos.contains(QlzgMaterialPageReqVO.class),
                "分页 VO 不该被当成请求体扫进来（它是 GET 上的查询条件），范围画错了：" + bodyVos);

        List<String> offenders = new ArrayList<>();
        for (Class<?> bodyVo : bodyVos) {
            collectOffendingFields(bodyVo, offenders);
        }
        assertTrue(offenders.isEmpty(),
                "🔴 这些请求体 VO 上出现了 uploadBatchNo 字段，批次号就此可被前端指定："
                        + offenders + "。要显示批次号请读 prepare 的【响应】，不要开请求入口");
    }

    /** 递归收集（含嵌套类，{@code PrepareReqVO.File} 这类）名为 uploadBatchNo 的实例字段 */
    private void collectOffendingFields(Class<?> clazz, List<String> offenders) {
        for (Field field : clazz.getDeclaredFields()) {
            if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            if ("uploadBatchNo".equals(field.getName())) {
                offenders.add(clazz.getName() + "#" + field.getName());
            }
        }
        for (Class<?> nested : clazz.getDeclaredClasses()) {
            collectOffendingFields(nested, offenders);
        }
    }

    // ==================== 🔴 并发重号回归（本次修的那个 bug） ====================

    @Test
    @DisplayName("🔴 两次 prepare 之间一份都没确认 —— 批次号必须不同（旧写法在这里重号）")
    void twoPreparesWithoutAnyConfirmInBetweenGetDifferentBatchNumbers() {
        Long projectId = 9003L;
        project(projectId, QlzgProjectStatusEnum.MATERIAL.getStatus());

        // 🔴 这就是被修掉的那个 bug 的【精确】触发序列，不需要多线程：
        //    旧写法在 prepare 里 SELECT MAX(序号) + 1，而被数的那份状态（资料行）
        //    要到 confirm 才写 —— 于是第一次 prepare 读到 MAX=0 发出 -1，
        //    第二次 prepare 仍然读到 MAX=0，也发出 -1。两次拖拽在时间线上并成一批，
        //    而 idx_project_batch 不是唯一键，数据库不拦、日志不报。
        //    单线程顺序执行就足以复现，因为「中间没有 confirm」才是关键，不是「同时」
        String first = prepare(projectId, "第一次拖拽.pdf").getUploadBatchNo();
        String second = prepare(projectId, "第二次拖拽.pdf").getUploadBatchNo();

        assertEquals(noGenerator.formatUploadBatchNo(projectId, LocalDate.now(), 1), first);
        assertEquals(noGenerator.formatUploadBatchNo(projectId, LocalDate.now(), 2), second,
                "第二次 prepare 拿到的号与第一次相同（" + first + "）—— 发号又退回到读 MAX 了");
        assertFalse(first.equals(second), "两次拖拽拿到了同一个批次号：" + first);
    }

    @Test
    @DisplayName("🔴 6 个线程同时 prepare —— 6 个批次号必须互不相同")
    void concurrentPreparesNeverShareABatchNumber() throws Exception {
        Long projectId = 9004L;
        project(projectId, QlzgProjectStatusEnum.MATERIAL.getStatus());

        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<String>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    // 🔴 两个 ThreadLocal 都得自己带，一个都不能少：
                    //    租户上下文（TenantDatabaseInterceptor 的 getRequiredTenantId 会抛）
                    //    与登录用户（validateWritable 要把它与 session.userId 比对）
                    TenantContextHolder.setTenantId(TENANT_ID);
                    login();
                    ready.countDown();
                    go.await();
                    try {
                        return prepare(projectId, "并发-" + index + ".pdf").getUploadBatchNo();
                    } finally {
                        TenantContextHolder.clear();
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            assertTrue(ready.await(30, TimeUnit.SECONDS), "6 个线程没能全部就绪");
            go.countDown();

            Set<String> numbers = new LinkedHashSet<>();
            for (Future<String> future : futures) {
                numbers.add(future.get(60, TimeUnit.SECONDS));
            }
            assertEquals(threads, numbers.size(),
                    "🔴 并发 prepare 发出了重复的批次号 " + numbers + " —— 这 " + threads
                            + " 次拖拽在资料面板的时间线上会并成一批，"
                            + "「补了几次、每次是哪天」这件事就此不可查，而数据库不会拦");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("🔴 Redis 计数器丢了之后，库里已落库的 MAX 把它抬回去 —— 已用过的号不会被重发")
    void dbMaxRaisesTheFloorAfterTheRedisCounterIsLost() {
        Long projectId = 9005L;
        project(projectId, QlzgProjectStatusEnum.MATERIAL.getStatus());

        // 库里已经有「第 5 批」，但 Redis 计数器是空的（清库 / 换实例）
        QlzgMaterialDO landed = new QlzgMaterialDO();
        landed.setProjectId(projectId);
        landed.setFileId(4001L);
        landed.setFileName("早已落库.pdf");
        landed.setFileSize(10L);
        landed.setUploadBatchNo(noGenerator.formatUploadBatchNo(projectId, LocalDate.now(), 5));
        materialMapper.insert(landed);
        flushBatchNoCounters();

        String next = prepare(projectId, "清库之后的第一批.pdf").getUploadBatchNo();
        assertEquals(noGenerator.formatUploadBatchNo(projectId, LocalDate.now(), 6), next,
                "🔴 地板没起作用：Redis 计数器丢失后从 1 重新开始，"
                        + "于是「第 5 批」会被再发一次 —— 而重号是这一列唯一要防的事");
    }

    /** 模拟 Redis 清库：只删批次号预留计数器，不动别的 key */
    private void flushBatchNoCounters() {
        Set<String> keys = stringRedisTemplate.keys(QlzgRedisKeyConstants.MATERIAL_BATCH_NO_SEQ + "*");
        if (keys != null && !keys.isEmpty()) {
            stringRedisTemplate.delete(keys);
        }
    }

    // ==================== #38 断言 ③：缺件检测是查询期计算 ====================

    @Test
    @DisplayName("#38③ 只传第 1 批（3 份）—— 缺件面板立刻报「应有 12、已到 3、缺 9」")
    void missingItemPanelIsComputedAtQueryTime() {
        Long projectId = 9006L;
        project(projectId, QlzgProjectStatusEnum.INIT.getStatus());
        when(categoryService.getMaterialChecklist(CATEGORY_CODE))
                .thenReturn(JsonUtils.parseArray(CHECKLIST_JSON, QlzgMaterialChecklistItem.class));

        // 第 1 批：3 份，各自归到 3 个不同的清单项上
        List<Long> materialIds = new ArrayList<>(3);
        String[] codes = {"ENTRUST_CONTRACT", "OWNERSHIP_CERT", "SURVEY_PHOTO"};
        for (int i = 0; i < codes.length; i++) {
            String fileName = "第1批-" + i + ".pdf";
            materialIds.add(relayOne(projectId, fileName, contentOf(fileName)).getMaterialId());
        }
        // 🔴 classify 一次只能归到【一个】清单项（理由见 QlzgMaterialClassifyReqVO 的注释），
        //    所以 3 份要调 3 次。这不是测试写得啰嗦，是接口的语义就是这样
        for (int i = 0; i < codes.length; i++) {
            Integer updated = materialService.classifyMaterials(
                    classifyReq(List.of(materialIds.get(i)), QlzgMaterialCategoryEnum.OTHER.getCategory(), codes[i]));
            assertEquals(1, updated, "归类 " + codes[i] + " 时更新的行数不是 1");
        }

        QlzgMaterialMissingRespVO missing = materialService.getMissingItems(projectId);
        assertEquals(12, missing.getRequiredItemCount(), "清单 12 项全部 required:true，应有项数就是 12");
        assertEquals(3, missing.getArrivedItemCount(), "已到 3 项");
        assertEquals(9, missing.getMissingItems().size(), "缺 9 项");
        assertEquals(12, missing.getArrivedItemCount() + missing.getMissingItems().size(),
                "🔴 三个数必须自洽：arrivedItemCount 是【减】出来的，不是数出来的，"
                        + "否则「已有 3、缺 9、共 12」在缺件面板上就会对不上");

        // 🔴 人工归类的置信度必须是 NULL：写着 1.0000 会让 M1 的抽样复核
        //    把「人的判断」当成「模型的判断」去复核，而两个数在库里都合法、没有任何机制发现矛盾
        for (Long materialId : materialIds) {
            QlzgMaterialDO material = materialMapper.selectById(materialId);
            assertEquals(QlzgClassifySourceEnum.MANUAL.getSource(), material.getClassifySource());
            assertNull(material.getClassifyConfidence(),
                    "classify_source = MANUAL 而 classify_confidence 有值，两列自相矛盾");
        }

        // 🔴 删掉一份，缺件立刻从 9 变成 10 —— 证明它是查询期算的，
        //    不是一个会过期的物化副本（V4 在资料行上放过 missing_flag，那就是副本）
        materialService.deleteMaterial(materialIds.get(0));
        QlzgMaterialMissingRespVO afterDelete = materialService.getMissingItems(projectId);
        assertEquals(12, afterDelete.getRequiredItemCount());
        assertEquals(2, afterDelete.getArrivedItemCount(), "删掉一份资料之后已到项数没有立刻跟着变");
        assertEquals(10, afterDelete.getMissingItems().size());
    }

    // ==================== #38 断言 ④：定稿后补料的披露 ====================

    @Test
    @DisplayName("#38④ 定稿之后再传一份 —— 披露块自动出现「1 份资料于定稿后补充取得」")
    void postFinalizeUploadShowsUpInTheDisclosure() {
        Long projectId = 9007L;
        project(projectId, QlzgProjectStatusEnum.SIGNED.getStatus());

        LocalDateTime beforeFinalize = LocalDateTime.of(2026, 10, 20, 10, 0, 0);
        LocalDateTime finalizedAt = LocalDateTime.of(2026, 10, 25, 12, 0, 0);
        LocalDateTime afterFinalize = LocalDateTime.of(2026, 10, 26, 9, 30, 0);

        Long first = relayOne(projectId, "定稿前-1.pdf", contentOf("定稿前-1.pdf")).getMaterialId();
        Long second = relayOne(projectId, "定稿前-2.pdf", contentOf("定稿前-2.pdf")).getMaterialId();
        // 🔴 显式把 create_time 挪到固定的过去，不依赖「测试跑的那一刻」与 finalizedAt 的先后：
        //    靠真实时钟的话，本测试会在 2026-10-25 之前【永远失败】、之后【永远通过】，
        //    而失败信息看起来像是披露逻辑坏了
        backdate(first, beforeFinalize);
        backdate(second, beforeFinalize);

        Long third = relayOne(projectId, "定稿后补的.pdf", contentOf("定稿后补的.pdf")).getMaterialId();
        backdate(third, afterFinalize);

        List<QlzgMaterialDO> postFinalize = materialService.getPostFinalizeMaterials(projectId, finalizedAt);
        assertEquals(1, postFinalize.size(),
                "判据是 create_time > finalized_at，定稿前的 2 份不该出现在这里");
        assertEquals(third, postFinalize.get(0).getId());

        QlzgMaterialDisclosureBuilder.Disclosure disclosure =
                disclosureBuilder.build(finalizedAt, postFinalize);
        assertNotNull(disclosure, "有定稿后补料却没有生成披露块");
        assertEquals(1, disclosure.getMaterialCount());
        assertTrue(disclosure.getFactText().contains("下列 1 份资料于定稿后补充取得"),
                "披露正文与 §11.1.1 给的范本对不上：" + disclosure.getFactText());
        assertTrue(disclosure.getFactText().contains("本报告定稿日为 2026-10-25"),
                "披露正文里没有定稿日：" + disclosure.getFactText());

        // 🔴 定稿时刻拿不到就不许生成披露：「没拿到定稿时间所以不披露」与
        //    「本项目没有定稿后补料」在报告里是同一句话，而前一句是错的
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> materialService.getPostFinalizeMaterials(projectId, null));
        assertTrue(ex.getMessage().contains("finalizedAt"), ex.getMessage());
    }

    // ==================== #12：计量与业务同事务，两个方向 ====================

    @Test
    @DisplayName("#12 方向 A：业务回滚 —— 计量行也跟着不存在，抽取任务也没被派发")
    void businessRollbackTakesTheMeteringRowWithIt() {
        Long projectId = 9008L;
        // 🔴 状态必须是 INIT：只有从 INIT 才会推项目状态，而「推状态」正是本测试要炸的那一步
        project(projectId, QlzgProjectStatusEnum.INIT.getStatus());
        seedReusableFile(projectId, "秒传源.pdf", REUSED_SHA256, REUSED_FILE_ID, 4096L);
        stubVisibleFile(REUSED_FILE_ID, 4096L);

        doThrow(new IllegalStateException("推进项目状态失败"))
                .when(projectService).updateProjectStatus(anyLong(), anyString());

        QlzgMaterialPrepareRespVO prepared = prepareWithSha256(projectId, "秒传副本.pdf", REUSED_SHA256);
        assertTrue(prepared.getItems().get(0).getDedup(), "秒传没命中，本测试的前提不成立");

        QlzgMaterialConfirmReqVO reqVO = new QlzgMaterialConfirmReqVO();
        reqVO.setToken(prepared.getItems().get(0).getReuseToken());
        assertThrows(IllegalStateException.class, () -> materialService.confirmUpload(reqVO));

        // 🔴 资料行与计量行【一起】没了。业务插在计量之前，
        //    所以「资料行没了」单独看不能证明什么 —— 计量行也没了才说明是同一笔事务回滚
        assertEquals(1, materialMapper.selectListByProjectId(projectId).size(),
                "回滚之后资料行还在（那 1 行是本测试自己种的秒传源）");
        assertTrue(meteringRows().isEmpty(), "业务回滚了，计量行却留下来了 —— 两者不在同一个事务里");

        // 🔴 这一条同时证明 @EnableTransactionManagement 真的生效了：
        //    没有事务时 dispatchExtractAfterCommit 会走「立即派发」那一支，
        //    于是这里会看到一次对一个【已被回滚、根本不存在】的资料编号的派发 ——
        //    worker 线程 selectById 拿不到行，记一条「资料不存在，跳过抽取」就返回了
        verify(extractService, never()).dispatchAsync(any());
    }

    @Test
    @DisplayName("#12 方向 B：计量写失败 —— 资料行也跟着不存在（反之亦然）")
    void meteringFailureTakesTheBusinessRowWithIt() {
        Long projectId = 9009L;
        project(projectId, QlzgProjectStatusEnum.INIT.getStatus());

        // 🔴 抓手是 FileUsageApiImpl#resolveStorageKind：config 查不到时它【抛】，
        //    不静默落一个默认介质。而它抛在 materialMapper.insert 之后 ——
        //    正好是「计量失败但业务已成功」那个状态
        when(fileConfigService.getFileConfig(any())).thenReturn(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> relayOne(projectId, "计量写不进去.pdf", contentOf("计量写不进去.pdf")));
        assertTrue(ex.getMessage().contains("计量流水无法解析存储介质"), ex.getMessage());

        assertTrue(materialMapper.selectListByProjectId(projectId).isEmpty(),
                "🔴 计量写失败了，资料行却留下来了 —— 那就是「资料收进来了、账上没这一笔」，"
                        + "永久免费且无痕，正是 §11.14.1 纪律 ① 要防的那件事");
        assertTrue(meteringRows().isEmpty());
        verify(extractService, never()).dispatchAsync(any());
    }

    // ==================== 秒传与项目状态 ====================

    @Test
    @DisplayName("🔴 秒传命中也要落一行计量，bytes = 0 —— 少这一行的表现是账单对得上、审计对不上")
    void dedupHitStillWritesAMeteringRowWithZeroBytes() {
        Long projectId = 9010L;
        project(projectId, QlzgProjectStatusEnum.MATERIAL.getStatus());
        seedReusableFile(projectId, "秒传源.pdf", REUSED_SHA256, REUSED_FILE_ID, 8192L);
        stubVisibleFile(REUSED_FILE_ID, 8192L);

        QlzgMaterialPrepareRespVO prepared = prepareWithSha256(projectId, "秒传副本.pdf", REUSED_SHA256);
        QlzgMaterialPrepareRespVO.Item item = prepared.getItems().get(0);
        assertTrue(item.getDedup());
        assertNotNull(item.getReuseToken());
        assertNull(item.getUploadUrl(), "秒传命中不该再下发直传地址");
        // 🔴 fileId 一旦到了前端手里，confirm 就可以拿任意一个 id 来，
        //    而「把 A 项目的文件挂到 B 项目」这件事两边都不报错
        assertFalse(JsonUtils.toJsonString(item).contains("fileId"),
                "prepare 的响应里泄露了 fileId，前端就此拿到一个可伪造的把手");

        QlzgMaterialConfirmReqVO reqVO = new QlzgMaterialConfirmReqVO();
        reqVO.setToken(item.getReuseToken());
        QlzgMaterialConfirmRespVO confirmed = materialService.confirmUpload(reqVO);
        assertTrue(confirmed.getDedup());
        // 🔴 字节数取自 infra_file.size（服务端登记值），不取 prepare 时前端声明的 declaredSize：
        //    声明值能被改成 0 来逃计量，而这个逃法不报错、不留日志
        assertEquals(8192L, confirmed.getFileSize());

        List<FileUsageLogDO> usages = meteringRows();
        assertEquals(1, usages.size(), "秒传命中也必须落一行计量");
        FileUsageLogDO usage = usages.get(0);
        assertEquals(0L, usage.getBytes(), "秒传没有传输发生，bytes 记 0");
        assertEquals(FileUsageMeterKindEnum.RELAY.getMeterKind(), usage.getMeterKind());
        assertEquals(REUSED_FILE_ID, usage.getFileId());
        assertEquals(confirmed.getMaterialId(), usage.getBizId());
    }

    // ==================== 直传确认：第三条计量路径 ====================

    @Test
    @DisplayName("🔴 直传确认记 RELAY 而不是 INTENT——那一行没有 presign_id，标 INTENT 就永远停在「暂估」")
    void directUploadConfirmIsRelayBecauseNothingWillEverReconcileIt() {
        Long projectId = 9013L;
        project(projectId, QlzgProjectStatusEnum.MATERIAL.getStatus());
        // 🔴 这一支只有主存储签得出预签名时才走得到。setUp 里那句 thenThrow 是 LOCAL 存储的常态
        //    （私有化部署的默认形态），本方法要的是另一支：配上 S3 兼容存储之后浏览器直传
        FilePresignedUrlRespDTO presigned = new FilePresignedUrlRespDTO();
        presigned.setConfigId(CONFIG_ID);
        presigned.setPath("qlzg/material/9013/直传确认.pdf");
        presigned.setUrl("https://oss.example.com/" + presigned.getPath());
        presigned.setUploadUrl(presigned.getUrl() + "?X-Amz-Signature=deadbeef");
        // ⚠️ 必须用 doReturn：setUp 里这一个方法已经被 stub 成 thenThrow，
        //    再写 when(fileApi.presignPutUrl(...)) 会【真的调一次】那个 mock，当场就把异常抛出来
        doReturn(presigned).when(fileApi).presignPutUrl(anyString(), anyString());
        // HEAD 出来的才是权威值：prepare 时前端声明的 declaredSize 能被改成 0 来逃计量
        when(fileApi.getFileSize(anyLong(), anyString())).thenReturn(654_321L);
        when(fileApi.registerFile(any())).thenReturn(fileIdSeq.incrementAndGet());

        QlzgMaterialPrepareRespVO.Item item = prepare(projectId, "直传确认.pdf").getItems().get(0);
        assertNotNull(item.getUploadUrl(), "本方法要走的就是直传那一支，uploadUrl 为空说明降级成中转了");

        QlzgMaterialConfirmReqVO reqVO = new QlzgMaterialConfirmReqVO();
        reqVO.setToken(item.getUploadToken());
        assertEquals(654_321L, materialService.confirmUpload(reqVO).getFileSize());

        List<FileUsageLogDO> usages = meteringRows();
        assertEquals(1, usages.size());
        FileUsageLogDO usage = usages.get(0);
        assertEquals(FileUsageActionEnum.UPLOAD.getAction(), usage.getAction());
        assertEquals(FileUsageDirectionEnum.IN.getDirection(), usage.getDirection());
        assertEquals(654_321L, usage.getBytes(), "记的是 HEAD 出来的字节数，不是前端声明的那个");
        // 🔴 本方法存在的全部理由：INTENT 的语义是「等 T+1 对账回填 actual_bytes」，
        //    而对账 Job 只捞 presign_id IS NOT NULL 的行（PUT 签发不落计量行，也就没有这个号），
        //    所以标成 INTENT 的这一行【永远不在对账范围内】——
        //    账单上「上行流量」恒显示暂估，而客户手上那份 OSS 账单是对得上的：
        //    我们把自己量出来的精确值说成了估算值，且没有任何一处报错
        assertEquals(FileUsageMeterKindEnum.RELAY.getMeterKind(), usage.getMeterKind());
        assertNull(usage.getPresignId(), "上传这一侧压根没有 presign_id，这正是它不能标 INTENT 的原因");
        assertNull(usage.getActualBytes(), "RELAY 的 bytes 当场就是准的，第二列只能由对账 Job 回填");
    }

    @Test
    @DisplayName("🔴 项目状态只从 INIT 往前推一档 —— 不许把 SURVEY 拽回 MATERIAL")
    void projectStatusOnlyMovesForwardFromInit() {
        Long initProject = 9011L;
        project(initProject, QlzgProjectStatusEnum.INIT.getStatus());
        relayOne(initProject, "立项后第一份.pdf", contentOf("立项后第一份.pdf"));
        verify(projectService).updateProjectStatus(initProject, QlzgProjectStatusEnum.MATERIAL.getStatus());

        // 🔴 资料可以在任何阶段补进来（定稿后补料正是 R28 要披露的），
        //    把已经查勘过的项目拽回 MATERIAL 等于抹掉「已经查勘过了」这个事实
        Long surveyProject = 9012L;
        project(surveyProject, QlzgProjectStatusEnum.SURVEY.getStatus());
        relayOne(surveyProject, "查勘阶段补的一份.pdf", contentOf("查勘阶段补的一份.pdf"));
        verify(projectService, never()).updateProjectStatus(surveyProject, QlzgProjectStatusEnum.MATERIAL.getStatus());
    }

    // ==================== 辅助 ====================

    private static final String REUSED_SHA256 = sha256Of("被复用的那份文件");
    private static final Long REUSED_FILE_ID = 4242L;

    /** 装一个登录用户。{@code validateWritable} 要拿它与 {@code session.userId} 比对 */
    private static void login() {
        LoginUser loginUser = new LoginUser();
        loginUser.setId(LOGIN_USER_ID);
        loginUser.setTenantId(TENANT_ID);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, List.of()));
    }

    /** 装一个项目。🔴 项目 Service 是 Mock，所以库里不需要真的有 qlzg_project 行 */
    private QlzgProjectDO project(Long projectId, String status) {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(projectId);
        project.setProjectNo("PJ-TEST-" + projectId);
        project.setStatus(status);
        project.setCategoryCode(CATEGORY_CODE);
        project.setIsStatutory(true);
        when(projectService.validateProjectModifiable(projectId)).thenReturn(project);
        when(projectService.validateProjectExists(projectId)).thenReturn(project);
        when(projectService.getProjectMap(any())).thenReturn(Map.of(projectId, project));
        return project;
    }

    /** 往库里种一份「内容相同、文件还在」的资料，让下一次 prepare 秒传命中 */
    private void seedReusableFile(Long projectId, String fileName, String sha256, Long fileId, long size) {
        QlzgMaterialDO seed = new QlzgMaterialDO();
        seed.setProjectId(projectId);
        seed.setFileId(fileId);
        seed.setFileName(fileName);
        seed.setFileSize(size);
        seed.setSha256(sha256);
        materialMapper.insert(seed);
    }

    private void stubVisibleFile(Long fileId, long size) {
        FileRespDTO visible = new FileRespDTO();
        visible.setId(fileId);
        visible.setConfigId(CONFIG_ID);
        visible.setSize(size);
        visible.setUrl("http://127.0.0.1:48080/admin-api/infra/file/" + CONFIG_ID + "/get/reused.pdf");
        // 🔴 秒传探测（findReusableFile）与 confirm 时的可见性复核（requireVisibleFile）
        //    问的是同一个接口，一个桩覆盖两处
        when(fileApi.getFileList(any())).thenReturn(List.of(visible));
    }

    private QlzgMaterialPrepareRespVO prepare(Long projectId, String... fileNames) {
        QlzgMaterialPrepareReqVO reqVO = new QlzgMaterialPrepareReqVO();
        reqVO.setProjectId(projectId);
        List<QlzgMaterialPrepareReqVO.File> files = new ArrayList<>(fileNames.length);
        for (String fileName : fileNames) {
            QlzgMaterialPrepareReqVO.File file = new QlzgMaterialPrepareReqVO.File();
            file.setFileName(fileName);
            file.setMimeType("application/pdf");
            file.setFileSize((long) contentOf(fileName).length);
            // 🔴 每份文件一个【确定性且互不相同】的摘要：同一个测试里重名会让第二次 prepare
            //    秒传命中，于是它拿到的是 reuseToken 而不是 uploadToken，relay 那一步会报令牌失效
            file.setSha256(sha256Of(fileName));
            files.add(file);
        }
        reqVO.setFiles(files);
        return materialService.prepareUpload(reqVO);
    }

    private QlzgMaterialPrepareRespVO prepareWithSha256(Long projectId, String fileName, String sha256) {
        QlzgMaterialPrepareReqVO reqVO = new QlzgMaterialPrepareReqVO();
        reqVO.setProjectId(projectId);
        QlzgMaterialPrepareReqVO.File file = new QlzgMaterialPrepareReqVO.File();
        file.setFileName(fileName);
        file.setMimeType("application/pdf");
        file.setSha256(sha256);
        reqVO.setFiles(List.of(file));
        return materialService.prepareUpload(reqVO);
    }

    /** prepare 一份并走服务端中转把它传完，返回 confirm 的结果 */
    private QlzgMaterialConfirmRespVO relayOne(Long projectId, String fileName, byte[] content) {
        QlzgMaterialPrepareRespVO prepared = prepare(projectId, fileName);
        QlzgMaterialPrepareRespVO.Item item = prepared.getItems().get(0);
        assertFalse(Boolean.TRUE.equals(item.getDedup()),
                "本测试要的是真上传，却秒传命中了（文件名 " + fileName + " 与库里的某份重名？）");
        return relay(item, fileName, content);
    }

    /**
     * 一次拖拽 N 份：prepare 一把拿到 N 个令牌，再逐份走服务端中转传完
     *
     * <p>🔴 与 {@link #relayOne} 的差别<b>正是</b>「批次」这个测试要断言的东西：
     * relayOne 每份都单独 prepare 一次，于是 N 份就是 N 个批次号。
     * 拿它去测「3 批 6 份」会数出 6 个批次 —— 而那个 6 是测试自己造出来的，
     * 跟被测代码一点关系都没有，改对了也照样红。
     */
    private void relayBatch(Long projectId, String... fileNames) {
        QlzgMaterialPrepareRespVO prepared = prepare(projectId, fileNames);
        assertEquals(fileNames.length, prepared.getItems().size(), "prepare 应当逐文件返回一项");
        for (int i = 0; i < fileNames.length; i++) {
            QlzgMaterialPrepareRespVO.Item item = prepared.getItems().get(i);
            assertEquals(i, item.getIndex(), "items 的顺序必须与请求里的 files 一一对应");
            assertFalse(Boolean.TRUE.equals(item.getDedup()),
                    "本测试要的是真上传，却秒传命中了（文件名 " + fileNames[i] + " 与库里的某份重名？）");
            relay(item, fileNames[i], contentOf(fileNames[i]));
        }
    }

    private QlzgMaterialConfirmRespVO relay(QlzgMaterialPrepareRespVO.Item item, String fileName, byte[] content) {
        assertNull(item.getUploadUrl(), "当前主存储不支持预签名，uploadUrl 应当为空、前端据此改走中转");
        assertNotNull(item.getUploadToken());
        return materialService.uploadRelay(item.getUploadToken(),
                new MockMultipartFile("file", fileName, "application/pdf", content));
    }

    private QlzgMaterialClassifyReqVO classifyReq(List<Long> ids, String category, String checklistItemCode) {
        QlzgMaterialClassifyReqVO reqVO = new QlzgMaterialClassifyReqVO();
        reqVO.setIds(ids);
        reqVO.setCategory(category);
        reqVO.setChecklistItemCode(checklistItemCode);
        return reqVO;
    }

    private void backdate(Long materialId, LocalDateTime createTime) {
        materialMapper.update(null, new LambdaUpdateWrapper<QlzgMaterialDO>()
                .set(QlzgMaterialDO::getCreateTime, createTime)
                .eq(QlzgMaterialDO::getId, materialId));
    }

    private List<FileUsageLogDO> meteringRows() {
        return fileUsageLogMapper.selectList(new QueryWrapper<FileUsageLogDO>().orderByAsc("id"));
    }

    private static byte[] contentOf(String fileName) {
        // 🔴 内容里带上文件名，让每份文件的字节数不同：
        //    6 份文件字节数全一样时，「计量总字节数对得上」这条断言就分不清
        //    是 6 行各记了一次、还是 1 行记了 6 倍
        return ("启凌智估单元测试内容：" + fileName).getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256Of(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }
    }

}
