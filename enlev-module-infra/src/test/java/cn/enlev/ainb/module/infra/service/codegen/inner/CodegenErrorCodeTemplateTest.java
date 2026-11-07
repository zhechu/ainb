package cn.enlev.ainb.module.infra.service.codegen.inner;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.module.infra.dal.dataobject.codegen.CodegenTableDO;
import cn.enlev.ainb.module.infra.enums.codegen.CodegenFrontTypeEnum;
import cn.enlev.ainb.module.infra.enums.codegen.CodegenTemplateTypeEnum;
import com.baomidou.mybatisplus.annotation.DbType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C1：生成的错误码文件必须是一个<b>能编译的 Java 编译单元</b>
 *
 * <p>缺陷原来长这样：{@code errorcode.vm} 产出的是一段<b>裸片段</b> —— 没有 {@code package}、
 * 没有类型声明，直接就是几行 {@code ErrorCode XXX = new ErrorCode(TODO 补充编号, "...");}，
 * 却被放在 {@code enums/ErrorCodeConstants_手动操作.java} 这个<b>编译路径下的 .java 文件</b>里。
 * 于是「下载 codegen.zip → 整包解压到模块目录」这个最自然的动作，会往
 * {@code src/main/java} 里塞进一个语法非法的文件，<b>把整个模块的编译搞坏</b>，
 * 而报错指向一个谁也没手写过的文件。
 *
 * <p>🔴 41 组 golden 只逐字节比对文本，<b>看不出「这段文本能不能编译」</b>。
 * 本类补的就是这个语义：两条断言分别钉住「是编译单元」与「占位号是合法的数字字面量」。
 * 后者尤其要紧 —— 方案 V5 §5.8.2 C1 的处置原文写的是「错误码段留 {@code 1-xxx-xxx-xxx} 占位」，
 * 那串东西<b>不是合法的 int 字面量</b>，照着写就仍然编译不过，与同一句里
 * 「产出可编译骨架」自相矛盾。所以这里改用一个真数字 {@code 100_000_000}：
 * 它编译得过，又刻意落在业务码号段（十位制，1_000_000_000 ~ 1_999_999_999）之外，
 * 一旦原样合并进模块真正的 {@code ErrorCodeConstants}，
 * {@code ErrorCodeConstantsUniquenessTest} 会立刻报「不是十位制的业务码」并列出文件与行号 ——
 * 漏改号段由门禁拦，不靠人记得。
 *
 * <p>⚠️ 文件名与类名刻意保留 {@code _手动操作} 后缀，<b>不要</b>「顺手」改成
 * {@code ErrorCodeConstants.java}：同名就意味着解压时静默覆盖模块里手工维护的那份
 * 错误码登记表（qlzg 的是 1-042 号段），编译照过、测试照绿，丢得无声无息。
 *
 * @author 走进新时代
 */
public class CodegenErrorCodeTemplateTest extends CodegenEngineAbstractTest {

    private static final String ERROR_CODE_PATH = "enlev-module-infra/src/main/java/"
            + "cn/enlev/ainb/module/infra/enums/ErrorCodeConstants_手动操作.java";

    /**
     * 匹配 {@code new ErrorCode(} 之后的第一个实参
     */
    private static final Pattern FIRST_ARG = Pattern.compile("new\\s+ErrorCode\\(\\s*([^,]+),");

    private String renderErrorCodeFile(String fixture, CodegenTemplateTypeEnum templateType) {
        CodegenTableDO table = getTable(fixture)
                .setFrontType(CodegenFrontTypeEnum.VUE3_ELEMENT_PLUS.getType())
                .setTemplateType(templateType.getType());
        Map<String, String> result = codegenEngine.execute(DbType.MYSQL, table,
                getColumnList(fixture), null, null);
        String content = result.get(ERROR_CODE_PATH);
        assertTrue(content != null, "结果里没有 " + ERROR_CODE_PATH + "，实际路径：" + result.keySet());
        return content;
    }

    @Test
    @DisplayName("生成的是编译单元：有 package、有类型声明，不再是裸片段")
    public void testErrorCodeFileIsCompilationUnit() {
        String content = renderErrorCodeFile("student", CodegenTemplateTypeEnum.ONE);

        assertTrue(content.startsWith("package cn.enlev.ainb.module.infra.enums;"),
                "第一行必须是 package 声明，否则解压进 src/main/java 就是把模块编译搞坏");
        assertTrue(content.contains("public interface ErrorCodeConstants_手动操作 {"),
                "必须有自己的类型声明；类名带 _手动操作 后缀是刻意的，见类注释");
        assertTrue(content.contains("import " + ErrorCode.class.getName() + ";"),
                "ErrorCode 的全限定名要从引擎注入，模板里不写死包名");
    }

    @Test
    @DisplayName("占位错误码是合法的数字字面量，且刻意落在业务码号段之外")
    public void testPlaceholderCodeIsNumericLiteral() {
        String content = renderErrorCodeFile("student", CodegenTemplateTypeEnum.ONE);

        Matcher matcher = FIRST_ARG.matcher(content);
        int count = 0;
        while (matcher.find()) {
            String arg = matcher.group(1).trim();
            assertTrue(arg.matches("[0-9][0-9_]*"),
                    "new ErrorCode(...) 的第一个实参必须是数字字面量才能编译，实际是：" + arg
                            + "。方案原文写的 1-xxx-xxx-xxx 不是合法 int，别照抄");
            long code = Long.parseLong(arg.replace("_", ""));
            assertTrue(code < 1_000_000_000L || code > 1_999_999_999L,
                    "占位号必须落在业务码号段之外，这样原样合并进真正的 ErrorCodeConstants 时"
                            + "会被 ErrorCodeConstantsUniquenessTest 拦住；实际是 " + code);
            count++;
        }
        // 单表模板至少产出 XXX_NOT_EXISTS 一条；一条都没有说明正则失配、断言假绿
        assertEquals(1, count, "单表模板应当恰好生成 1 条错误码，实际匹配到 " + count + " 条");
    }

    @Test
    @DisplayName("树表模板的多条错误码同样都是合法字面量")
    public void testTreeTemplatePlaceholderCodes() {
        // 🔴 树表只能用 category fixture：initBindingMap 在 isTree 时会无条件取
        //    treeParentColumn.getJavaField()，student 没设 treeParentColumnId，换过去就是 NPE
        String content = renderErrorCodeFile("category", CodegenTemplateTypeEnum.TREE);

        Matcher matcher = FIRST_ARG.matcher(content);
        int count = 0;
        while (matcher.find()) {
            assertTrue(matcher.group(1).trim().matches("[0-9][0-9_]*"),
                    "树表分支里混进了不是数字的占位：" + matcher.group(1));
            count++;
        }
        assertTrue(count >= 5, "树表模板应当生成 NOT_EXISTS 加 5 条树专属错误码，实际 " + count + " 条");
    }

}
