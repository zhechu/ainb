package cn.enlev.ainb.framework.tenant.core.util;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link TenantUtils} 两个 {@code Callable} 重载的<b>异常行为</b>与<b>上下文恢复</b>测试
 *
 * <h3>🔴 这是一条回归守卫，钉的是一个已经发生过、且被绕行了三次的缺陷</h3>
 * 这两个方法以前在 {@code catch (Exception e)} 里无条件 {@code throw new RuntimeException(e)}。
 * 起因很好理解——{@code Callable#call} 声明 {@code throws Exception}，而本方法不声明，
 * 于是「必须处理受检异常」被实现成了「把所有异常都套一层壳」。代价是：
 * <ol>
 *   <li>{@link ServiceException} 被套壳后 {@code GlobalExceptionHandler} 认不出来，
 *       用户看到「系统异常」而不是「您没有执行该操作的权限：…」；</li>
 *   <li>要逐字带回错误原文的地方（模型连通性测试、AI 自修正）拿到的是一层无意义的外壳；</li>
 *   <li>最隐蔽的一条：<b>同一个方法抛出的异常类型取决于有没有租户上下文</b>。
 *       {@code InvocableHandlerMethod#invoke} 与 {@code FlowableUtils#execute} 在
 *       「无租户」那一支都是直接调用、不包装的，两支行为不一致，
 *       按其中一支的假设去 {@code catch} 必然落空。</li>
 * </ol>
 *
 * <p>本仓曾有<b>三处</b>为此绕开 {@code TenantUtils} 自己管上下文
 * （agent 的 {@code AgentExecutionContext}、ai 的 {@code AiModelServiceImpl}，
 * 外加一处测试的 {@code @DisplayName} 明说了绕行原因）。绕行是缺陷的证据，不是设计——
 * 根因修好之后，本测试负责不让它再退化回去。
 *
 * <h3>⚠️ 为什么异常类型这件事值得单独一个测试类</h3>
 * 套壳之后<b>所有功能测试照样是绿的</b>：调用方多半只 {@code catch (Exception)} 记条日志，
 * 接口照样返回、任务照样跑完。唯一可观察的后果发生在很远的前端提示框里。
 * 这种缺陷不会自己冒出来，只能靠断言钉住。
 *
 * <h3>⚠️ 为什么被测 lambda 一律先声明成 {@code Callable<Void>} 局部变量</h3>
 * {@code execute} / {@code executeIgnore} 各有 {@code Runnable} 与 {@code Callable} 两个重载，
 * 而 {@code () -> { throw x; }} 这种「只抛不返回」的块<b>两个都兼容</b>。
 * 重载决议虽然会选中 {@code Callable}，但那是 JLS 15.12.2.5 里最不容易记住的一条；
 * 万一哪次决议选了 {@code Runnable}，被测的就变成了那个<b>根本没有 catch 的</b>分支——
 * 测试依旧绿，钉的东西却换了。写成显式类型就没这个悬念。
 *
 * @author 走进新时代
 */
@DisplayName("TenantUtils：异常类型不被改写，上下文必被恢复")
public class TenantUtilsTest {

    private static final Long OUTER_TENANT_ID = 1L;
    private static final Long INNER_TENANT_ID = 121L;

    @AfterEach
    void tearDown() {
        // 🔴 必须清：surefire 在同一个 JVM、同一批线程里跑完所有测试，
        //    ThreadLocal 不清就会串到别的测试里去，而串出来的失败现场离真凶十万八千里
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("🔴 ServiceException 原样抛出——套壳后全局异常处理器就认不出来了")
    void serviceExceptionKeepsItsType() {
        ServiceException thrown = new ServiceException(403, "您没有执行该操作的权限：qlzg_report_read");
        Callable<Void> boom = () -> {
            throw thrown;
        };

        ServiceException caught = assertThrows(ServiceException.class,
                () -> TenantUtils.execute(INNER_TENANT_ID, boom));

        assertSame(thrown, caught, "必须是同一个实例，不是拷贝、也不是外壳");
        assertEquals(403, caught.getCode());
        assertEquals("您没有执行该操作的权限：qlzg_report_read", caught.getMessage());
        // 🔴 没有 cause：套壳的典型特征是 getCause() 非空、而类型退化成 RuntimeException。
        //    断言 cause 为 null，等于同时断言「中间没有人 new 过一个包装」
        assertNull(caught.getCause(), "异常被包过一层");
    }

    @Test
    @DisplayName("executeIgnore(Callable) 同样不改写异常类型")
    void executeIgnoreKeepsUncheckedType() {
        IllegalStateException thrown = new IllegalStateException("模型未配置 apiKey");
        Callable<Void> boom = () -> {
            throw thrown;
        };

        IllegalStateException caught = assertThrows(IllegalStateException.class,
                () -> TenantUtils.executeIgnore(boom));

        assertSame(thrown, caught);
        assertEquals("模型未配置 apiKey", caught.getMessage());
    }

    @Test
    @DisplayName("🔴 Error 也原样抛出——OOM / 断言失败被包成 RuntimeException 会毁掉失败现场")
    void errorKeepsItsType() {
        AssertionError thrown = new AssertionError("采样天数与预期不符");
        Callable<Void> boom = () -> {
            throw thrown;
        };

        assertSame(thrown, assertThrows(AssertionError.class,
                () -> TenantUtils.execute(INNER_TENANT_ID, boom)));
    }

    @Test
    @DisplayName("受检异常仍然包一层——本方法不声明 throws，这是它唯一的去处")
    void checkedExceptionIsWrappedWithCause() {
        IOException thrown = new IOException("connection reset by peer");
        // 🔴 这一条顺带证明「Callable 重载真的被走到了」：
        //    Runnable#run 不允许抛受检异常，所以下面这个 lambda 只可能绑到 Callable 上
        Callable<Void> boom = () -> {
            throw thrown;
        };

        RuntimeException caught = assertThrows(RuntimeException.class,
                () -> TenantUtils.execute(INNER_TENANT_ID, boom));

        assertSame(thrown, caught.getCause(), "包装可以，但不能丢掉原始异常");
        assertEquals("connection reset by peer", caught.getCause().getMessage());
    }

    @Test
    @DisplayName("🔴 抛异常之后上下文照样恢复——否则一次失败会污染这条线程上后续所有租户")
    void contextRestoredEvenWhenCallableThrows() {
        TenantContextHolder.setTenantId(OUTER_TENANT_ID);
        TenantContextHolder.setIgnore(true);
        Callable<Void> boom = () -> {
            // 先证明里面确实是内层租户，否则「恢复了」这句话毫无意义
            assertEquals(INNER_TENANT_ID, TenantContextHolder.getTenantId());
            throw new ServiceException(500, "炸了");
        };

        assertThrows(ServiceException.class, () -> TenantUtils.execute(INNER_TENANT_ID, boom));

        assertEquals(OUTER_TENANT_ID, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore(), "调用前的 ignore 标记要原样还回去");
    }

    @Test
    @DisplayName("Runnable 重载抛异常后同样恢复（它本来就没有 catch）")
    void contextRestoredEvenWhenRunnableThrows() {
        TenantContextHolder.setTenantId(OUTER_TENANT_ID);
        Runnable boom = () -> {
            throw new IllegalStateException("炸了");
        };

        assertThrows(IllegalStateException.class,
                () -> TenantUtils.execute(INNER_TENANT_ID, boom));

        assertEquals(OUTER_TENANT_ID, TenantContextHolder.getTenantId());
    }

    @Test
    @DisplayName("🔴 execute 强制关掉 ignore——「忽略租户」的调用方不能顺手把内层也变成跨租户")
    void executeForcesIgnoreOff() {
        TenantContextHolder.setTenantId(OUTER_TENANT_ID);
        TenantContextHolder.setIgnore(true);

        Long seen = TenantUtils.execute(INNER_TENANT_ID, () -> {
            assertFalse(TenantContextHolder.isIgnore(),
                    "外层是 ignore 模式，但内层必须是「按 tenantId 过滤」，否则计量流水会写成无主的");
            return TenantContextHolder.getTenantId();
        });

        assertEquals(INNER_TENANT_ID, seen);
        assertTrue(TenantContextHolder.isIgnore(), "出了 execute 要还回外层的 ignore");
        assertEquals(OUTER_TENANT_ID, TenantContextHolder.getTenantId());
    }

    @Test
    @DisplayName("嵌套 execute：内层跑完，外层看到的还是自己的租户")
    void nestedExecuteRestoresEachLevel() {
        TenantContextHolder.setTenantId(OUTER_TENANT_ID);

        TenantUtils.execute(OUTER_TENANT_ID, () -> {
            Long inner = TenantUtils.execute(INNER_TENANT_ID, () -> TenantContextHolder.getTenantId());
            assertEquals(INNER_TENANT_ID, inner);
            // 🔴 这一句是嵌套场景的真正考点：内层的 finally 必须把 tenantId 还成外层的值，
            //    而不是还成 null。还成 null 的话外层后半段就成了「无租户」，
            //    拦截器要么放行要么报错——两种都比「用错租户」更难查
            assertEquals(OUTER_TENANT_ID, TenantContextHolder.getTenantId());
        });

        assertEquals(OUTER_TENANT_ID, TenantContextHolder.getTenantId());
    }

    @Test
    @DisplayName("executeIgnore(Runnable) 结束时把 ignore 还回去")
    void executeIgnoreRestoresFlag() {
        TenantContextHolder.setIgnore(false);

        TenantUtils.executeIgnore(() -> assertTrue(TenantContextHolder.isIgnore()));

        assertFalse(TenantContextHolder.isIgnore());
    }

    @Test
    @DisplayName("正常返回值原样传出，不吞不改")
    void returnsCallableResult() {
        String result = TenantUtils.execute(INNER_TENANT_ID,
                () -> "ok-" + TenantContextHolder.getTenantId());

        assertEquals("ok-" + INNER_TENANT_ID, result);
    }

}
