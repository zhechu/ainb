package cn.enlev.ainb.module.qlzg.dal.dataobject;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.framework.QlzgDbUnitTestConfiguration;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code ext_json} 的读写往返 —— 测试 #39④，守的是 {@code @TableName(autoResultMap = true)} 没被漏掉
 *
 * <h3>🔴 这一条为什么值得单独一个测试类</h3>
 * 漏掉 {@code autoResultMap} 的症状是<b>「保存成功、刷新就没了」</b>，而它
 * <b>只在查询路径上出现</b>：写入那一侧 {@code JacksonTypeHandler} 照样把 Map 序列化成字符串、
 * 照样落库，接口返回 200，用户看到「修改成功」。只有下一次 {@code selectById} 才暴露 ——
 * MyBatis 不知道那一列要走 TypeHandler，于是把 JSON 原文当成一个字符串塞不进
 * {@code Map<String, Object>}，结果那一个字段恒为 {@code null}。
 *
 * <p>🔴 而它与「压根没存进去」在界面上<b>长得一模一样</b>：详情页那一栏是空的，
 * 编辑表单那一栏也是空的。区别只在库里 —— 前者库里有值、读不出来，后者库里真的没有。
 * 排查的人会先怀疑前端没发、再怀疑校验器把值丢了，最后一个才想到映射。
 *
 * <h3>🔴 为什么是「结构守卫 + 一次真往返」两条，而不是一条</h3>
 * 只做真往返，覆盖的是<b>一个</b>宿主在<b>一种</b>数据库上的行为；
 * 而 {@code qlzg_client} / {@code qlzg_report} 压根不在 H2 那份 DDL 里
 * （{@code create_tables.sql} 只建了少数几张，🔴 而<b>哪些在里面是会变的</b> ——
 * 所以这里刻意不写张数：写一个数字的话，每加一张表它就漂一次，
 * 而漂掉的注释比没有注释更坏，它会让下一个人以为覆盖面比实际大），
 * 漏了它们的 {@code autoResultMap} 这条测试照绿。
 * 只做结构守卫，则证明了注解在、却没证明<b>整条链</b>真的通 ——
 * 注解写对了而 TypeHandler 没被注册（比如 {@code MybatisPlusInterceptor} 换了装配方式），
 * 反射是看不出来的。
 *
 * <p>所以两条各守一半：结构守卫扫遍 {@code dal.dataobject} 整棵树，
 * <b>包括将来 I4 才会出现的 {@code QlzgReportDO}</b>（它现在还不存在，
 * 而本测试是扫包不是点名，所以它一落地就自动被覆盖）；
 * 真往返在 {@code qlzg_project} 上把六种值形状各写一遍再读回来。
 *
 * <h3>⚠️ 这一份<b>照不出</b>键的顺序，这是 H2 与生产的真实差异</h3>
 * {@code create_tables.sql} 刻意把 {@code json} 列建成 {@code text}（理由写在那个文件头部）。
 * 而生产的 {@code ext_json} 是 MySQL 的 {@code json} 列，MySQL 在存储时会
 * <b>规范化并重排</b>对象的键 —— 先按键长、再按字节序，与 {@code sort} 无关。
 * {@code text} 列不做这件事，所以这里读回来的顺序<b>就是</b>写进去的顺序，
 * 与生产不一致。本测试因此只断言<b>逐键相等</b>，不断言顺序；
 * 键序那件事的正本写在 {@code QlzgExtFieldValidator} 类注释的
 * 「返回值的 key 顺序活不过一次落库」一节。
 *
 * @author 走进新时代
 */
@Import(QlzgDbUnitTestConfiguration.class)
public class QlzgExtJsonRoundTripTest extends BaseDbUnitTest {

    private static final Long TENANT_ID = 1L;

    @Resource
    private QlzgProjectMapper projectMapper;

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 结构守卫 ====================

    @Test
    @DisplayName("🔴 #39④ 结构守卫 —— 挂了 JacksonTypeHandler 的字段，它那个 DO 必须 autoResultMap=true")
    void everyJsonMappedFieldSitsOnAnAutoResultMapTable() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(TableName.class));
        Set<BeanDefinition> candidates =
                scanner.findCandidateComponents("cn.enlev.ainb.module.qlzg.dal.dataobject");

        Set<String> jsonFields = new LinkedHashSet<>();
        Map<String, String> offenders = new LinkedHashMap<>();
        for (BeanDefinition candidate : candidates) {
            Class<?> doClass = load(candidate.getBeanClassName());
            // 🔴 走整条继承链，不只是 getDeclaredFields：JSON 列今天都声明在 DO 自己身上，
            //    但哪天有人为了「五个宿主共用」把它提到一个基类上，只看本类就会静默漏掉
            List<String> here = new ArrayList<>();
            for (Class<?> c = doClass; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (mapsWithJackson(field)) {
                        here.add(field.getName());
                        jsonFields.add(doClass.getSimpleName() + "#" + field.getName());
                    }
                }
            }
            if (!here.isEmpty() && !doClass.getAnnotation(TableName.class).autoResultMap()) {
                offenders.put(doClass.getSimpleName(), String.join(", ", here));
            }
        }

        // 🔴 这四条 contains 同时就是「扫描本身不是空的」的证明：包名写错、或哪天 DO 上的
        //    @TableName 换了写法，findCandidateComponents 返回空集，它们立刻红 ——
        //    而底下那条 assertTrue(offenders.isEmpty()) 会**永远通过**。
        //    一个永远通过的守卫比没有守卫更坏，所以断言顺序是「先证扫到了，再证没人违规」
        assertTrue(jsonFields.contains("QlzgProjectDO#extJson"), "没扫到项目的 extJson：" + jsonFields);
        assertTrue(jsonFields.contains("QlzgSubjectDO#extJson"), "没扫到标的的 extJson：" + jsonFields);
        assertTrue(jsonFields.contains("QlzgClientDO#extJson"), "没扫到委托方的 extJson：" + jsonFields);
        assertTrue(jsonFields.contains("QlzgMaterialDO#extJson"), "没扫到资料的 extJson：" + jsonFields);
        // ⚠️ attrs 与 ext_json 是**两列**、不是重复设计（正本在 QlzgSubjectDO 的类注释里）：
        //    attrs 是品类 schema 驱动、要进 qlzg_subject_index 投影被 R01–R48 读；
        //    ext_json 是机构自定义、永远不进投影。
        //    两列都走 JacksonTypeHandler，所以两列都要被这条守卫覆盖
        assertTrue(jsonFields.contains("QlzgSubjectDO#attrs"), "没扫到标的的 attrs：" + jsonFields);
        assertTrue(jsonFields.size() >= 5, "只扫到 " + jsonFields.size() + " 个 JSON 字段：" + jsonFields);

        assertTrue(offenders.isEmpty(), () -> "这些 DO 用 JacksonTypeHandler 映射 JSON 列，"
                + "却没有 @TableName(autoResultMap = true) —— 症状是「保存成功、刷新就没了」，"
                + "写入侧全程 200 无异常，只有查询路径上那一列恒为 null：" + offenders);
    }

    /** 这个字段是不是靠 {@code JacksonTypeHandler} 映射的（{@code EncryptTypeHandler} 那些不算） */
    private static boolean mapsWithJackson(Field field) {
        TableField tableField = field.getAnnotation(TableField.class);
        // ⚠️ typeHandler() 是【单个】Class，不是数组 —— 一个字段只能有一个 TypeHandler
        return tableField != null && JacksonTypeHandler.class.equals(tableField.typeHandler());
    }

    private static Class<?> load(String className) {
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("扫到了却加载不了：" + className, e);
        }
    }

    // ==================== 真往返 ====================

    @Test
    @DisplayName("🔴 #39④ 六种值形状写进去，selectById 逐键读得回来")
    void extJsonSurvivesInsertAndSelectById() {
        // 🔴 六种形状各来一个，因为 normalizeOne 就是按这六种分支的：
        //    少一种，那一支的映射就没被这条往返覆盖到
        Map<String, Object> written = new LinkedHashMap<>();
        written.put("risk_level", "HIGH");                        // 单值（下拉 / 单行输入）
        written.put("asset_class", List.of("ME", "ME_EQP"));       // 🔴 原生数组，不是逗号串
        written.put("internal_note", "带 空格 与中文的备注");        // 文本
        written.put("appraisal_base_date", "2026-10-01");          // 🔴 日期原样存，不重排格式
        written.put("count", 3);                                   // 数字
        written.put("flag", true);                                 // 布尔

        Long id = insertProject(written);

        QlzgProjectDO read = projectMapper.selectById(id);
        assertNotNull(read, "行没插进去");
        // 🔴 这一句就是 #39④ 要守的东西：漏了 autoResultMap，这里拿到的是 null 而不是抛异常
        assertNotNull(read.getExtJson(),
                "🔴 读回来是 null —— 库里那一列有值吗？有值就是 autoResultMap 没生效，"
                        + "也就是「保存成功、刷新就没了」；这一支不抛异常，所以只能靠断言");

        assertEquals(written.keySet(), read.getExtJson().keySet(),
                "键集合不一样（⚠️ 只比集合，不比顺序，理由见类注释）");
        for (Map.Entry<String, Object> entry : written.entrySet()) {
            // ⚠️ 数组那一项比的是 List 相等：Jackson 反序列化回来的是 ArrayList，
            //    而 List#equals 按元素比、不看实现类，所以 List.of(...) 与 ArrayList 相等
            assertEquals(entry.getValue(), read.getExtJson().get(entry.getKey()),
                    "键 " + entry.getKey() + " 的值往返之后变了形状");
        }
    }

    @Test
    @DisplayName("🔴 extJson 为 null 时读回来还是 null，不是一个空 Map——调用方靠这个区分「没填」与「本次不动这一列」")
    void nullExtJsonReadsBackAsNull() {
        Long id = insertProject(null);

        QlzgProjectDO read = projectMapper.selectById(id);
        assertNotNull(read, "行没插进去");
        // 🔴 这一条不是洁癖：QlzgProjectServiceImpl 的更新分支是
        //    if (reqVO.getExt() != null) { ...normalize(entityType, reqVO.getExt(), existing.getExtJson()) }，
        //    而 normalize 的 stored 参数**可以为 null**（新增，或那一列还是 NULL）。
        //    如果 TypeHandler 把 SQL NULL 读成一个空 Map，「这一列压根没写过」与
        //    「写过、但被清空成 {}」就变得不可区分 —— 而 QlzgExtFieldValidator 的类注释里
        //    明写着这两件事是**不同**的语义。
        assertNull(read.getExtJson(),
                "SQL NULL 被读成了空 Map：那会让「没写过」与「清空成 {}」不可区分");
    }

    // ==================== 夹具 ====================

    /** 插一行项目，只为拿到一个能 {@code selectById} 的 id；返回它的主键 */
    private Long insertProject(Map<String, Object> extJson) {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setProjectNo("PJ-ROUNDTRIP-" + System.nanoTime());
        project.setProjectName("ext_json 往返测试项目");
        project.setClientId(9001L);
        project.setCategoryCode("REAL_ESTATE_MORTGAGE_RESIDENTIAL");
        project.setExtJson(extJson);
        projectMapper.insert(project);
        assertNotNull(project.getId(), "插入之后主键没回填");
        return project.getId();
    }

}
