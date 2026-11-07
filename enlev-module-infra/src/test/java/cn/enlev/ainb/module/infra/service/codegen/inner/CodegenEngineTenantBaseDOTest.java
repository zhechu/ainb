package cn.enlev.ainb.module.infra.service.codegen.inner;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.infra.dal.dataobject.codegen.CodegenColumnDO;
import cn.enlev.ainb.module.infra.dal.dataobject.codegen.CodegenTableDO;
import cn.enlev.ainb.module.infra.enums.codegen.CodegenFrontTypeEnum;
import cn.enlev.ainb.module.infra.enums.codegen.CodegenTemplateTypeEnum;
import com.baomidou.mybatisplus.annotation.DbType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C3：表里有 {@code tenant_id} 列时，生成的 DO 必须 {@code extends TenantBaseDO}
 *
 * <p>🔴 这条为什么不能靠 41 组 golden 兜：{@code src/test/resources/codegen/table/} 下
 * 的 student / contact / teacher / category 四份 fixture <b>一个 tenant_id 列都没有</b>
 * （实测 {@code grep -rl tenant_id} 在整个 codegen 测试资源目录下 0 命中）。
 * 所以改 {@code do.vm} 的继承判据，41 组 golden 一个字节都不会变 —— 全绿，但什么都没验到。
 * 本类就是补这个洞：它断言的是<b>两个分支</b>，而不只是新增的那一个。
 *
 * <p>缺陷本身的后果不是运行时崩：MP 的 {@code TenantLineInnerInterceptor} 在 SQL 层
 * 照样补 {@code WHERE tenant_id = ?}。真正坏的是 Java 侧 —— DO 上没有 {@code getTenantId()}，
 * 于是任何想在代码里读租户编号的逻辑只能拿到 null，而且与本仓已有的 35 个
 * {@code extends TenantBaseDO} 的 DO 约定不一致。这类「不炸但错」的缺陷最容易一路带到线上。
 *
 * @author 走进新时代
 */
public class CodegenEngineTenantBaseDOTest extends CodegenEngineAbstractTest {

    /** student fixture 生成出来的 DO 在结果 Map 里的 key */
    private static final String STUDENT_DO_PATH = "enlev-module-infra/src/main/java/"
            + "cn/enlev/ainb/module/infra/dal/dataobject/demo/InfraStudentDO.java";
    /** 子表 contact（className = InfraStudentContact）的 DO 路径，do_sub.vm 走的是另一条模板 */
    private static final String CONTACT_DO_PATH = "enlev-module-infra/src/main/java/"
            + "cn/enlev/ainb/module/infra/dal/dataobject/demo/InfraStudentContactDO.java";

    /**
     * 造一个 tenant_id 列，字段映射与 {@code CodegenBuilder} 的产物一致
     */
    private static CodegenColumnDO tenantColumn() {
        CodegenColumnDO column = new CodegenColumnDO();
        column.setId(999L);
        column.setColumnName("tenant_id");
        column.setDataType("BIGINT");
        column.setColumnComment("租户编号");
        column.setJavaType("Long");
        // 🔴 模板的判据是 javaField 而不是 columnName，所以这个值必须与
        //    CodegenBuilder.TENANT_ID_FIELD 一致，否则测的是另一条分支
        column.setJavaField("tenantId");
        return column;
    }

    private static List<CodegenColumnDO> withTenantColumn(List<CodegenColumnDO> columns) {
        List<CodegenColumnDO> result = new ArrayList<>(columns);
        result.add(tenantColumn());
        return result;
    }

    private static CodegenTableDO studentTable(CodegenTemplateTypeEnum templateType) {
        return getTable("student")
                .setFrontType(CodegenFrontTypeEnum.VUE3_ELEMENT_PLUS.getType())
                .setTemplateType(templateType.getType());
    }

    @Test
    @DisplayName("有 tenant_id 列：DO 继承 TenantBaseDO，且不重复声明 tenantId 字段")
    public void testDoWithTenantIdExtendsTenantBaseDO() {
        Map<String, String> result = codegenEngine.execute(DbType.MYSQL,
                studentTable(CodegenTemplateTypeEnum.ONE),
                withTenantColumn(getColumnList("student")), null, null);

        String content = result.get(STUDENT_DO_PATH);
        assertTrue(content.contains("extends TenantBaseDO"),
                "表里有 tenant_id 就该继承 TenantBaseDO，实际生成：\n" + firstLines(content));
        assertTrue(content.contains("import " + TenantBaseDO.class.getName() + ";"),
                "继承类的全限定名要 import 进来，模板里不写死包名");
        // 🔴 baseDOFields 已经含 tenantId，所以字段本身不该再声明一遍 —— 重复定义会遮蔽父类字段，
        //    编译不报错，但 MP 填充与 getter 走的是子类那个，租户编号永远读不到
        assertFalse(content.contains("private Long tenantId;"),
                "tenantId 由 TenantBaseDO 提供，子类不该再声明一遍");
        assertFalse(content.contains("import " + baseDoName() + ";"),
                "已经继承 TenantBaseDO 了，就不该再 import BaseDO");
    }

    @Test
    @DisplayName("没有 tenant_id 列：DO 仍继承 BaseDO（守住另一条分支，别改成无条件 TenantBaseDO）")
    public void testDoWithoutTenantIdStillExtendsBaseDO() {
        Map<String, String> result = codegenEngine.execute(DbType.MYSQL,
                studentTable(CodegenTemplateTypeEnum.ONE),
                getColumnList("student"), null, null);

        String content = result.get(STUDENT_DO_PATH);
        assertTrue(content.contains("extends BaseDO"),
                "没有 tenant_id 就该继承 BaseDO，实际生成：\n" + firstLines(content));
        assertTrue(content.contains("import " + baseDoName() + ";"));
        assertFalse(content.contains("TenantBaseDO"),
                "无租户列的表（例如平台级 infra_ 表）不该被拖进多租户基类");
    }

    @Test
    @DisplayName("主子表：子表自己有 tenant_id 时，do_sub.vm 生成的子表 DO 也要继承 TenantBaseDO")
    public void testSubDoWithTenantIdExtendsTenantBaseDO() {
        // 主表不带 tenant_id、子表带 —— 刻意让两者不同，才能证明 do_sub.vm 遍历的是
        // $subColumns 而不是主表的 $columns（写成 $columns 的话这条会假绿）
        CodegenTableDO contactTable = getTable("contact")
                .setTemplateType(CodegenTemplateTypeEnum.SUB.getType())
                .setFrontType(CodegenFrontTypeEnum.VUE3_ELEMENT_PLUS.getType())
                .setSubJoinColumnId(100L).setSubJoinMany(true);

        Map<String, String> result = codegenEngine.execute(DbType.MYSQL,
                studentTable(CodegenTemplateTypeEnum.MASTER_NORMAL),
                getColumnList("student"),
                Arrays.asList(contactTable),
                Arrays.asList(withTenantColumn(getColumnList("contact"))));

        String subContent = result.get(CONTACT_DO_PATH);
        assertTrue(subContent.contains("extends TenantBaseDO"),
                "子表有 tenant_id 就该继承 TenantBaseDO，实际生成：\n" + firstLines(subContent));
        assertTrue(result.get(STUDENT_DO_PATH).contains("extends BaseDO"),
                "主表没有 tenant_id，应当仍是 BaseDO —— 跟着子表一起变说明模板取错了字段数组");
    }

    private static String baseDoName() {
        return cn.enlev.ainb.framework.mybatis.core.dataobject.BaseDO.class.getName();
    }

    /**
     * 断言失败时把生成物的开头打出来，省得为了看一行 extends 去翻整个文件
     */
    private static String firstLines(String content) {
        if (content == null) {
            return "<结果里没有这个文件>";
        }
        String[] lines = content.split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(lines.length, 20); i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

}
