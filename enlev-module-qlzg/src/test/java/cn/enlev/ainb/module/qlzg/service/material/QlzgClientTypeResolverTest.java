package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link QlzgClientTypeResolver} 的判定链守卫 —— 钉住 D14 的 {@code X-Client-Type} 定稿
 *
 * <h3>🔴 这一组测试真正守的不是「判对了」，是「判错了也不出声」这件事</h3>
 * 端标识判定链的每一支失败都<b>不抛异常</b>：认不出的头继续往下走，UA 对不上就看 terminal，
 * terminal 也没有就兜 {@code web}。整套链条走完，账单上那一列一定有值、一定合法。
 * 于是「桌面端发了个拼错的头」在数据上的表现是<b>桌面端流量恒为 0</b>，
 * 与「压根没人用桌面端」完全一样 —— 而 §9.6 说这一列缺失等于历史计量数据永久缺一块，
 * 补不回来。所以判定的<b>顺序</b>与<b>认不出的时候怎么走</b>必须被钉住，
 * 它们是唯一能被机器发现的部分。
 *
 * @author 走进新时代
 */
@DisplayName("上传端判定：X-Client-Type 定稿与降级顺序")
class QlzgClientTypeResolverTest {

    private final QlzgClientTypeResolver resolver = new QlzgClientTypeResolver();

    @AfterEach
    void tearDown() {
        // 不清掉会漏到下一个测试：RequestContextHolder 是 ThreadLocal，
        // 而 surefire 默认在同一个线程上跑完整个类
        RequestContextHolder.resetRequestAttributes();
    }

    /**
     * 🔴 头名定稿为 {@code X-Client-Type}，不是本仓原来那个 {@code X-Enlev-Client}
     *
     * <p>改名窗口只有现在：从来没有客户端发过旧名（Web 端不发、移动端已移出 MVP、
     * 桌面端本体在 I23），所以零迁移成本。放着不改的后果是 I23 照 §9.6 发出
     * {@code X-Client-Type}、服务端静默忽略、兜到 {@code web}，全程不报错。
     *
     * <p>⚠️ 刻意<b>不</b>同时认两个名字：那样错的那个会一直能用，
     * 也就永远没人发现客户端发错了。D14 要的是定稿，不是宽容。
     */
    @Test
    @DisplayName("头名是 X-Client-Type（D14 定稿），旧名 X-Enlev-Client 不再被认")
    void headerNameIsFinalizedAsXClientType() {
        assertEquals("X-Client-Type", QlzgClientTypeResolver.HEADER_CLIENT);

        givenRequest(request -> request.addHeader("X-Enlev-Client", "desktop"));
        assertEquals(FileUsageClientTypeEnum.WEB, resolver.resolve(),
                "旧头名必须被忽略，否则「定稿」等于没定");

        givenRequest(request -> request.addHeader("X-Client-Type", "desktop"));
        assertEquals(FileUsageClientTypeEnum.DESKTOP, resolver.resolve());
    }

    @Test
    @DisplayName("头里的取值大小写不敏感，认不出的一律继续往下判")
    void headerValueIsCaseInsensitive() {
        givenRequest(request -> request.addHeader("X-Client-Type", "  DESKTOP  "));
        assertEquals(FileUsageClientTypeEnum.DESKTOP, resolver.resolve());

        givenRequest(request -> request.addHeader("X-Client-Type", "Open_Api"));
        assertEquals(FileUsageClientTypeEnum.OPEN_API, resolver.resolve());
    }

    /**
     * 🔴 认不出的头<b>不</b>立刻兜到 web，而是让判定链走完
     *
     * <p>这一条是本测试组里最要紧的：一个拼错的头（{@code Desktpo}）如果直接兜成 web，
     * UA 那一步就永远走不到了，而 UA 本来能认出它是桌面端。
     * 表现是「桌面端上线了、账单上桌面端流量恒为 0」，不报错、不告警。
     */
    @Test
    @DisplayName("拼错的头不会挡住后面的 UA 判定")
    void unknownHeaderValueDoesNotShortCircuitTheChain() {
        givenRequest(request -> {
            request.addHeader("X-Client-Type", "Desktpo");
            request.addHeader("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) EnlevDesktop/1.0 Chrome/120");
        });
        assertEquals(FileUsageClientTypeEnum.DESKTOP, resolver.resolve());
    }

    @Test
    @DisplayName("拼错的头 + 没有任何别的信号时才兜到 web")
    void unknownHeaderValueFallsBackToWebWhenNothingElseMatches() {
        givenRequest(request -> {
            request.addHeader("X-Client-Type", "Desktpo");
            request.addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120");
        });
        assertEquals(FileUsageClientTypeEnum.WEB, resolver.resolve());
    }

    @Test
    @DisplayName("三个桌面端 UA 标记都认，且不看大小写以外的位置")
    void desktopUserAgentMarkersAreRecognized() {
        for (String marker : new String[]{"EnlevDesktop", "QLZGDesktop", "LocalBridge"}) {
            givenRequest(request -> request.addHeader("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " + marker + "/2.1"));
            assertEquals(FileUsageClientTypeEnum.DESKTOP, resolver.resolve(),
                    "UA 标记 " + marker + " 没被认出来");
        }
    }

    /**
     * 🔴 顺序是有讲究的：越具体的信号越先看
     *
     * <p>反过来先看 {@code terminal} 的话，一个内嵌 WebView 的桌面客户端
     * （UA 里带着 {@code Chrome}，{@code terminal} 又可能被设成 10）会被判成 {@code app}，
     * 而它其实是 {@code desktop}。这类误判<b>不报错</b>，只是账单上少一个端。
     */
    @Test
    @DisplayName("桌面端内嵌 WebView：UA 标记压过 terminal 头，不误判成 app")
    void desktopUserAgentBeatsTerminalHeader() {
        givenRequest(request -> {
            request.addHeader("User-Agent", "Mozilla/5.0 LocalBridge/2.1 Chrome/120");
            request.addHeader("terminal", "10");
        });
        assertEquals(FileUsageClientTypeEnum.DESKTOP, resolver.resolve());
    }

    @Test
    @DisplayName("只有 terminal 头（会员/小程序端的约定）时判成 app")
    void terminalHeaderAloneMapsToApp() {
        givenRequest(request -> request.addHeader("terminal", "10"));
        assertEquals(FileUsageClientTypeEnum.APP, resolver.resolve());
    }

    @Test
    @DisplayName("terminal=0（UNKNOWN）不算信号，继续兜到 web")
    void unknownTerminalIsNotASignal() {
        givenRequest(request -> request.addHeader("terminal", "0"));
        assertEquals(FileUsageClientTypeEnum.WEB, resolver.resolve());
    }

    @Test
    @DisplayName("管理端 Vue3 什么头都不发 → web（这是 MVP 期唯一会出现的真实取值）")
    void plainAdminRequestIsWeb() {
        givenRequest(request -> request.addHeader("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"));
        assertEquals(FileUsageClientTypeEnum.WEB, resolver.resolve());
    }

    @Test
    @DisplayName("无请求上下文（定时任务 / MQ 消费）兜到 web，不抛异常")
    void noRequestContextFallsBackToWeb() {
        RequestContextHolder.resetRequestAttributes();
        assertEquals(FileUsageClientTypeEnum.WEB, resolver.resolve());
        assertNull(resolver.resolveRawHeader());
    }

    /**
     * 🔴 {@code resolveRawHeader()} 存在的唯一理由
     *
     * <p>判定链认不出时静默兜到 web，所以「发了但没被读到」与「压根没发」在服务端数据上
     * 一模一样。把实际收到的原始值回显给客户端（{@code QlzgBridgeCapabilityRespVO.clientTypeHeader}），
     * 是这类静默失效唯一的自证手段。这一条钉住的是<b>两者的组合</b>：
     * {@code resolve()} 兜底的同时，{@code resolveRawHeader()} 必须仍然给出那个错的值。
     */
    @Test
    @DisplayName("resolveRawHeader 回显实际收到的原始值，即使它认不出来")
    void rawHeaderIsEchoedEvenWhenUnrecognized() {
        givenRequest(request -> request.addHeader("X-Client-Type", "Desktpo"));
        assertEquals(FileUsageClientTypeEnum.WEB, resolver.resolve());
        assertEquals("Desktpo", resolver.resolveRawHeader(),
                "兜底之后原始值必须还在，否则「发了但没被读到」永远查不出来");

        givenRequest(request -> {
        });
        assertNull(resolver.resolveRawHeader(), "没发这个头时应为 null，不是空串");
    }

    private void givenRequest(Consumer<MockHttpServletRequest> customizer) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        customizer.accept(request);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

}
