package cn.enlev.ainb.module.infra.framework.datainterface.core.script;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ScriptPostProcessor} 的单元测试
 *
 * 执行任意脚本是本功能最大的安全风险面，沙箱限制必须逐条验证真的生效，
 * 而不是「配了选项就以为安全」。
 *
 * @author 走进新时代
 */
class ScriptPostProcessorTest {

    private final ScriptPostProcessor processor = new ScriptPostProcessor();

    private List<Map<String, Object>> sampleData() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("id", 1);
        a.put("name", "A");
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("id", 2);
        b.put("name", "B");
        return List.of(a, b);
    }

    // ==================== 基础功能 ====================

    @Test
    @DisplayName("脚本为空：原样返回，不产生额外开销")
    void testBlankScript() {
        Object data = sampleData();
        assertSame(data, processor.process(null, data));
        assertSame(data, processor.process("", data));
        assertSame(data, processor.process("   ", data));
    }

    @Test
    @DisplayName("原样返回 data")
    void testReturnData() {
        Object result = processor.process("return data;", sampleData());
        assertInstanceOf(List.class, result);
        assertEquals(2, ((List<?>) result).size());
    }

    @Test
    @DisplayName("字段映射：把结果转成下拉框需要的结构")
    void testMapFields() {
        Object result = processor.process(
                "return data.map(function(r){ return { value: r.id, label: r.name }; });",
                sampleData());
        assertInstanceOf(List.class, result);
        List<?> list = (List<?>) result;
        assertEquals(2, list.size());
        Map<?, ?> first = (Map<?, ?>) list.get(0);
        assertEquals(1L, first.get("value"), "整数不该变成小数");
        assertEquals("A", first.get("label"));
    }

    @Test
    @DisplayName("过滤")
    void testFilter() {
        Object result = processor.process(
                "return data.filter(function(r){ return r.id > 1; });", sampleData());
        assertEquals(1, ((List<?>) result).size());
    }

    @Test
    @DisplayName("返回标量")
    void testScalar() {
        assertEquals(2L, processor.process("return data.length;", sampleData()));
        assertEquals("hello", processor.process("return 'hello';", sampleData()));
        assertEquals(true, processor.process("return true;", sampleData()));
        assertNull(processor.process("return null;", sampleData()));
    }

    @Test
    @DisplayName("整数与小数分别映射，避免 1 变成 1.0")
    void testNumberType() {
        assertEquals(3L, processor.process("return 1 + 2;", null));
        assertEquals(1.5, processor.process("return 3 / 2;", null));
    }

    // ==================== 沙箱限制 ====================

    @Test
    @DisplayName("⚠️ 禁止访问 Java 类")
    void testSandbox_noJavaType() {
        ServiceException ex = assertThrows(ServiceException.class, () ->
                processor.process("return Java.type('java.lang.System').getenv();", null));
        assertTrue(ex.getMessage().contains("脚本执行失败"), ex.getMessage());
    }

    @Test
    @DisplayName("⚠️ 禁止通过 Java 反射读文件")
    void testSandbox_noFileAccess() {
        assertThrows(ServiceException.class, () ->
                processor.process(
                        "var F = Java.type('java.io.File'); return new F('/').list();", null));
    }

    @Test
    @DisplayName("⚠️ 禁止创建线程")
    void testSandbox_noThread() {
        assertThrows(ServiceException.class, () ->
                processor.process(
                        "var T = Java.type('java.lang.Thread'); new T().start(); return 1;", null));
    }

    @Test
    @DisplayName("⚠️ 死循环会被超时中断，不会挂住线程")
    void testSandbox_timeout() {
        long start = System.currentTimeMillis();
        ServiceException ex = assertThrows(ServiceException.class, () ->
                processor.process("while(true){}", null));
        long cost = System.currentTimeMillis() - start;
        assertTrue(ex.getMessage().contains("超时"), ex.getMessage());
        // 上限从常量推导，不写死数字 —— 这个超时值曾被悄悄从 2 秒改成 10 秒，
        // 而注释与本用例都没跟着动，于是测试红了很久没人当回事。
        // 引用常量之后，改值要么连带改这里，要么立刻暴露成失败
        long limit = ScriptPostProcessor.TIMEOUT_MS * 3;
        assertTrue(cost < limit,
                "应在超时后尽快返回，上限 " + limit + "ms，实际耗时 " + cost + "ms");
    }

    @Test
    @DisplayName("⚠️ 脚本过长拒绝")
    void testSandbox_tooLong() {
        String longScript = "var x = 1;".repeat(ScriptPostProcessor.MAX_SCRIPT_LENGTH);
        assertThrows(ServiceException.class, () -> processor.process(longScript, null));
    }

    @Test
    @DisplayName("语法错误：报明确的失败原因")
    void testSyntaxError() {
        ServiceException ex = assertThrows(ServiceException.class, () ->
                processor.process("return {{{;", null));
        assertTrue(ex.getMessage().contains("脚本执行失败"), ex.getMessage());
    }

    @Test
    @DisplayName("运行时错误：报失败而非静默返回 null")
    void testRuntimeError() {
        assertThrows(ServiceException.class, () ->
                processor.process("return undefinedVariable.foo;", null));
    }

    @Test
    @DisplayName("校验方法可单独调用（保存时用）")
    void testValidateScript() {
        assertDoesNotThrow(() -> processor.validateScript(null));
        assertDoesNotThrow(() -> processor.validateScript("return data;"));
        assertThrows(ServiceException.class, () ->
                processor.validateScript("x".repeat(ScriptPostProcessor.MAX_SCRIPT_LENGTH + 1)));
    }

    @Test
    @DisplayName("data 为 null 时脚本仍可执行")
    void testNullData() {
        assertEquals("ok", processor.process("return 'ok';", null));
    }

}
