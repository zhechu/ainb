package cn.enlev.ainb.module.qlzg.service.template;

import cn.hutool.core.util.IdUtil;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.framework.file.core.utils.FilePathUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgReviewRuleMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_CHANGE_NOTE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_CURRENT_VERSION_INCONSISTENT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_DELETE_HAS_PUBLISHED_VERSION;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_MAPPING_EDIT_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PLACEHOLDER_NOT_CLOSED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PLATFORM_NOT_EDITABLE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgTemplateDesignServiceImpl} 的测试 —— §11.17.5 / §11.17.7 / §11.17.8
 *
 * <h3>🔴 闸 B 的判定<b>不在这里重测</b>，这里测的是「闸的结论被怎么用」</h3>
 * 三道校验本身由 {@code QlzgTemplateGateBTest} 钉着，自动映射的五条规则由
 * {@code QlzgTemplateAutoMapperTest} 钉着。本文件钉的是<b>落地时</b>的那几条，
 * 而它们的共同点是「代码全绿、库里却是错的」：
 * <ul>
 * <li>发布把三处写放进<b>一个事务</b>，并且事务里<b>对一次账</b>；</li>
 * <li>发布<b>失败</b>时把结论写回草稿行 —— 否则面板说通过、点发布说不通过；</li>
 * <li>被校验的那一份字节<b>就是</b>被发布的那一份字节。
 *     🔴 两条路径的判据<b>不同</b>，别互相抄：{@code parseDocx} 收的是调用方那个数组本身，
 *     所以能 {@code assertSame}；{@code publish} 的字节是 {@code readBytes} 从
 *     {@code InputStream} 里 {@code IoUtil.readBytes} 出来的<b>新数组</b>，
 *     同一个对象这句话在这里<b>永远不成立</b>，只能 {@code assertArrayEquals}。
 *     两者钉的是同一件事：扫描过的文档被 {@code TemplateResolver} 就地改写过，
 *     序列化回去的就不是评估师那一份了；</li>
 * <li>回滚<b>递增</b>版本号、<b>永远</b>要变更说明、<b>不带</b>样例渲染件；</li>
 * <li>平台公共模板<b>不可改行</b>，但<b>可预览可复制</b>（§11.17.4 来源 ③「要做得最顺」）。</li>
 * </ul>
 *
 * <h3>🔴 为什么是纯 Mockito 而不是 {@code BaseDbUnitTest}</h3>
 * 这里要断言的是<b>写了几次、每次写了什么、顺序对不对</b>，而不是「行落库了没有」。
 * H2 上跑的话 {@code switchCurrent} 那一条 {@code SET is_current = (id = ?)} 与
 * 事务回滚的语义都要另建一套夹具，而真正会出错的地方（漏一次 UPDATE、
 * 对账那一句被删掉）用 {@code verify} 一行就钉住了。
 * 库级的那一份归 {@code WorkModeM0IT}（I4-f）。
 *
 * <h3>🔴 两个 Mapper 的查询方法全是 {@code default} 接口方法，Mockito <b>不会</b>执行它们的实现</h3>
 * 所以每一个都要显式打桩，一个也不会「碰巧」走进 {@code TenantUtils.executeIgnore}。
 * 这反倒让本测试能钉住一件事：可见性判定<b>全在 Service 里</b>，
 * Mapper 只负责取行 —— 桩返回一行 {@code tenant_id = 0} 的平台行，
 * {@code validateEditable} 就必须拒，而 {@code requireVisible} 就必须放行。
 *
 * <h3>🔴 {@code insert} 的桩<b>必须回填编号</b></h3>
 * MyBatis-Plus 在真库里会把生成的主键写回实体，而 Mockito 不会。
 * 不回填的话 {@code version.getId()} 恒为 {@code null}，
 * 于是「三处写指向同一个版本行」这条断言会退化成 {@code null == null} —— 恒真，
 * 而把 {@code setCurrentVersionId(version.getId())} 整句删掉也照样绿。
 *
 * <h3>🔴 桩按「读路径 / 写路径」拆开，因为 {@code BaseMockitoUnitTest} 是 STRICT_STUBS</h3>
 * 一个多余的桩直接报错。而这里恰好有一批测试要在<b>写之前</b>就被拦下
 * （变更说明没填、闸没过、回滚到当前版），它们必须<b>不能</b>有写路径的桩 ——
 * 「桩不存在」本身就是「那条路没走」的一半证据，另一半是 {@code verify(never())}。
 *
 * <h3>🔴 夹具与另两份测试逐字相同</h3>
 * 同一个虚构品类。改一份必须改另两份，理由见 {@code QlzgTemplateGateBTest} 的类注释。
 *
 * @author 走进新时代
 */
class QlzgTemplateDesignServiceImplTest extends BaseMockitoUnitTest {

    private static final TypeReference<List<QlzgParamSchemaItem>> ITEM_LIST =
            new TypeReference<>() {
            };

    /**
     * 🔴 裸 {@link ObjectMapper}，与另两份测试同一个理由：
     * 夹具解析不该依赖那一份全局 mapper 被谁初始化过
     */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String PARAM_SCHEMA_JSON = """
            [
              {"key":"building_area","label":"建筑面积","type":"DECIMAL","scope":"SUBJECT_ATTR",
               "required":true,"unit":"㎡","scale":2,"range":{"min":1,"max":100000}},
              {"key":"cert_no","label":"不动产权证号","type":"STRING","scope":"SUBJECT_ATTR","required":true},
              {"key":"built_year","label":"建成年份","type":"INT","scope":"SUBJECT_ATTR","required":true},
              {"key":"usage","label":"规划用途","type":"ENUM","scope":"SUBJECT_ATTR","required":true,
               "options":["住宅","商业"]},
              {"key":"land_area","label":"土地面积","type":"DECIMAL","scope":"SUBJECT_ATTR",
               "required":false,"unit":"㎡","scale":2},
              {"key":"total_price","label":"评估总价","type":"DECIMAL","scope":"REPORT_FIELD",
               "required":true,"unit":"元","scale":2},
              {"key":"base_date","label":"评估基准日","type":"DATE","scope":"REPORT_FIELD","required":true},
              {"key":"capitalization_rate","label":"资本化率","type":"DECIMAL","scope":"PARAM",
               "required":true,"unit":"%","scale":4,"range":{"min":0.01,"max":0.30}}
            ]
            """;

    private static final String SECTION_SCHEMA_JSON = """
            {
              "schema_version":"FIXTURE-1.0",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S01","title":"委托人及其他报告使用人","level":1,"sort":10,"required":true,
                 "field_keys":["client_name","report_users"]},
                {"code":"S03","title":"评估对象和评估范围","level":1,"sort":30,"required":true,
                 "field_keys":["subject_desc","building_area","cert_no"]},
                {"code":"S05","title":"评估基准日","level":1,"sort":50,"required":true,
                 "field_keys":["base_date"]},
                {"code":"S07","title":"评估方法","level":1,"sort":70,"required":true,
                 "field_keys":["method_codes"],
                 "children":[
                   {"code":"S07-1","title":"市场比较法","level":2,"sort":71,"required":true,
                    "field_keys":["comparable_cases","comparison_result"]},
                   {"code":"S07-2","title":"收益法","level":2,"sort":72,"required":true,
                    "field_keys":["capitalization_rate","income_result"]}
                 ]},
                {"code":"S10","title":"评估结论","level":1,"sort":100,"required":true,
                 "field_keys":["total_price","amount_in_words"]},
                {"code":"S13","title":"资产评估报告日","level":1,"sort":130,"required":true,
                 "field_keys":["report_date"]},
                {"code":"S14","title":"评估专业人员签名与机构印章","level":1,"sort":140,"required":true,
                 "field_keys":["seal"]}
              ]
            }
            """;

    private static final Long TENANT = 88L;
    private static final Long TEMPLATE_ID = 500L;
    private static final Long STORED_FILE_ID = 11L;
    private static final String CATEGORY_CODE = "FIXTURE_CATEGORY";

    /**
     * 夹具章节树的版本号，逐字等于 {@link #SECTION_SCHEMA_JSON} 里那一行
     *
     * <p>🔴 文本块不能插值，所以两边各写一份，由
     * {@code 夹具的版本号常量与JSON里那一行相同} 钉住。
     * 漂开的后果不是静默的：{@code platformRow} 用它当「这一行跟得上今天的树」，
     * 常量一旦落后，重发判据的版本那一条就会对<b>每一个</b>夹具命中，
     * 于是「已存在就跳过」那一组用例全部变成「重发了一版」而红在一起 ——
     * 而红的地方离真因（一个夹具常量）很远
     */
    private static final String SECTION_SCHEMA_VERSION = "FIXTURE-1.0";

    /**
     * 「上一棵树」的版本号，只用于把重发判据的版本那一条打成真
     *
     * <p>🔴 它<b>刻意不与任何真实版本号同形</b>（生产的写法是
     * {@code RE_MORTGAGE_RES-1.0} / {@code -2.0}）：判据是 {@code Objects.equals}，
     * 不是「按前缀比大小」，写成 {@code FIXTURE-0.9} 就是为了让人一眼看出
     * 这里比的<b>只是相等</b> —— 谁要把它改成「新版本号更大才重发」，
     * 这个夹具仍然会过，而生产上「2.0 之后又回滚到 1.0」那一支会静默失效
     */
    private static final String OLDER_SECTION_SCHEMA_VERSION = "FIXTURE-0.9";

    /** 版本行 INSERT 之后拿到的编号，见类注释里「必须回填编号」那一段 */
    private static final Long NEW_VERSION_ID = 777L;

    /** 第一次上传（版本原件）拿到的编号，见 {@link #stubUpload()} */
    private static final long FIRST_UPLOAD_ID = 900L;

    /** 上一次生成炸在半路留下的那一个未发布空壳 */
    private static final Long CORPSE_ID = 1L;

    /** 平台公共模板那两行的编号：技术报告 / 结果报告 */
    private static final Long PLATFORM_TECHNICAL_ID = 1L;
    private static final Long PLATFORM_RESULT_ID = 2L;

    /** 删掉空壳之后重建出来的模板行编号，见 {@code insert} 的桩 */
    private static final Long REBUILT_ID = 800L;

    /** 见 {@link #setUpPresign()}：与请求值 300 刻意不同 */
    private static final int PRESIGNED_EXPIRE_SECONDS = 120;

    @Mock
    private QlzgTemplateMapper templateMapper;
    @Mock
    private QlzgTemplateVersionMapper templateVersionMapper;
    @Mock
    private QlzgCategoryService categoryService;
    @Mock
    private FileApi fileApi;
    @Mock
    private TransactionTemplate transactionTemplate;
    /**
     * 🔴 闸 B ② 的第二半要从规则表反推「哪些章节必须有位置」，公共模板工厂要从<b>同一批</b>规则
     * 反推「结果报告放哪几节」，所以 Service 里多了一个 Mapper 依赖。
     *
     * <p>🔴 本类<b>刻意不给它打桩</b>：不打桩时它返回 {@code null}，
     * 而 {@code QlzgRuleDemandedSections} 对 {@code null} 给一份空派生 ——
     * 于是闸 B 的那一道一个位置都不要求、工厂只按 §8.2 那份清单生成，
     * 两边仍然是<b>一致</b>的（这正是 #115 要的那个不变量），
     * 而本类那些与规则无关的用例不必各自解释一遍规则从哪来。
     * 规则那一半的行为由 {@code QlzgRuleDemandedSectionsTest} 与
     * {@code QlzgTemplateGateBTest} 的 ②-b 那组钉着。
     * ⚠️ 也<b>不能</b>用 {@code lenient()} 在 {@code @BeforeEach} 里统一打桩：
     * 那会让「忘了打桩」与「打桩了但没走到」长得一样，而前者才是本类大多数用例的真实状态
     */
    @Mock
    private QlzgReviewRuleMapper reviewRuleMapper;

    @InjectMocks
    private QlzgTemplateDesignServiceImpl service;

    @BeforeEach
    void setUpTenant() {
        TenantContextHolder.setTenantId(TENANT);
    }

    /**
     * 读取地址一律签得出来。这是<b>管道桩</b>，不是被测对象
     *
     * <p>🔴 必须 {@code lenient()}：本类大多数测试根本不走到签发那一步
     * （文件名消毒、可见性、闸 B、发布校验），STRICT_STUBS 会把它们全部报成
     * 「多余的桩」。而这里也不能按测试逐个补 —— 补漏一条的表现是
     * {@code FilePresignedGetRespDTO} 为 null，NPE 出现在离真正原因很远的地方。
     *
     * <p>🔴 有效期刻意填一个<b>与请求值不同</b>的数：infra 会把请求夹进
     * {@code [60, 300]}，而 RespVO 上必须填<b>实际生效值</b>。两处写成同一个数的话，
     * 「填了常量而不是回填响应」这个错就永远测不出来
     *
     * <p>🔴 {@code setPresigned(true)} 必须显式写：那个字段默认是 {@code false}
     * （朝安全一侧兜的），漏写这一句的话「透传 presigned」那条断言就永远为假、
     * 而它本该在 infra 忘了置位时变红
     */
    @BeforeEach
    void setUpPresign() {
        lenient().when(fileApi.presignGetUrl(anyString(), anyInt(), any()))
                .thenAnswer(invocation -> new FilePresignedGetRespDTO()
                        .setUrl("https://oss.example.com/signed/" + invocation.getArgument(0))
                        .setPresignId(IdUtil.fastSimpleUUID())
                        .setExpireSeconds(PRESIGNED_EXPIRE_SECONDS)
                        .setPresigned(true));
    }

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    // ==================== 文件名消毒 ====================

    @Test
    @DisplayName("safeFileName：路径分隔符、控制字符、.. 一律换成下划线，.docx 一定留着")
    void 文件名消毒() {
        // 🔴 这一段不需要任何桩，它是纯函数。而它守的是一件查不出来的事：
        //    名字里带 ../ 的话，一份模板能被写到 qlzg/template/ 【之外】，
        //    而在 S3 上那是另一个前缀，I6 的清理任务按前缀扫的时候整个漏掉它，
        //    那部分字节永远不入账也永远不回收
        assertEquals("template.docx", QlzgTemplateDesignServiceImpl.safeFileName(null));
        assertEquals("template.docx", QlzgTemplateDesignServiceImpl.safeFileName("   "));
        for (char illegal : "\\/:*?\"<>|".toCharArray()) {
            assertEquals("a_b.docx", QlzgTemplateDesignServiceImpl.safeFileName("a" + illegal + "b"),
                    "非法字符 " + illegal + " 必须被换成下划线");
        }
        assertEquals("a_b.docx", QlzgTemplateDesignServiceImpl.safeFileName("a\u0000b"),
                "控制字符会让 Content-Disposition 头非法，浏览器下载时表现为「文件名是一串乱码」");
        assertEquals("a_b.docx", QlzgTemplateDesignServiceImpl.safeFileName("a\u007fb"));
        assertEquals("a_b.docx", QlzgTemplateDesignServiceImpl.safeFileName("a..b"));

        // 已有扩展名时不重复追加，且大小写不敏感（评估师的 Word 存成 .DOCX 是常事）
        assertEquals("报告.docx", QlzgTemplateDesignServiceImpl.safeFileName("报告.docx"));
        assertEquals("报告.DOCX", QlzgTemplateDesignServiceImpl.safeFileName("报告.DOCX"));
        assertEquals("报告.docx", QlzgTemplateDesignServiceImpl.safeFileName("报告"));

        // 🔴🔴 从【尾部】截：从头部截会把 .docx 切掉，浏览器就把模板当 zip 下载，
        //    评估师拿到的是一个双击打不开的文件 —— 他会认为平台弄坏了他的模板
        String truncated = QlzgTemplateDesignServiceImpl.safeFileName("长".repeat(200));
        assertEquals(120, truncated.length());
        assertTrue(truncated.endsWith(".docx"), "截断之后扩展名必须还在");
    }

    // ==================== 可见性 ====================

    @Test
    @DisplayName("模板不存在：取不到行就报 TEMPLATE_NOT_EXISTS")
    void 模板不存在() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getTemplate(TEMPLATE_ID));

        assertEquals(TEMPLATE_NOT_EXISTS.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("getVersion 的可见性判在【模板行】上，不是版本行上")
    void getVersion的可见性判在模板行上() {
        // 🔴 版本行是自己关拦截查出来的（selectByIdAcrossTenants），所以它【一定】查得到。
        //    判定必须落在模板行上：只查版本行的话，
        //    传一个别家机构的版本编号就能读到它冻结的映射与章节树 —— 那是机构的执业底稿
        QlzgTemplateVersionDO version = new QlzgTemplateVersionDO();
        version.setId(900L);
        version.setTemplateId(999L);
        when(templateVersionMapper.selectByIdAcrossTenants(900L)).thenReturn(version);
        when(templateMapper.selectVisibleById(TENANT, 999L)).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.getVersion(900L));

        assertEquals(TEMPLATE_NOT_EXISTS.getCode(), ex.getCode());
        verify(templateMapper).selectVisibleById(TENANT, 999L);
    }

    @Test
    @DisplayName("平台公共模板不可改行，但可见")
    void 平台公共模板不可改行() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(platformTemplate());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.updateTemplate(TEMPLATE_ID, "改个名字", null, null));

        assertEquals(TEMPLATE_PLATFORM_NOT_EDITABLE.getCode(), ex.getCode());
        // 🔴 不只是「报错」，还要「一行都没写」：报错之后继续写的话，
        //    库里就多了一行改过的平台模板，而它对【每一个】机构生效
        verify(templateMapper, never()).updateById(any(QlzgTemplateDO.class));
        verify(templateMapper, never()).deleteById(anyLong());
    }

    // ==================== 建行与改行 ====================

    @Test
    @DisplayName("supports_mode 空清单当场拒，不当成「清掉」")
    void 档位清单为空当场拒() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.updateTemplate(TEMPLATE_ID, null, null, List.of()));

        assertTrue(ex.getMessage().contains("至少要有一档"),
                "报错要说出【为什么】，而不只是「参数不合法」：" + ex.getMessage());
        // 🔴 一份 supports_mode = [] 的模板任何档位都用不上，而成文那一侧的表现是
        //    「模板选择器里找不到它」—— 闸 B 还是 PASSED、发布也照样成功。
        //    静默写下去的话，评估师会去查品类、查权限、查前端缓存
        verify(templateMapper, never()).updateById(any(QlzgTemplateDO.class));
    }

    @Test
    @DisplayName("一个字段都没改时不发 UPDATE")
    void 一个字段都没改时不发更新() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());

        service.updateTemplate(TEMPLATE_ID, null, "  ", null);

        // 🔴 空串与全空白都算「没传」：前端把没碰过的输入框原样回传是常态，
        //    照着它发一条 UPDATE 会把 version_no 写成空串
        verify(templateMapper, never()).updateById(any(QlzgTemplateDO.class));
    }

    @Test
    @DisplayName("有版本行就不让删模板")
    void 有版本行就不让删() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());
        when(templateVersionMapper.selectListByTemplateId(TEMPLATE_ID))
                .thenReturn(List.of(version(1, true)));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.deleteTemplate(TEMPLATE_ID));

        assertEquals(TEMPLATE_DELETE_HAS_PUBLISHED_VERSION.getCode(), ex.getCode());
        // 🔴 版本行是【只增不改】的档案，而 qlzg_report 记的是 template_version_id。
        //    删掉模板行会让已出的报告指向一个查不到的模板，而那是一份法定报告的版式依据
        verify(templateMapper, never()).deleteById(anyLong());
    }

    // ==================== 解析与映射 ====================

    @Test
    @DisplayName("parseDocx 存的是【原样】那一份字节，不是扫过的那一份")
    void 解析存的是原样字节() throws Exception {
        byte[] uploaded = resultDocx();
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());
        stubCategory();
        stubFileLookup();
        stubUpload();

        service.parseDocx(TEMPLATE_ID, uploaded, "我的模板.docx");

        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        verify(fileApi).uploadFile(bytes.capture(), eq("我的模板.docx"),
                eq(QlzgTemplateDesignServiceImpl.DIRECTORY_PREFIX), anyString(), anyString());
        // 🔴🔴 assertSame 而不是 assertArrayEquals：扫描用的那份文档已经被
        //    TemplateResolver 就地改写过 run 结构，序列化回去的话评估师下载下来的
        //    不是他上传的那一份（加粗与倾斜会挪位置）。
        //    「同一个数组对象」是这件事唯一能被机器判定的说法
        assertSame(uploaded, bytes.getValue());
    }

    @Test
    @DisplayName("parseDocx 保留已有映射：评估师重新上传一次，四十条手工绑定不能全丢")
    void 解析保留已有映射() throws Exception {
        byte[] uploaded = docxOf("评估总价：{{total_price}}元。", "建筑面积：{{building_area}}㎡。");
        QlzgTemplateDO template = orgTemplate();
        // 🔴 已有映射里只手工绑了 total_price，docx 里还多出一个 building_area
        template.setFieldMapping(mapping(QlzgFieldMapping.of("{{total_price}}", "", "total_price",
                QlzgMappingBoundByEnum.MANUAL, true)).toMap());
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(template);
        stubCategory();
        stubFileLookup();
        stubUpload();

        service.parseDocx(TEMPLATE_ID, uploaded, null);

        QlzgFieldMapping saved = QlzgFieldMapping.fromMap(capturedTemplateUpdate().getFieldMapping());
        QlzgFieldMapping.Entry manual = saved.entryOf("{{total_price}}");
        assertEquals("total_price", manual.getFieldKey());
        assertEquals(QlzgMappingBoundByEnum.MANUAL.getBoundBy(), manual.getBoundBy(),
                "手工绑定不能被自动映射的第 ④ 条（相似度）覆盖掉 —— 那会静默撤销评估师的决定");
        // 🔴 新出现的那一处照常自动绑上：这是 §11.17.3 第 ① 条「≥90%」的来源
        assertEquals("building_area", saved.fieldKeyOf("{{building_area}}"));
    }

    @Test
    @DisplayName("saveMapping 传占位符【名字】而不是原文时当场报错，不静默忽略")
    void 保存映射传名字当场报错() throws Exception {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());
        stubFileLookup();
        stubStoredBytes(resultDocx());

        ServiceException ex = assertThrows(ServiceException.class, () -> service.saveMapping(
                TEMPLATE_ID,
                List.of(new QlzgTemplateDesignService.MappingEdit("total_price", "total_price",
                        null, null))));

        assertEquals(TEMPLATE_MAPPING_EDIT_UNKNOWN.getCode(), ex.getCode());
        // 🔴 静默忽略的表现是「保存成功、什么都没变」—— 而评估师刚刚做的正是他以为生效的那一件事
        verify(templateMapper, never()).updateById(any(QlzgTemplateDO.class));
    }

    @Test
    @DisplayName("确认与解绑靠字段组合区分：confirmed 非空且本来就绑着 = 确认，不是解绑")
    void 确认不是解绑() throws Exception {
        QlzgTemplateDO template = orgTemplate();
        template.setFieldMapping(mapping(
                QlzgFieldMapping.of("{{total_price}}", "", "total_price",
                        QlzgMappingBoundByEnum.AUTO_SIMILAR, false),
                QlzgFieldMapping.of("{{base_date}}", "", "base_date",
                        QlzgMappingBoundByEnum.MANUAL, true)).toMap());
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(template);
        stubCategory();
        stubFileLookup();
        stubStoredBytes(resultDocx());

        // ① fieldKey 空 + confirmed 非空 + 本来就绑着 → 【确认】
        service.saveMapping(TEMPLATE_ID, List.of(new QlzgTemplateDesignService.MappingEdit(
                "{{total_price}}", null, null, true)));
        // ② fieldKey 空 + confirmed 空 → 【解绑】，且带上原因
        service.saveMapping(TEMPLATE_ID, List.of(new QlzgTemplateDesignService.MappingEdit(
                "{{total_price}}", null, "这一处由委托方另行提供", null)));

        ArgumentCaptor<QlzgTemplateDO> captor = ArgumentCaptor.forClass(QlzgTemplateDO.class);
        verify(templateMapper, times(2)).updateById(captor.capture());
        List<QlzgTemplateDO> updates = captor.getAllValues();

        // 🔴🔴 最容易写错的就是这一条：先跑解绑分支的话，评估师点一下「确认」
        //    就把平台猜的那个键抹掉了，而界面显示的是「已保存」
        QlzgFieldMapping.Entry confirmed =
                QlzgFieldMapping.fromMap(updates.get(0).getFieldMapping()).entryOf("{{total_price}}");
        assertNotNull(confirmed.getFieldKey(), "确认不是解绑：字段键必须还在");
        assertEquals("total_price", confirmed.getFieldKey());
        assertTrue(confirmed.isConfirmed(), "确认之后闸 B 才不再报 SIMILAR_NOT_CONFIRMED");
        assertEquals(QlzgMappingBoundByEnum.AUTO_SIMILAR.getBoundBy(), confirmed.getBoundBy(),
                "确认不改变【怎么绑上的】：档案上要看得出这一处是平台猜的、人认了");

        QlzgFieldMapping.Entry unbound =
                QlzgFieldMapping.fromMap(updates.get(1).getFieldMapping()).entryOf("{{total_price}}");
        assertNull(unbound.getFieldKey(), "解绑要把字段键摘掉");
        assertEquals("这一处由委托方另行提供", unbound.getUnmappedReason(),
                "§11.17.3 第 ② 条：未映射不禁止发布，但必须留下原因 —— "
                        + "30 年后翻档案的人要能回答「当年为什么这一处是空的」");
    }

    // ==================== 预览 ====================

    @Test
    @DisplayName("预览不改任何行，而且平台公共模板也能预览")
    void 预览不改任何行() throws Exception {
        // 🔴 requireVisible 而不是 validateEditable：预览不改任何行，
        //    所以平台行也能预览 —— 而「复制之前先看看它渲出来长什么样」
        //    正是 §11.17.4 来源 ③ 的第一步
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(platformTemplate());
        stubCategory();
        stubFileLookup();
        stubStoredBytes(resultDocx());
        stubUpload();

        QlzgTemplateDesignResult.Preview preview = service.previewRender(TEMPLATE_ID);

        assertTrue(preview.closure().passed(), "样例渲染成功且无残留：" + preview.closure().findings());
        assertNotNull(preview.fileId(), "预览必须真渲染出一个文件（§11.17.3 第 ③ 条）");
        // 🔴🔴 预演的结论【不能】写回 placeholder_closure_status：那一列记的是
        //    「最近一次闸 B 的结论」，而预演每次的样例数据都是合成的。
        //    写回去的话，评估师点一次预览就把解析时那份 ①② 的结论覆盖掉了
        verify(templateMapper, never()).updateById(any(QlzgTemplateDO.class));
    }

    // ==================== 发布 ====================

    @Test
    @DisplayName("发布在一个事务里写三处，并且事务里对一次账")
    void 发布在一个事务里写三处并对账() throws Exception {
        stubPublish(resultDocx(), 0, NEW_VERSION_ID);

        QlzgTemplateDesignResult.Published published = service.publish(TEMPLATE_ID, null);

        assertEquals(1, published.versionNo());
        assertEquals(NEW_VERSION_ID, published.versionId());
        assertTrue(published.closure().passed());

        // ① INSERT 版本行：is_current 先写 false，由 switchCurrent 那一条 SQL 翻过来
        ArgumentCaptor<QlzgTemplateVersionDO> versionCaptor =
                ArgumentCaptor.forClass(QlzgTemplateVersionDO.class);
        verify(templateVersionMapper).insert(versionCaptor.capture());
        QlzgTemplateVersionDO version = versionCaptor.getValue();
        assertEquals(TEMPLATE_ID, version.getTemplateId());
        assertEquals(1, version.getVersionNo());
        assertEquals(FIRST_UPLOAD_ID, version.getFileId());
        assertFalse(version.getIsCurrent(),
                "先落 false：把当前版切过去是 switchCurrent 那【一条】SET is_current = (id = ?)，"
                        + "两条 SQL 之间被打断会留下零个或两个当前版");
        assertEquals(QlzgPlaceholderClosureStatusEnum.PASSED.getStatus(),
                version.getPlaceholderClosureStatus());
        assertEquals(SECTION_SCHEMA_VERSION, version.getSectionSchemaVersion());
        assertNotNull(version.getSectionSchemaSnapshot(), "版本行冻结的是【整棵树】，不是那三个键");
        assertNotNull(version.getFieldMappingSnapshot());
        assertNotNull(version.getSampleRenderFileId(), "③ 过了就有样例渲染件");
        assertNull(version.getChangeNote(), "第 1 版没有「改」，不逼评估师编一句「初始版本」");
        assertNotNull(version.getPublishedAt());

        // ② switchCurrent：新版置 1、旧版置 0
        verify(templateVersionMapper).switchCurrent(TEMPLATE_ID, NEW_VERSION_ID);

        // ③ UPDATE 模板行
        QlzgTemplateDO update = capturedTemplateUpdate();
        assertTrue(update.getIsPublished());
        assertEquals(NEW_VERSION_ID, update.getCurrentVersionId());
        assertEquals(version.getFileId(), update.getFileId(),
                "草稿行的 file_id 跟着切到版本原件：设计器下载到的必须就是发出去的那一份");

        // ④ 对账：current_version_id 与 is_current = 1 的那一行必须是同一行
        verify(templateVersionMapper).selectCurrentIdByTemplateId(TEMPLATE_ID);
    }

    @Test
    @DisplayName("被校验的那一份字节就是被发布的那一份字节")
    void 被校验的字节就是被发布的字节() throws Exception {
        byte[] stored = resultDocx();
        stubPublish(stored, 0, NEW_VERSION_ID);

        service.publish(TEMPLATE_ID, null);

        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        // 两次上传：版本原件 + 样例渲染件
        verify(fileApi, times(2)).uploadFile(bytes.capture(), anyString(), anyString(),
                anyString(), anyString());
        // 🔴 这里只能是 assertArrayEquals，理由见类注释：publish 的字节是
        //    readBytes 从流里读出来的新数组，assertSame 在这条路径上永远不成立。
        //    「逐字节相等」仍然是个真判据 —— 把扫描过的那份文档序列化回去，
        //    run 结构已经被 TemplateResolver 就地改写过，字节必然不同
        assertArrayEquals(stored, bytes.getAllValues().get(0));
        byte[] rendered = bytes.getAllValues().get(1);
        assertFalse(Arrays.equals(stored, rendered), "第二次上传的是渲染产物，不是原件");
        assertTrue(rendered.length > 0);
    }

    @Test
    @DisplayName("对账不一致就抛，让整个事务回滚")
    void 对账不一致整个事务回滚() throws Exception {
        // 🔴 switchCurrent 命中了、但当前版指向另一行 —— 那意味着 template_id 传错了，
        //    或者有人在本事务之外并发改了这个模板
        stubPublish(resultDocx(), 0, 555L);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.publish(TEMPLATE_ID, null));

        assertEquals(TEMPLATE_CURRENT_VERSION_INCONSISTENT.getCode(), ex.getCode());
        // 🔴 异常必须【逃出】回调：TransactionTemplate 见到它才回滚。
        //    在回调里 catch 掉的话，库里会留下「版本行已建、当前版指着别处」这个状态，
        //    而 QlzgReportServiceImpl#resolvePublishableVersion 那里只是 WARN —— 它是网，这里才是闸
        verify(transactionTemplate).execute(any());
        verify(templateVersionMapper).insert(any(QlzgTemplateVersionDO.class));
    }

    @Test
    @DisplayName("闸不通过时把结论写回【草稿行】，而且不建版本行、不上传任何文件")
    void 闸不通过时把结论写回草稿行() throws Exception {
        // 🔴 special_note 不在允许词表里（param_schema 没有、section_schema 没声明、也不是结构件）
        stubPublish(docxOf("评估总价：{{total_price}}元。", "评估基准日：{{base_date}}。",
                "特殊说明：{{special_note}}。"), 0, NEW_VERSION_ID, false);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.publish(TEMPLATE_ID, null));

        assertEquals(TEMPLATE_PLACEHOLDER_NOT_CLOSED.getCode(), ex.getCode());

        // 🔴 失败也要写回：不写的话设计器面板还停在解析那一次的 ①② 结论上（可能是 PASSED），
        //    评估师看见的是「面板说通过、点发布说不通过」，他会认为平台在跟他作对，
        //    而 §11.17.3 第 ② 条要的恰恰是「当场告诉他改哪里」
        QlzgTemplateDO verdict = capturedTemplateUpdate();
        assertEquals(TEMPLATE_ID, verdict.getId());
        assertEquals(QlzgPlaceholderClosureStatusEnum.FAILED.getStatus(),
                verdict.getPlaceholderClosureStatus());
        assertNotNull(verdict.getPlaceholderClosureDetail());
        assertNull(verdict.getIsPublished(), "写回结论【不等于】发布：这一列必须没被碰过");

        // 🔴 一次失败的发布【没有】版本行，也没有任何文件落到存储里。
        //    而写路径的桩在这条测试里【根本不存在】—— 走到了就是 Mockito 自己先红
        verify(templateVersionMapper, never()).insert(any(QlzgTemplateVersionDO.class));
        verify(fileApi, never()).uploadFile(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("第 1 版不要求变更说明")
    void 第一版不要求变更说明() throws Exception {
        stubPublish(resultDocx(), 0, NEW_VERSION_ID);

        assertEquals(1, service.publish(TEMPLATE_ID, null).versionNo());
        // 🔴 逼评估师为第 1 版编一句，他会写「初始版本」，
        //    而一句所有人都写同一句话的必填项等于没有这一项。
        //    所以第 1 版的 change_note 就是 NULL，不是空串也不是「初始版本」
        assertNull(capturedVersion().getChangeNote());
    }

    @Test
    @DisplayName("第 2 版起变更说明必填")
    void 第二版起变更说明必填() throws Exception {
        stubPublish(resultDocx(), 1, NEW_VERSION_ID, false);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.publish(TEMPLATE_ID, "  "));

        assertEquals(TEMPLATE_CHANGE_NOTE_REQUIRED.getCode(), ex.getCode());
        verify(templateVersionMapper, never()).insert(any(QlzgTemplateVersionDO.class));
    }

    @Test
    @DisplayName("声明了公章位不报错，但返回里要说一句（D15⑥）")
    void 声明公章位不报错但要说一句() throws Exception {
        stubPublish(docxOf("评估总价：{{total_price}}元。", "评估基准日：{{base_date}}。",
                "{{@seal_image}}"), 0, NEW_VERSION_ID);

        QlzgTemplateDesignResult.Published published = service.publish(TEMPLATE_ID, null);

        // 🔴 模板比功能活得久 —— 模板不能因为某个可选模块没装就作废。
        //    但也不能不吭声地留白：评估师导出报告发现公章没了，会认为是平台把他的模板弄坏了
        assertEquals(List.of("seal_image"), published.reserved());
        assertTrue(published.closure().passed(), "预留签章位是建议级，不阻断发布");
        assertEquals(1, published.closure().findings().size(),
                "整份模板只有那一条 SEAL_RESERVED 建议级明细");
    }

    // ==================== 回滚 ====================

    @Test
    @DisplayName("回滚【永远】要变更说明，不看版本号")
    void 回滚永远要变更说明() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());
        when(templateVersionMapper.selectMaxVersionNo(TEMPLATE_ID)).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.rollback(TEMPLATE_ID, 1, null));

        assertEquals(TEMPLATE_CHANGE_NOTE_REQUIRED.getCode(), ex.getCode());
        // 🔴 回滚是一次版式变更，档案上要看得出它是回滚而不是新排。
        //    publish 那条给第 1 版留了例外，这里刻意不留
        verify(templateVersionMapper, never()).insert(any(QlzgTemplateVersionDO.class));
    }

    @Test
    @DisplayName("回滚到当前版没有意义，当场拒")
    void 回滚到当前版没有意义() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());
        when(templateVersionMapper.selectMaxVersionNo(TEMPLATE_ID)).thenReturn(3);
        when(templateVersionMapper.selectListByTemplateId(TEMPLATE_ID))
                .thenReturn(List.of(version(3, true)));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.rollback(TEMPLATE_ID, 3, "退回第 3 版"));

        assertTrue(ex.getMessage().contains("已经是当前版"), ex.getMessage());
        // 🔴 放行的话版本号会白涨一版，而档案上多出一条内容完全相同的版本行 ——
        //    30 年后翻的人要一条条比对才知道那一版什么都没改
        verify(templateVersionMapper, never()).insert(any(QlzgTemplateVersionDO.class));
    }

    @Test
    @DisplayName("回滚递增版本号、复制冻结快照、不带样例渲染件、回执是 pending")
    void 回滚递增版本号且不带样例渲染件() throws Exception {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());
        when(templateVersionMapper.selectMaxVersionNo(TEMPLATE_ID)).thenReturn(3);
        QlzgTemplateVersionDO target = version(2, false);
        Map<String, Object> frozenMapping = resultMapping().toMap();
        target.setFieldMappingSnapshot(frozenMapping);
        target.setSectionSchemaSnapshot(Map.of("schema_version", "OLD-1.0"));
        target.setSectionSchemaVersion("OLD-1.0");
        target.setPlaceholderClosureStatus(QlzgPlaceholderClosureStatusEnum.PASSED.getStatus());
        target.setSampleRenderFileId(4444L);
        when(templateVersionMapper.selectListByTemplateId(TEMPLATE_ID))
                .thenReturn(List.of(version(3, true), target));
        stubFileLookup();
        stubStoredBytes(resultDocx());
        stubUpload();
        stubVersionInsert();
        stubTransaction();
        when(templateVersionMapper.switchCurrent(TEMPLATE_ID, NEW_VERSION_ID)).thenReturn(2);
        when(templateVersionMapper.selectCurrentIdByTemplateId(TEMPLATE_ID)).thenReturn(NEW_VERSION_ID);

        QlzgTemplateDesignResult.Published published =
                service.rollback(TEMPLATE_ID, 2, "第 3 版的表格排版错了，退回第 2 版");

        // 🔴🔴 只增不回退：回滚是「把历史版本的内容重新发布成一个新的当前版」，
        //    version_no 继续往上涨。把 version_no 设回去会让回滚这件事本身【不留痕迹】，
        //    而「谁把这个模板退回了哪一版」正是审计对象（§11.17.5 纪律 ③）
        assertEquals(4, published.versionNo());

        QlzgTemplateVersionDO created = capturedVersion();
        assertEquals(4, created.getVersionNo());
        assertEquals("第 3 版的表格排版错了，退回第 2 版", created.getChangeNote());
        assertEquals(frozenMapping, created.getFieldMappingSnapshot());
        assertEquals("OLD-1.0", created.getSectionSchemaVersion());
        assertEquals(QlzgPlaceholderClosureStatusEnum.PASSED.getStatus(),
                created.getPlaceholderClosureStatus(), "复制的是那一版【当年冻结】的结论");
        // 🔴 sample_render_file_id 留空：回滚不重跑 ③，所以没有新的样例渲染件。
        //    把历史版那一份的编号抄过来会让两版【共享一个文件】
        assertNull(created.getSampleRenderFileId());
        assertFalse(created.getIsCurrent());
        assertNotEquals(target.getFileId(), created.getFileId(),
                "回滚也把字节复制成一个【新文件】，与源版本不共享");

        // 🔴 草稿行的映射也要退回那一版的快照：否则设计器面板显示的是退回之前的绑定，
        //    而实际发布出去的是快照里那一份 —— 两处都对，但它们不是同一件事
        QlzgTemplateDO update = capturedTemplateUpdate();
        assertEquals(frozenMapping, update.getFieldMapping());
        assertEquals(NEW_VERSION_ID, update.getCurrentVersionId());

        // 🔴 回滚不重跑闸 B，所以没有一个「本次校验」可以回执
        assertEquals(QlzgPlaceholderClosureStatusEnum.PENDING, published.closure().status());
        assertTrue(published.reserved().isEmpty());
    }

    // ==================== 复制与平台预置 ====================

    @Test
    @DisplayName("从平台公共模板复制出来的是一份【草稿】，字节是一个【新文件】")
    void 复制出来的草稿带一个新文件编号() throws Exception {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(platformTemplate());
        stubFileLookup();
        stubStoredBytes(resultDocx());
        stubUpload();
        when(templateMapper.insert(any(QlzgTemplateDO.class))).thenAnswer(invocation -> {
            QlzgTemplateDO row = invocation.getArgument(0);
            row.setId(600L);
            return 1;
        });

        Long copied = service.copyTemplate(TEMPLATE_ID, "本机构的住宅抵押模板");

        assertEquals(600L, copied);
        ArgumentCaptor<QlzgTemplateDO> captor = ArgumentCaptor.forClass(QlzgTemplateDO.class);
        verify(templateMapper).insert(captor.capture());
        QlzgTemplateDO copy = captor.getValue();
        // 🔴 不与源共享 file_id：两份模板共用一个文件的话，
        //    「这一份的原件是哪个字节」就取决于谁先删
        assertEquals(FIRST_UPLOAD_ID, copy.getFileId());
        assertNotEquals(STORED_FILE_ID, copy.getFileId());
        // 🔴 复制出来的是草稿：机构必须自己点一次发布，那一次会重跑三道校验
        assertFalse(copy.getIsPublished());
        assertEquals(0, copy.getUsageCount());
        assertEquals(TENANT, copy.getOrgId(), "复制之后归属是【本机构】，不再是平台");
        assertEquals("本机构的住宅抵押模板", copy.getTemplateName());
        assertEquals(CATEGORY_CODE, copy.getCategoryCode());
        assertEquals(QlzgReportTypeEnum.RESULT.getType(), copy.getReportType());
    }

    @Test
    @DisplayName("平台公共模板已经存在就跳过，不覆盖字节（幂等）")
    void 平台公共模板已存在就跳过() {
        stubCategory();
        when(templateMapper.selectVisibleListByCategory(QlzgTemplateDO.TENANT_ID_PLATFORM,
                CATEGORY_CODE)).thenReturn(List.of(
                platformRow(1L, QlzgReportTypeEnum.TECHNICAL),
                platformRow(2L, QlzgReportTypeEnum.RESULT)));

        List<Long> created = service.generatePlatformPresets(CATEGORY_CODE);

        assertTrue(created.isEmpty());
        // 🔴 已经有机构在用的那份字节被换掉的话，
        //    他们下一份报告的版式会在【没有任何人操作】的情况下变化 ——
        //    而报告是按 template_version_id 冻结的，版式却对不上了
        verify(templateMapper, never()).insert(any(QlzgTemplateDO.class));
        verify(fileApi, never()).uploadFile(any(), any(), any(), any(), any());
    }

    /**
     * 🔴 这一条钉的是<b>一次真实的线上事故</b>：I4-g 那阵子
     * {@code DIRECTORY_PREFIX} 结尾多了一个 {@code /}，infra 的
     * {@code FilePathUtils#validateDirectory} 把它判成空路径段、抛
     * {@code 1001003003}，于是启动期生成器<b>先 INSERT 了模板行、再在上传那一步炸掉</b>，
     * 库里留下一个 {@code is_published = 0} 的空壳。
     * 而修好斜杠重启之后，生成器看见「这个品类的这一份已经存在」就<b>跳过</b>了 ——
     * 平台公共模板对机构是只读的（{@code TEMPLATE_PLATFORM_NOT_EDITABLE}），
     * 没有任何界面能把它救活，那一份公共模板就<b>永久</b>缺失，
     * 且日志里只有一行 INFO「已存在，跳过」，看起来一切正常。
     *
     * <p>所以判据不能是「有没有这一行」，必须是「这一行<b>能不能用</b>」。
     */
    @Test
    @DisplayName("半截的平台公共模板行会被删掉重建，而不是让那一份永久缺失")
    void 半截的平台公共模板会被删掉重建() throws Exception {
        stubCategory();
        stubFileLookup();
        stubUpload();
        stubVersionInsert();
        stubTransaction();
        // 🔴 发布时读回来的字节【必须】就是工厂生成的那一份：闸 B ② 按品类必填集
        //    判占位符齐不齐，喂一份夹具 docx 进去必然红，而那条红与「残行该不该删」无关。
        //    第三个入参与 reviewRuleMapper 那个不打桩的 Mock 对齐（空派生），见它的注释
        QlzgPlatformTemplateFactory.Preset technical = QlzgPlatformTemplateFactory
                .buildAll(paramSchema(), sectionSchema(), Set.of()).stream()
                .filter(preset -> preset.reportType() == QlzgReportTypeEnum.TECHNICAL)
                .findFirst().orElseThrow();
        stubStoredBytes(technical.docx());

        when(templateMapper.selectVisibleListByCategory(QlzgTemplateDO.TENANT_ID_PLATFORM,
                CATEGORY_CODE)).thenReturn(List.of(
                corpseRow(CORPSE_ID, QlzgReportTypeEnum.TECHNICAL),
                platformRow(2L, QlzgReportTypeEnum.RESULT)));
        when(templateMapper.insert(any(QlzgTemplateDO.class))).thenAnswer(invocation -> {
            QlzgTemplateDO row = invocation.getArgument(0);
            row.setId(REBUILT_ID);
            return 1;
        });
        // 🔴 remap 先把 file_id 与自动映射写回模板行，doPublish 再从【同一行】读回来校验。
        //    桩要把这一次写接到下一次读上，否则发布读到的是一个没有映射的模板，
        //    闸 B ① 会报「占位符全部未绑定」—— 又是一条与被测事实无关的红
        AtomicReference<QlzgTemplateDO> remapped = new AtomicReference<>();
        when(templateMapper.updateById(any(QlzgTemplateDO.class))).thenAnswer(invocation -> {
            remapped.set(invocation.getArgument(0));
            return 1;
        });
        when(templateMapper.selectVisibleById(QlzgTemplateDO.TENANT_ID_PLATFORM, REBUILT_ID))
                .thenAnswer(invocation -> {
                    QlzgTemplateDO row = corpseRow(REBUILT_ID, technical.reportType());
                    row.setFileId(remapped.get().getFileId());
                    row.setFieldMapping(remapped.get().getFieldMapping());
                    return row;
                });
        when(templateVersionMapper.selectMaxVersionNo(REBUILT_ID)).thenReturn(0);
        when(templateVersionMapper.switchCurrent(REBUILT_ID, NEW_VERSION_ID)).thenReturn(2);
        when(templateVersionMapper.selectCurrentIdByTemplateId(REBUILT_ID))
                .thenReturn(NEW_VERSION_ID);

        List<Long> created = service.generatePlatformPresets(CATEGORY_CODE);

        assertEquals(List.of(REBUILT_ID), created);
        verify(templateMapper).deleteById(CORPSE_ID);
        // 🔴 只重建那一份残行：可用的那一份【不许】被换字节 ——
        //    已经有报告按它的 template_version_id 把版式冻结了
        verify(templateMapper, times(1)).insert(any(QlzgTemplateDO.class));
        verify(templateMapper, never()).deleteById(2L);
        // 🔴 重建出来的是【已发布 + 有当前版本】的：未发布的平台模板对谁都没用，
        //    而新机构在能自建模板之前只有它。两次 UPDATE 里后一次是发布那一次
        ArgumentCaptor<QlzgTemplateDO> captor = ArgumentCaptor.forClass(QlzgTemplateDO.class);
        verify(templateMapper, times(2)).updateById(captor.capture());
        QlzgTemplateDO published = captor.getAllValues().get(1);
        assertTrue(published.getIsPublished());
        assertEquals(NEW_VERSION_ID, published.getCurrentVersionId());
    }

    /**
     * 🔴 这一条钉的是 #115 的<b>后半截</b>，也是那半个 BUG 之所以能活到今天的原因
     *
     * <p>闸 B 加了「规则要的章节必须有位置」那一道之后，平台<b>自己</b>那份已经发布的
     * 结果报告模板就过不了它了。而 {@code publish} / {@code parseDocx} / {@code saveMapping} /
     * {@code rollback} / {@code updateTemplate} / {@code deleteTemplate} 六个入口<b>全部</b>
     * 先过 {@code validateEditable}，对 {@code tenant_id = 0} 的行一律抛
     * {@code TEMPLATE_PLATFORM_NOT_EDITABLE} —— 于是那份模板<b>没有任何人能修</b>，
     * 而按 §11.17.4 来源 ③ 复制它的新机构会拿到一串指着自己 Word 的阻断项。
     *
     * <p>夹具的形状与线上那一份同构：一条启用中的 BLOCK 规则读 {@code sections.S07_1}，
     * 而 {@code QlzgPlatformTemplateFactory#RESULT_SECTION_CODES} 里<b>没有</b> S07-1
     * （结果报告不取子节，除非规则点名要它）。线上缺的是 R20 的 S07A/S07B、
     * R25 的 S06、R27 的 S09，夹具的树里没有那四节，所以拿一个树里真有的子节来钉同一条并集。
     */
    @Test
    @DisplayName("平台公共模板过不了今天的闸 B：按当前工厂重发成【同一行】的新一版")
    void 平台公共模板过不了闸B就重发一版() throws Exception {
        stubCategory();
        stubFileLookup();
        stubUpload();
        stubVersionInsert();
        stubTransaction();
        stubRunnableRules(sectionBlockRule("R90", "sections.S07_1.textLen > 0"));

        // 🔴 发布时读回来的字节【必须】就是工厂重出的那一份，理由与「残行重建」那条逐字相同。
        //    第三个入参与上面那个规则桩是同一批规则派生出来的
        QlzgPlatformTemplateFactory.Preset result = QlzgPlatformTemplateFactory
                .buildAll(paramSchema(), sectionSchema(), Set.of("S07-1")).stream()
                .filter(preset -> preset.reportType() == QlzgReportTypeEnum.RESULT)
                .findFirst().orElseThrow();
        stubStoredBytes(result.docx());

        when(templateMapper.selectVisibleListByCategory(QlzgTemplateDO.TENANT_ID_PLATFORM,
                CATEGORY_CODE)).thenReturn(List.of(
                // 🔴 技术报告那一行【不】缺位置：它取整棵树，S07-1 本来就在里面。
                //    两行都缺的话就分不清重发的是哪一份
                platformRow(PLATFORM_TECHNICAL_ID, QlzgReportTypeEnum.TECHNICAL,
                        mapping(bound("comparable_cases"))),
                platformRow(PLATFORM_RESULT_ID, QlzgReportTypeEnum.RESULT, resultMapping())));
        when(templateVersionMapper.selectMaxVersionNo(PLATFORM_RESULT_ID)).thenReturn(1);
        when(templateVersionMapper.switchCurrent(PLATFORM_RESULT_ID, NEW_VERSION_ID)).thenReturn(1);
        when(templateVersionMapper.selectCurrentIdByTemplateId(PLATFORM_RESULT_ID))
                .thenReturn(NEW_VERSION_ID);
        // 🔴 remap 先把新字节与自动映射写回模板行，doPublish 再从【同一行】读回来。
        //    桩要把这一次写接到下一次读上，否则发布读到的是旧映射，闸 B 会红在别处
        AtomicReference<QlzgTemplateDO> remapped = new AtomicReference<>();
        when(templateMapper.updateById(any(QlzgTemplateDO.class))).thenAnswer(invocation -> {
            QlzgTemplateDO row = invocation.getArgument(0);
            if (PLATFORM_RESULT_ID.equals(row.getId())) {
                remapped.set(row);
            }
            return 1;
        });
        when(templateMapper.selectVisibleById(QlzgTemplateDO.TENANT_ID_PLATFORM,
                PLATFORM_RESULT_ID)).thenAnswer(invocation -> {
            QlzgTemplateDO row = platformRow(PLATFORM_RESULT_ID, QlzgReportTypeEnum.RESULT,
                    resultMapping());
            row.setFileId(remapped.get().getFileId());
            row.setFieldMapping(remapped.get().getFieldMapping());
            return row;
        });

        List<Long> created = service.generatePlatformPresets(CATEGORY_CODE);

        // 🔴🔴 重发的是【已有那一行】的新一版，不是新建一份模板。
        //    新建的话编号变了，而报告钉的是 template_version_id、
        //    模板列表上会同时挂着两份「平台公共模板」，机构不知道该复制哪一份
        assertTrue(created.isEmpty(), "返回值只报【新建】的编号，重发一版不算新建");
        verify(templateMapper, never()).insert(any(QlzgTemplateDO.class));
        // 🔴 也不许走「删掉重建」那一支：那一支的安全前提是 is_published = 0
        //    ⟹ 没有任何报告引用过它，而这一行 usage_count 可能非零
        verify(templateMapper, never()).deleteById(anyLong());
        verify(fileApi, atLeastOnce()).uploadFile(any(), anyString(), anyString(), anyString(),
                anyString());

        QlzgTemplateVersionDO version = capturedVersion();
        assertEquals(PLATFORM_RESULT_ID, version.getTemplateId());
        assertEquals(2, version.getVersionNo(), "旧版是第 1 版，重发递增而不是覆盖");
        assertNotNull(version.getChangeNote());
        assertFalse(version.getChangeNote().isBlank(),
                "🔴 第 2 版起 doPublish 强制要变更说明，而这一条路上没有人在界面上填它 —— "
                        + "漏了这句话的表现是每次启动都抛 TEMPLATE_CHANGE_NOTE_REQUIRED，"
                        + "被 Runner 吞成一行日志，那份模板永远修不好");
        assertEquals(NEW_VERSION_ID, version.getId());

        ArgumentCaptor<QlzgTemplateDO> captor = ArgumentCaptor.forClass(QlzgTemplateDO.class);
        verify(templateMapper, times(2)).updateById(captor.capture());
        List<QlzgTemplateDO> updates = captor.getAllValues();
        assertEquals(List.of(PLATFORM_RESULT_ID, PLATFORM_RESULT_ID),
                updates.stream().map(QlzgTemplateDO::getId).toList(),
                "技术报告那一行过得了今天的闸 B，一个字都不许动它");
        // 🔴 后一次是发布那一次：旧版本行不动，current_version_id 指向新版
        QlzgTemplateDO published = updates.get(1);
        assertTrue(published.getIsPublished());
        assertEquals(NEW_VERSION_ID, published.getCurrentVersionId());
        assertNotEquals(STORED_FILE_ID, published.getFileId(), "发布的必须是重出的那份字节");
    }

    /**
     * 🔴 判据是<b>两条</b>，都不是「这份模板按今天的闸 B 有任何阻断项就重发」：
     * ① {@code MISSING_RULE_DEMANDED_SECTION}；② 行上的 {@code section_schema_version}
     * 与品类当前那份不等（下一条用例钉它）。这一条钉的是<b>除这两条之外都不触发</b>
     *
     * <p>为什么窄是对的：工厂拿的 {@code demandedCodes} 与闸 B 那一道拿的是<b>同一次装载</b>的
     * 同一批规则，所以工厂出的字节按构造就过得了第 ① 条 —— 重发一次，下次启动判据即为假。
     * 而<b>别的</b>阻断项（品类 {@code param_schema} 漂了、映射里少绑了必填字段）
     * 重发一份工厂字节同样过不了，那要去品类页面或映射上改；把判据放宽的话，
     * 一个真问题会变成每次启动都重发一次、每次都失败、每次都白上传一份 docx 的一行噪音
     * （{@code FileApi} 没有删除方法，那份字节收不回来）。
     *
     * <p>⚠️ 本条注释此前把「章节树升级了」也列进「重发修不了」那一类，<b>那是错的</b>：
     * 工厂是从<b>当前</b>树生成字节的，所以树升级恰好是重发<b>能</b>修的那一类，
     * 它现在是第 ② 条判据。
     */
    @Test
    @DisplayName("判据只有两条：别的阻断项不触发重发")
    void 别的阻断项不触发重发() {
        stubCategory();
        stubRunnableRules(sectionBlockRule("R90", "sections.S07_1.textLen > 0"));
        // 🔴 技术报告这一行只绑了一个键：按今天的闸 B ② 它有一堆 MISSING_REQUIRED_FIELD
        //    （SUBJECT_ATTR 那六个必填一个位置都没有），<b>整体是过不了的</b>。
        //    而规则要的 S07-1 恰好有位置 —— 于是判据为假，一个字都不动它
        when(templateMapper.selectVisibleListByCategory(QlzgTemplateDO.TENANT_ID_PLATFORM,
                CATEGORY_CODE)).thenReturn(List.of(
                platformRow(PLATFORM_TECHNICAL_ID, QlzgReportTypeEnum.TECHNICAL,
                        mapping(bound("comparable_cases"))),
                platformRow(PLATFORM_RESULT_ID, QlzgReportTypeEnum.RESULT,
                        mapping(bound("total_price"), bound("base_date"),
                                bound("comparable_cases"), bound("comparison_result")))));

        List<Long> created = service.generatePlatformPresets(CATEGORY_CODE);

        assertTrue(created.isEmpty());
        // 🔴 一个文件桩都没打：真去重发的话这里会炸在 readTemplateBytes / uploadFile 上，
        //    而不是安静地通过
        verify(templateMapper, never()).updateById(any(QlzgTemplateDO.class));
        verify(templateMapper, never()).insert(any(QlzgTemplateDO.class));
        verify(templateMapper, never()).deleteById(anyLong());
        verify(fileApi, never()).uploadFile(any(), anyString(), anyString(), anyString(),
                anyString());
    }

    /**
     * 🔴 第 ② 条判据：章节树升了版本，那份旧树生成的模板字节里就<b>没有</b>新长出来的章节
     *
     * <p>为什么必须有这一条：runner 的幂等键是<b>（品类, 交付物类型）</b>，<b>不含</b>版本号
     * （{@code findPlatformPreset} 就按这两样找）。于是 2.0 的树落地之后，
     * 那份按 1.0 生成的平台模板会被一路静默跳过 —— 无异常、无日志、闸 B 三查全绿，
     * 前端只看到旧版；而 §11.17.4「复制公共模板再改」这条被 V5 标成
     * 🔴「要做得最顺」的路径第一步就是坏的：机构复制到的是一份少五章的 Word，
     * 而那五章（估价原则 / 致委托人函 / 市场背景 / 最高最佳利用 / 估价师声明）
     * 全是<b>法定记载事项</b>，缺它们的报告不能交付。
     *
     * <p>🔴 这一条钉的是<b>两侧</b>：① 版本不等就重发；② 重发那两次的 {@code updateById}
     * 带的都是<b>当前</b>版本号（{@code remap} 一次、{@code doPublish} 一次，
     * 后者才决定库里最终那一行）。少了 ②，判据恒真 → <b>每次启动都重发一版</b>。
     * 而「版本相等就不重发」那一侧由 {@code 平台公共模板已存在就跳过} 与
     * {@code 别的阻断项不触发重发} 钉着（那两个夹具的版本号就是当前版本）。
     * 三条合起来才排除了「判据写反」与「忘了回写」两种错法 ——
     * 只钉 ① 的话，把 {@code !Objects.equals} 写成 {@code Objects.equals} 也是绿的。
     */
    @Test
    @DisplayName("章节树升了版本：平台公共模板重发一版，并把新版本号写回行上")
    void 章节树升了版本就重发一版() throws Exception {
        stubCategory();
        stubFileLookup();
        stubUpload();
        stubVersionInsert();
        stubTransaction();
        // 🔴 规则要的 S07-1 在下面那份映射里【有】位置（comparable_cases 是 S07-1 声明的键），
        //    所以第 ① 条判据为假 —— 这一条用例只有版本那一条在触发，红的时候不用猜是哪一条。
        //    ⚠️ 别图省事用 resultMapping()：它只绑 total_price / base_date，
        //    S07-1 没有位置 ⟹ 第 ① 条也为真 ⟹ 把版本那一项从判据里删掉这条用例照样绿
        stubRunnableRules(sectionBlockRule("R90", "sections.S07_1.textLen > 0"));
        QlzgFieldMapping upToDateMapping = mapping(bound("total_price"), bound("base_date"),
                bound("comparable_cases"));

        QlzgPlatformTemplateFactory.Preset result = QlzgPlatformTemplateFactory
                .buildAll(paramSchema(), sectionSchema(), Set.of("S07-1")).stream()
                .filter(preset -> preset.reportType() == QlzgReportTypeEnum.RESULT)
                .findFirst().orElseThrow();
        stubStoredBytes(result.docx());

        // 🔴 只有结果报告那一行是【上一棵树】生成的：两行都漂的话就分不清重发的是哪一份
        QlzgTemplateDO drifted = platformRow(PLATFORM_RESULT_ID, QlzgReportTypeEnum.RESULT,
                upToDateMapping);
        drifted.setSectionSchemaVersion(OLDER_SECTION_SCHEMA_VERSION);
        when(templateMapper.selectVisibleListByCategory(QlzgTemplateDO.TENANT_ID_PLATFORM,
                CATEGORY_CODE)).thenReturn(List.of(
                platformRow(PLATFORM_TECHNICAL_ID, QlzgReportTypeEnum.TECHNICAL,
                        mapping(bound("comparable_cases"))),
                drifted));
        when(templateVersionMapper.selectMaxVersionNo(PLATFORM_RESULT_ID)).thenReturn(1);
        when(templateVersionMapper.switchCurrent(PLATFORM_RESULT_ID, NEW_VERSION_ID)).thenReturn(1);
        when(templateVersionMapper.selectCurrentIdByTemplateId(PLATFORM_RESULT_ID))
                .thenReturn(NEW_VERSION_ID);
        // 🔴 remap 先把新字节与自动映射写回模板行，doPublish 再从【同一行】读回来。
        //    桩要把这一次写接到下一次读上，否则发布读到的是旧映射，闸 B 会红在别处
        AtomicReference<QlzgTemplateDO> remapped = new AtomicReference<>();
        when(templateMapper.updateById(any(QlzgTemplateDO.class))).thenAnswer(invocation -> {
            QlzgTemplateDO row = invocation.getArgument(0);
            if (PLATFORM_RESULT_ID.equals(row.getId())) {
                remapped.set(row);
            }
            return 1;
        });
        when(templateMapper.selectVisibleById(QlzgTemplateDO.TENANT_ID_PLATFORM,
                PLATFORM_RESULT_ID)).thenAnswer(invocation -> {
            QlzgTemplateDO row = platformRow(PLATFORM_RESULT_ID, QlzgReportTypeEnum.RESULT,
                    upToDateMapping);
            row.setFileId(remapped.get().getFileId());
            row.setFieldMapping(remapped.get().getFieldMapping());
            return row;
        });

        List<Long> created = service.generatePlatformPresets(CATEGORY_CODE);

        assertTrue(created.isEmpty(), "重发的是【已有那一行】的新一版，不算新建");
        verify(templateMapper, never()).insert(any(QlzgTemplateDO.class));
        // 🔴 也不许走「删掉重建」那一支：那一支的安全前提是 is_published = 0
        //    ⟹ 没有任何报告引用过它，而这一行 usage_count 可能非零
        verify(templateMapper, never()).deleteById(anyLong());

        ArgumentCaptor<QlzgTemplateDO> captor = ArgumentCaptor.forClass(QlzgTemplateDO.class);
        verify(templateMapper, times(2)).updateById(captor.capture());
        List<QlzgTemplateDO> updates = captor.getAllValues();
        assertEquals(List.of(PLATFORM_RESULT_ID, PLATFORM_RESULT_ID),
                updates.stream().map(QlzgTemplateDO::getId).toList(),
                "技术报告那一行跟得上今天的树，一个字都不许动它");
        assertEquals(SECTION_SCHEMA_VERSION, updates.get(0).getSectionSchemaVersion(),
                "🔴 remap 那一次就要回写版本号");
        assertEquals(SECTION_SCHEMA_VERSION, updates.get(1).getSectionSchemaVersion(),
                "🔴 这一句就是收敛：库里最终那一行必须记着【当前】版本号，"
                        + "否则判据恒真、每次启动都重发一版");

        QlzgTemplateVersionDO version = capturedVersion();
        assertEquals(PLATFORM_RESULT_ID, version.getTemplateId());
        assertEquals(2, version.getVersionNo(), "旧版是第 1 版，重发递增而不是覆盖");
        assertEquals(SECTION_SCHEMA_VERSION, version.getSectionSchemaVersion(),
                "新版本行记的是它按哪一棵树生成的");
        // 🔴 变更说明要说清是【版本漂移】触发的：这一版没有人操作，
        //    三年后回看版本历史的人只有这一句可读，而两条判据要去改的地方完全不同
        assertNotNull(version.getChangeNote());
        assertTrue(version.getChangeNote().contains(OLDER_SECTION_SCHEMA_VERSION),
                "变更说明要点名旧版本号，否则读的人不知道漂的是哪一次升级");
        assertTrue(version.getChangeNote().contains(SECTION_SCHEMA_VERSION));
    }

    /**
     * 夹具卫生：版本号常量与 {@code SECTION_SCHEMA_JSON} 里那一行必须逐字相同
     *
     * <p>文本块不能插值，所以两处各写一份。漂开的后果<b>不静默但很难认</b>：
     * {@code platformRow} 用这个常量当「这一行跟得上今天的树」，常量一旦落后，
     * 重发判据的版本那一条就对<b>每一个</b>夹具恒真，
     * 于是「已存在就跳过」「别的阻断项不触发重发」整组用例红在一起 ——
     * 红的地方离真因（一个夹具常量）很远，排查方向会整个跑到判据上去
     */
    @Test
    @DisplayName("夹具的版本号常量与 JSON 里那一行相同")
    void 夹具的版本号常量与JSON里那一行相同() {
        assertEquals(SECTION_SCHEMA_VERSION, sectionSchema().schemaVersion());
    }

    /**
     * 🔴 这一条钉的是设计器<b>重新打开</b>时的那一屏
     *
     * <p>映射存在模板行上，而占位符清单<b>只能从字节里来</b>。没有 {@code scan} 的那一版，
     * 评估师打开一份<b>已发布、二十二处占位符全绑好</b>的模板，看到的是一个空面板
     * 加一句「还没有解析过这一份 docx」—— 与事实相反，他会以为自己丢了绑定，
     * 于是重做一份模板。端到端走查（I4-g）就是这么发现的：单测、类型检查、lint 全绿。
     */
    @Test
    @DisplayName("scan：只扫不写 —— 平台公共模板也能扫，且一个字都不写回库")
    void 只扫不写() throws Exception {
        // 🔴 刻意用【平台行】：validateEditable 会拒它，而 scan 只要求可见。
        //    平台模板的设计器是只读的，恰恰最需要把面板填出来
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(platformTemplate());
        stubCategory();
        stubFileLookup();
        stubStoredBytes(resultDocx());

        QlzgTemplateDesignResult.Parse parsed = service.scan(TEMPLATE_ID);

        assertEquals(TEMPLATE_ID, parsed.templateId());
        assertEquals(STORED_FILE_ID, parsed.fileId());
        // 🔴 这两条是本方法存在的理由：打开设计器是一个【只读】动作，
        //    两个人同时看同一份模板不能互相覆盖 field_mapping
        verify(templateMapper, never()).updateById(any(QlzgTemplateDO.class));
        verify(templateVersionMapper, never()).insert(any(QlzgTemplateVersionDO.class));
        // 🔴 闸 B ①② 照跑：面板上「哪一处没绑」这句话只能从这里来。
        //    夹具那两个占位符（total_price / base_date）正好是结果报告的全部必填
        assertEquals(2, parsed.suggestions().size());
        assertTrue(parsed.closure().passed());
    }

    // ==================== 桩 ====================
    /** 发布走通所需的全部桩：读路径 + 写路径 */
    private void stubPublish(byte[] stored, int maxVersionNo, Long markedCurrentId)
            throws Exception {
        stubPublish(stored, maxVersionNo, markedCurrentId, true);
    }

    /**
     * @param withWritePath 🔴 {@code false} 时<b>不装</b>写路径的桩。
     *                      STRICT_STUBS 会把没用上的桩判成错误，
     *                      所以「这条测试没有写路径的桩」同时就是「代码没走到写路径」的证据
     */
    private void stubPublish(byte[] stored, int maxVersionNo, Long markedCurrentId,
                             boolean withWritePath) throws Exception {
        QlzgTemplateDO template = orgTemplate();
        template.setFieldMapping(resultMapping().toMap());
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(template);
        stubCategory();
        stubFileLookup();
        stubStoredBytes(stored);
        when(templateVersionMapper.selectMaxVersionNo(TEMPLATE_ID)).thenReturn(maxVersionNo);
        if (!withWritePath) {
            return;
        }
        stubUpload();
        stubVersionInsert();
        stubTransaction();
        when(templateVersionMapper.switchCurrent(TEMPLATE_ID, NEW_VERSION_ID)).thenReturn(2);
        when(templateVersionMapper.selectCurrentIdByTemplateId(TEMPLATE_ID)).thenReturn(markedCurrentId);
    }

    /** 本机构的模板行（{@code tenant_id} 不是 0，所以可编辑） */
    private static QlzgTemplateDO orgTemplate() {
        QlzgTemplateDO row = new QlzgTemplateDO();
        row.setId(TEMPLATE_ID);
        row.setTenantId(TENANT);
        row.setTemplateName("住宅抵押模板");
        row.setCategoryCode(CATEGORY_CODE);
        // 🔴 用 RESULT 而不是 TECHNICAL：结果报告的必填集只有 total_price 与 base_date 两个
        //    （REPORT_FIELD 那一档），于是夹具只需要两个占位符就能过闸 ②，
        //    而不必为十六个必填字段造一份四十页的 Word
        row.setReportType(QlzgReportTypeEnum.RESULT.getType());
        row.setOrgId(TENANT);
        row.setVersionNo("V1.0");
        row.setFileId(STORED_FILE_ID);
        row.setSupportsMode(List.of("M0"));
        row.setPlaceholderClosureStatus(QlzgPlaceholderClosureStatusEnum.PENDING.getStatus());
        row.setIsPublished(false);
        row.setUsageCount(0);
        return row;
    }

    /** 平台公共模板行：可见，但不可编辑 */
    private static QlzgTemplateDO platformTemplate() {
        QlzgTemplateDO row = orgTemplate();
        row.setTenantId(QlzgTemplateDO.TENANT_ID_PLATFORM);
        // 🔴 org_id 留 NULL 与 tenant_id = 0 是「平台公共模板」这一件事的两个记法
        row.setOrgId(null);
        row.setTemplateName("测试品类结果报告（平台公共模板）");
        row.setIsPublished(true);
        return row;
    }

    private static QlzgTemplateDO platformRow(Long id, QlzgReportTypeEnum reportType) {
        return platformRow(id, reportType, null);
    }

    /**
     * @param mapping 这一行<b>已发布的</b>映射。🔴 平台模板不可改，所以这一列至今仍是
     *                发布那一刻的答案 —— {@code republishPresetWhenItLagsBehindTheCategory}
     *                判的就是它，判据是「规则要读的那一节在这一列里有没有位置」，
     *                不读对象存储里的字节
     */
    private static QlzgTemplateDO platformRow(Long id, QlzgReportTypeEnum reportType,
                                              QlzgFieldMapping mapping) {
        QlzgTemplateDO row = new QlzgTemplateDO();
        row.setId(id);
        row.setTenantId(QlzgTemplateDO.TENANT_ID_PLATFORM);
        row.setCategoryCode(CATEGORY_CODE);
        row.setReportType(reportType.getType());
        row.setTemplateName("测试品类" + reportType.getDescription() + "（平台公共模板）");
        // 🔴 这两个字段就是「能用」的判据，见 QlzgTemplateDesignServiceImpl#presetUsable。
        //    漏掉任何一个，这一行在生成器眼里就是半截尸，会被删掉重建
        row.setIsPublished(true);
        row.setCurrentVersionId(900L + id);
        row.setUsageCount(0);
        row.setFieldMapping(mapping == null ? null : mapping.toMap());
        // 🔴 版本号一律给上，因为生产上它<b>从来不是 NULL</b>：
        //    createAndPublishPreset 建行时就写了 presetSectionVersion(category)，
        //    重发那条路上 remap 又把它刷成当前版本。
        //    夹具留 NULL 的话，重发判据的「树版本漂了」那一条会对每一行恒真，
        //    于是「已存在就跳过」那一组用例红在一起，而红的地方离真因很远。
        //    要钉版本漂移的用例自己把它改成别的值（见 章节树升了版本就重发一版）
        row.setSectionSchemaVersion(SECTION_SCHEMA_VERSION);
        return row;
    }

    /**
     * 半截的平台公共模板行：上一次生成跑到一半炸了，只留下一个未发布的空壳
     *
     * <p>🔴 {@code current_version_id} 与 {@code is_published} 在 {@code doPublish} 里是
     * 同一个事务写的，所以真库里这两个条件同真同假；这里刻意只翻一个，
     * 让判据的两个分支都被走到
     */
    private static QlzgTemplateDO corpseRow(Long id, QlzgReportTypeEnum reportType) {
        QlzgTemplateDO row = platformRow(id, reportType);
        row.setIsPublished(false);
        row.setCurrentVersionId(null);
        return row;
    }

    private static QlzgTemplateVersionDO version(int versionNo, boolean current) {
        QlzgTemplateVersionDO row = new QlzgTemplateVersionDO();
        row.setId(900L + versionNo);
        row.setTemplateId(TEMPLATE_ID);
        row.setVersionNo(versionNo);
        row.setFileId(STORED_FILE_ID);
        row.setIsCurrent(current);
        return row;
    }

    /** 结果报告那两个必填字段都绑好了的映射表 */
    private static QlzgFieldMapping resultMapping() {
        return mapping(
                QlzgFieldMapping.of("{{total_price}}", "", "total_price",
                        QlzgMappingBoundByEnum.MANUAL, true),
                QlzgFieldMapping.of("{{base_date}}", "", "base_date",
                        QlzgMappingBoundByEnum.MANUAL, true));
    }

    /** 一条「已确认的手工绑定」，占位符原文按 {@code {{key}}} 拼 */
    private static QlzgFieldMapping.Entry bound(String fieldKey) {
        return QlzgFieldMapping.of("{{" + fieldKey + "}}", "", fieldKey,
                QlzgMappingBoundByEnum.MANUAL, true);
    }

    private static QlzgFieldMapping mapping(QlzgFieldMapping.Entry... entries) {
        QlzgFieldMapping mapping = QlzgFieldMapping.empty();
        for (QlzgFieldMapping.Entry entry : entries) {
            mapping.put(entry);
        }
        return mapping;
    }

    private static byte[] resultDocx() throws Exception {
        return docxOf("评估总价：{{total_price}}元。", "评估基准日：{{base_date}}。");
    }

    private static byte[] docxOf(String... paragraphs) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String text : paragraphs) {
                doc.createParagraph().createRun().setText(text);
            }
            return QlzgDocxIo.toBytes(doc);
        }
    }

    private static List<QlzgParamSchemaItem> paramSchema() {
        try {
            return MAPPER.readValue(PARAM_SCHEMA_JSON, ITEM_LIST);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static QlzgSectionSchema sectionSchema() {
        try {
            return QlzgSectionSchema.parse(
                    MAPPER.readValue(SECTION_SCHEMA_JSON, new TypeReference<Map<String, Object>>() {
                    }));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 让 {@code requireFile} / {@code nameOf} 对<b>任何</b>编号都取得到一行
     *
     * <p>🔴 不按编号分别打桩：发布要读旧编号、写新编号，
     * 而 {@code getFileList} 对「不存在」与「跨租户不可见」都只返回空列表、从不抛，
     * 漏一个编号的表现是 {@code TEMPLATE_FILE_NOT_READABLE}，与它要钉的事情毫无关系
     */
    private void stubFileLookup() {
        when(fileApi.getFileList(any())).thenAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            List<FileRespDTO> files = new ArrayList<>(ids.size());
            for (Long id : ids) {
                FileRespDTO file = new FileRespDTO();
                file.setId(id);
                file.setConfigId(7L);
                file.setName("file-" + id + ".docx");
                file.setPath("qlzg/template/file-" + id + ".docx");
                file.setUrl("http://storage.test/qlzg/template/file-" + id + ".docx");
                files.add(file);
            }
            return files;
        });
    }

    /**
     * 让 {@code readBytes} 拿到 {@code bytes}
     *
     * <p>🔴 {@code thenAnswer} 而不是 {@code thenReturn}：流是一次性的，
     * 而 {@code 确认不是解绑} 那条测试会在同一个桩上读两次
     */
    private void stubStoredBytes(byte[] bytes) throws Exception {
        when(fileApi.getFileContentStream(anyLong(), anyString()))
                .thenAnswer(invocation -> new ByteArrayInputStream(bytes));
    }

    /**
     * 上传一律成功，编号从 {@value #FIRST_UPLOAD_ID} 起递增
     *
     * <p>🔴 递增而不是恒返回同一个编号：发布要传两次（版本原件 + 样例渲染件），
     * 恒返回同一个的话「两版不得共享一个文件」这条纪律就测不出来了
     */
    private void stubUpload() {
        AtomicLong next = new AtomicLong(FIRST_UPLOAD_ID);
        when(fileApi.uploadFile(any(), anyString(), anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> {
                    FileRespDTO stored = new FileRespDTO();
                    stored.setId(next.getAndIncrement());
                    stored.setName(invocation.getArgument(1));
                    return stored;
                });
    }

    /** 🔴 必须回填编号，理由见类注释 */
    private void stubVersionInsert() {
        when(templateVersionMapper.insert(any(QlzgTemplateVersionDO.class))).thenAnswer(invocation -> {
            QlzgTemplateVersionDO row = invocation.getArgument(0);
            row.setId(NEW_VERSION_ID);
            return 1;
        });
    }

    /**
     * 让 {@code TransactionTemplate} 就地跑回调
     *
     * <p>🔴 传 {@code null} 当 {@code TransactionStatus}：回调里不读它，
     * 而回滚是靠<b>异常逃出去</b>触发的，不是靠 {@code setRollbackOnly}
     */
    private void stubTransaction() {
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
    }

    private void stubCategory() {
        QlzgCategoryDO category = new QlzgCategoryDO();
        category.setId(1L);
        category.setCategoryCode(CATEGORY_CODE);
        category.setCategoryName("测试品类");
        category.setSectionSchema(SECTION_SCHEMA_JSON);
        when(categoryService.validateCategoryUsable(CATEGORY_CODE)).thenReturn(category);
        when(categoryService.getSectionSchema(CATEGORY_CODE)).thenReturn(sectionSchema());
        when(categoryService.getParamSchemaItems(CATEGORY_CODE, null)).thenReturn(paramSchema());
    }

    /**
     * 让「平台租户看得见且启用的规则」就是这一批
     *
     * <p>🔴 打的是 {@code TENANT_ID_PLATFORM} 而不是 {@link #TENANT}：
     * {@code generatePlatformPresets} 整段跑在 {@code TenantUtils.execute(0, …)} 里，
     * 而 {@code loadCategoryFacts} 从上下文取 tenantId（理由逐字写在那个方法上）。
     * 打成 {@code TENANT} 的话这个桩一次都不会被用上，STRICT_STUBS 会报「多余的桩」——
     * 那<b>恰好</b>是想要的信号，别把它改成 {@code anyLong()} 糊过去
     */
    private void stubRunnableRules(QlzgReviewRuleDO... rules) {
        when(reviewRuleMapper.selectRunnableInOrder(QlzgTemplateDO.TENANT_ID_PLATFORM))
                .thenReturn(List.of(rules));
    }

    /** 一条启用中的 BLOCK 规则，expr 读某一节的正文 */
    private static QlzgReviewRuleDO sectionBlockRule(String ruleCode, String expr) {
        QlzgReviewRuleDO rule = new QlzgReviewRuleDO();
        rule.setRuleCode(ruleCode);
        rule.setSeverity("BLOCK");
        rule.setEnabled(1);
        rule.setTargetKind("SECTION");
        rule.setExpr(expr);
        return rule;
    }

    // ==================== 断言取物 ====================

    /** 取那一次（且仅那一次）写模板行的 UPDATE */
    private QlzgTemplateDO capturedTemplateUpdate() {
        ArgumentCaptor<QlzgTemplateDO> captor = ArgumentCaptor.forClass(QlzgTemplateDO.class);
        verify(templateMapper).updateById(captor.capture());
        return captor.getValue();
    }

    /** 取那一次（且仅那一次）INSERT 的版本行 */
    private QlzgTemplateVersionDO capturedVersion() {
        ArgumentCaptor<QlzgTemplateVersionDO> captor =
                ArgumentCaptor.forClass(QlzgTemplateVersionDO.class);
        verify(templateVersionMapper).insert(captor.capture());
        return captor.getValue();
    }

    // ==================== 读取地址与计量声明 ====================

    /**
     * 🔴 分工：本类只断言「设计器声明的用途是对的」，落行由 infra 那一处负责
     * （{@code FileServiceImplTest#testPresignGetUrl_签发即落一行意图计量} 钉住）。
     *
     * <p>为什么不在这里断言 {@code fileUsageApi} 被调过一次：那一行是
     * {@code FileServiceImpl#presignGetUrl} 落的，本类的 {@code fileApi} 是桩，
     * 桩不会去调真的 infra。在这里断言它，等于断言「桩自己调了自己」——
     * 而这类断言最坏的地方是它<b>永远绿</b>。
     */
    @Test
    @DisplayName("下载在【点击那一刻】声明用途 DOWNLOAD + 模板编号，有效期回填实际生效值")
    void 下载声明用途并回填实际有效期() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());
        stubFileLookup();

        QlzgTemplateDesignResult.Download download = service.downloadUrl(TEMPLATE_ID, null);

        ArgumentCaptor<FileUsagePresignContext> captor =
                ArgumentCaptor.forClass(FileUsagePresignContext.class);
        verify(fileApi).presignGetUrl(anyString(), anyInt(), captor.capture());
        FileUsagePresignContext context = captor.getValue();
        // 🔴 DOWNLOAD 与 PREVIEW 在账单上是两行、两个价，所以这个字面量必须由服务端写死，
        //    不接受任何来自请求体的值
        assertEquals(FileUsageActionEnum.DOWNLOAD.getAction(), context.getAction());
        // 🔴 bizId 是【模板编号】不是 file_id：file_id 已经单独成列，
        //    再填一次等于「归因归到文件自己头上」，而这一列本来要回答的是
        //    「哪一张模板带来了多少下行流量」
        assertEquals(TEMPLATE_ID, context.getBizId());

        assertTrue(download.presigned());
        // 🔴 回填 infra 的【实际生效值】而不是这里请求的 300：请求值会被夹进 [60, 300]，
        //    而前端拿它算「还能用多久」，填大了的表现是「明明没过期却 403」。
        //    setUpPresign 刻意让两个数不同，就是为了拦住「填了常量」
        assertEquals(PRESIGNED_EXPIRE_SECONDS, download.expireSeconds());
    }

    /**
     * 非 S3 存储签不出直链，此时原样透传 infra 回落出的<b>带令牌</b>中转地址
     *
     * <p>🔴 私有化部署（多为 LOCAL 存储）天天走这一支，它不是异常路径。
     * 这一支下 {@code expireSeconds} <b>照样有值</b>：回落回来的是那枚一次性令牌的时效，
     * 与直链的签名时效一样夹在 60–300 秒内（方案 D19③），界面上要给倒计时。
     * ⚠️ 前端判「要不要提示过期」的条件是「这一列 != 0」，<b>不是</b> {@code presigned}
     */
    @Test
    @DisplayName("存储不支持预签名时透传带令牌的中转地址，presigned=false 但照样有有效期")
    void 存储不支持预签名时回落成中转路由() {
        when(templateMapper.selectVisibleById(TENANT, TEMPLATE_ID)).thenReturn(orgTemplate());
        stubFileLookup();
        // 🔴 打的是【返回】不是【抛异常】：infra 早已不抛 UnsupportedOperationException，
        //    它在 presignGetUrl 内部当场铸一枚一次性令牌。本类要是再自己 catch 一遍，
        //    就会退回【不带令牌的裸 url】—— 那正是缺陷 #111 的那半个洞
        when(fileApi.presignGetUrl(anyString(), anyInt(), any())).thenReturn(
                new FilePresignedGetRespDTO()
                        .setUrl("http://storage.test/qlzg/template/file-" + STORED_FILE_ID
                                + ".docx?relay_token=3e8a1c6f9b2d4075a3e8c1f69b2d4075")
                        .setExpireSeconds(PRESIGNED_EXPIRE_SECONDS));

        QlzgTemplateDesignResult.Download download = service.downloadUrl(TEMPLATE_ID, null);

        assertFalse(download.presigned());
        assertEquals(PRESIGNED_EXPIRE_SECONDS, download.expireSeconds());
        // 🔴 url 必须【逐字】透传：令牌在 query 上，本类要是自己去拼地址或者剪掉 query，
        //    设计器点「下载」就会拿到 403，而那句报错长得像「权限没配」
        assertEquals("http://storage.test/qlzg/template/file-" + STORED_FILE_ID
                        + ".docx?relay_token=3e8a1c6f9b2d4075a3e8c1f69b2d4075",
                download.url());
    }

    /**
     * 🔴 本类里<b>唯一</b>能拦住「目录结尾多一个斜杠」的一条断言
     *
     * <p>理由与 {@code QlzgReportComposeServiceImplTest#directoryMustSurviveInfraValidator}
     * 同一条：{@code fileApi} 被打成桩之后，infra 的
     * {@code FilePathUtils#validateDirectory} 就<b>不在测试的执行路径上了</b>，
     * 于是 {@code "qlzg/template/"} 这个非法值可以让本类全绿，
     * 而真跑起来设计器<b>上传任何 docx 都失败</b>（{@code 1001003003}）。
     */
    @Test
    void directoryMustSurviveInfraValidator() {
        assertDoesNotThrow(() -> FilePathUtils.validateDirectory(
                QlzgTemplateDesignServiceImpl.DIRECTORY_PREFIX));
        assertFalse(QlzgTemplateDesignServiceImpl.DIRECTORY_PREFIX.isBlank());
    }

}
