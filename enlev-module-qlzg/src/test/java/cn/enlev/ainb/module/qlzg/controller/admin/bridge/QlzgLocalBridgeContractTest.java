package cn.enlev.ainb.module.qlzg.controller.admin.bridge;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo.QlzgBridgeCapabilityRespVO;
import cn.enlev.ainb.module.qlzg.enums.QlzgBridgeCapabilityEnum;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import jakarta.validation.Valid;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * LocalBridge 契约守卫 —— D14 的四条断言里能被机器验的那三条
 *
 * <h3>🔴 为什么一个「什么都不干」的 Controller 值得一条守卫</h3>
 * 它在 MVP 期的全部价值就是<b>签名</b>：I23 的 Electron 调这五个端点、收这个信封，
 * 后端一行不改（D14 ③）。而「签名没变」这件事在编译期是发现不了的 ——
 * 少一个端点、改一个路径、把 {@code local-extract} 的降级写成「不支持」，
 * 全都能编译通过、测试全绿、页面照常打开。等到 I23 才发现，改的就不是签名而是全链路。
 *
 * <h3>🔴 四条被钉住的、最容易被顺手改掉的</h3>
 * <ul>
 *   <li><b>五项降级各不相同，不是一律「不支持」</b>（§16.2 那行原文点名了
 *       {@code local-extract}）。写成一律「不支持」的后果是评估师在 Web 端连资料正文都抽不出来，
 *       而服务端抽取（Tika，I1-d）其实一直好好的 —— 只是入口被这句答复挡住了。</li>
 *   <li><b>探针口径是「不带体」，而 {@code @Valid} 必须留着</b>。{@code required = false}
 *       只让体本身可选，发了体照样校验 —— 所以前端把探针兜成 {@code {}} 时会拿到 400，
 *       与「这一项能力不可用」长得完全不一样，I23 翻了 {@code nativeSupported} 前端也看不见。
 *       两侧各钉一条（前端 {@code localBridge.spec.ts}），任何一侧被单独「修好」都会露出来。</li>
 *   <li><b>权限点复用已有的，不新造 {@code qlzg:bridge:*}</b>。新权限串没有对应的按钮菜单时，
 *       {@code PermissionScanRunner} 只建出一条 {@code menu_id = NULL} 的承载行，
 *       {@code GrantDecisionService} 一句 {@code continue} 把它挡在导航集合外，
 *       而 {@code default_effect = DENY} —— 所有非超管<b>静默</b>失去这个能力，全程 200 无异常。</li>
 *   <li><b>MVP 里不存在 {@code SignProvider} 这个类型</b>（D14 ②：一个没有任何实现的接口
 *       不是抽象，是占位符；它随 {@code sign} 模块在 I30 定义）。这一条扫的是<b>全仓源码</b>，
 *       不是本模块 —— 占位符最可能被放在「看起来更合适」的 infra 或 framework 里。</li>
 * </ul>
 *
 * @author 走进新时代
 */
@DisplayName("LocalBridge 契约：五端点、降级各不相同、探针不带体、SignProvider 不存在")
class QlzgLocalBridgeContractTest {

    private QlzgLocalBridgeController controller;

    @BeforeEach
    void setUp() {
        controller = new QlzgLocalBridgeController();
        ReflectionTestUtils.setField(controller, "clientTypeResolver", new QlzgClientTypeResolver());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(QlzgClientTypeResolver.HEADER_CLIENT, "web");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ==========================================================================================
    // 形状：五个端点、路径与枚举一一对应、返回同一个信封
    // ==========================================================================================

    @Test
    @DisplayName("恰好五个端点，路径的最后一段与五项能力码一一对应")
    void exactlyFiveEndpointsMatchingTheFiveCapabilities() {
        Map<String, Method> endpoints = mappedEndpoints();
        assertEquals(5, endpoints.size(),
                "端点数不是 5：" + endpoints.keySet() + "。§9.6 / §13.4.4 都写的是 5 个，"
                        + "多一个是范围蔓延，少一个是 I23 要回来补签名");

        for (QlzgBridgeCapabilityEnum item : QlzgBridgeCapabilityEnum.values()) {
            assertTrue(endpoints.containsKey("/qlzg/bridge/" + item.getCapability()),
                    "缺端点 /qlzg/bridge/" + item.getCapability());
        }
    }

    @Test
    @DisplayName("五个端点返回同一个信封类型 CommonResult<QlzgBridgeCapabilityRespVO>")
    void everyEndpointReturnsTheSameEnvelope() {
        for (Map.Entry<String, Method> entry : mappedEndpoints().entrySet()) {
            Type generic = entry.getValue().getGenericReturnType();
            assertTrue(generic instanceof ParameterizedType, entry.getKey() + " 的返回类型不是泛型");
            ParameterizedType parameterized = (ParameterizedType) generic;
            assertEquals(CommonResult.class, parameterized.getRawType(), entry.getKey());
            assertEquals(QlzgBridgeCapabilityRespVO.class, parameterized.getActualTypeArguments()[0],
                    entry.getKey() + " 没有用共用信封。客户端只需要认一个形状，"
                            + "五套响应类型会让它写五套分支，而其中四套在 MVP 期做的事一模一样");
        }
    }

    @Test
    @DisplayName("四个 POST 的请求体是 required=false（能当探针调），但 @Valid 还在（发了体就要校验）")
    void postBodiesAreOptionalSoEndpointsWorkAsProbes() {
        int posts = 0;
        for (Map.Entry<String, Method> entry : mappedEndpoints().entrySet()) {
            RequestBody body = findRequestBody(entry.getValue());
            if (body == null) {
                continue; // GET /report-file 走查询参数
            }
            posts++;
            assertFalse(body.required(),
                    entry.getKey() + " 的请求体必填。一次纯粹的能力询问就得先凑齐一个业务 id，"
                            + "而 report-file 那一项在没有报告的项目里根本凑不出来 —— "
                            + "探针调不通，客户端就只能把「服务端怎么说」换成「前端自己写死」");

            // 🔴 另一半：required=false 只让【体本身】可选，它不关掉 @Valid，也不该关掉。
            //    实测（2026-11-04）发 {} 会回 400「projectId 不能为空」—— 这对【原生】调用方是对的，
            //    它就该被告知少了哪个字段；错的是前端把探针兜成了 {}（已改成不带体）。
            //    所以修的是前端那一侧。把 @Valid 摘掉也能让 {} 通过，但那样 I23 的实现者
            //    要是不记得加回来，一个原生客户端就能把 500 KB 的 fieldsJson 送进 WARN 日志里
            //    —— 日志注入与日志膨胀，且同样不报错
            boolean validated = Arrays.stream(entry.getValue().getParameters())
                    .anyMatch(p -> p.isAnnotationPresent(Valid.class));
            assertTrue(validated,
                    entry.getKey() + " 的请求体上没有 @Valid。字段级上界（@Size / @NotNull）"
                            + "是 I23 原生载荷唯一的约束，摘掉之后没有任何一层会补回来");
        }
        assertEquals(4, posts, "带 @RequestBody 的 POST 不是 4 个");
    }

    // ==========================================================================================
    // 权限点：复用已有的，不新造 qlzg:bridge:*
    // ==========================================================================================

    @Test
    @DisplayName("每个端点都有 @PreAuthorize，且权限点不是新造的 qlzg:bridge:*")
    void permissionPointsAreReusedNotInvented() {
        List<String> seen = new ArrayList<>();
        for (Map.Entry<String, Method> entry : mappedEndpoints().entrySet()) {
            PreAuthorize preAuthorize = entry.getValue().getAnnotation(PreAuthorize.class);
            assertNotNull(preAuthorize, entry.getKey() + " 没有 @PreAuthorize");
            String expression = preAuthorize.value();
            assertFalse(expression.contains("qlzg:bridge:"),
                    entry.getKey() + " 用了新造的 qlzg:bridge:* 权限点：" + expression
                            + "。本 Controller 没有自己的页面，新权限串在授权树里拿不到 menu_id，"
                            + "于是所有非超管静默失去这个能力（403 之外的第三种结局：连入口都不出现）");
            assertTrue(expression.contains("@ss.hasPermission("), entry.getKey() + "：" + expression);
            seen.add(expression);
        }
        assertEquals(5, seen.size());
    }

    // ==========================================================================================
    // 内容：调一遍，看信封里到底说了什么
    // ==========================================================================================

    @Test
    @DisplayName("五个端点都答得出来：nativeSupported=false、理由非空、降级方式非空、端标识非空")
    void everyEndpointAnswersWithAUsableEnvelope() {
        for (Method method : mappedEndpoints().values()) {
            QlzgBridgeCapabilityRespVO respVO = invokeWithNoPayload(method);
            String where = method.getName();

            assertNotNull(respVO.getCapability(), where);
            assertNotNull(respVO.getCapabilityName(), where);
            assertEquals(Boolean.FALSE, respVO.getNativeSupported(),
                    where + "：MVP 期恒为 false（桌面端本体在 I23）");
            assertTrue(respVO.getReason() != null && !respVO.getReason().isBlank(),
                    where + "：理由是空的。D14 ① 要的是「该做什么」，一句空的答复"
                            + "等于把用户推到「不知道下一步」");
            assertTrue(respVO.getDegradeTo() != null && !respVO.getDegradeTo().isBlank(),
                    where + "：降级方式的机器码是空的，客户端无从分支");
            assertTrue(respVO.getDegradeToName() != null && !respVO.getDegradeToName().isBlank(), where);
            assertEquals("web", respVO.getClientType(), where);
            assertEquals("web", respVO.getClientTypeHeader(),
                    where + "：原始头值没被回显。这是「发了但没被读到」唯一的自证手段");
        }
    }

    /**
     * 🔴 五项降级各不相同，其中 {@code local-extract} 尤其不能是「不支持」
     *
     * <p>§16.2 的原文：「{@code LocalBridge} 5 个 REST 端点（MVP 返回『当前端不支持，请用 Web 端』；
     * 其中 {@code local-extract} 的 Web 降级版是『服务端抽取』，不是『不支持』）」。
     */
    @Test
    @DisplayName("降级方式五项各不相同；local-extract 是服务端抽取，不是「不支持」")
    void degradationsAreDistinctAndLocalExtractIsServerExtract() {
        Map<String, String> degradeToByCapability = new LinkedHashMap<>();
        for (QlzgBridgeCapabilityEnum item : QlzgBridgeCapabilityEnum.values()) {
            degradeToByCapability.put(item.getCapability(), item.getDegradeTo());
        }
        assertEquals(5, degradeToByCapability.size());
        assertEquals(5, degradeToByCapability.values().stream().distinct().count(),
                "五项降级方式出现了重复：" + degradeToByCapability
                        + "。方案 §13.4.4 那张表是逐个写明的，全一样就等于没写");

        assertEquals("server-extract",
                QlzgBridgeCapabilityEnum.LOCAL_EXTRACT.getDegradeTo());
        assertNotNull(QlzgBridgeCapabilityEnum.LOCAL_EXTRACT.getDegradeEndpoint(),
                "local-extract 没有降级端点，那就退化成「不支持」了 —— "
                        + "而服务端抽取（Tika，I1-d）是真能干的");
        // 🔴 正向断言「说了什么」，不反向断言「没说什么」。
        //    第一版写的是 assertFalse(reason.contains("不支持"))，而理由的原话是
        //    「Web 端的降级不是『不支持』而是服务端抽取」—— 它在【否定】这个词，照样命中。
        //    一条因为在文案里解释了纪律而变红的守卫，下一个人的处置是把那句话删掉，
        //    于是规则连同它的理由一起消失
        assertTrue(QlzgBridgeCapabilityEnum.LOCAL_EXTRACT.getReason().contains("服务端抽取"),
                "local-extract 的理由没点明降级是服务端抽取");
    }

    @Test
    @DisplayName("只有 UKey 签章一项没有降级实现，且它的理由必须点名 I30")
    void onlySignWithUkeyHasNoDegradation() {
        for (QlzgBridgeCapabilityEnum item : QlzgBridgeCapabilityEnum.values()) {
            boolean noDegradation = "none".equals(item.getDegradeTo());
            assertEquals(item == QlzgBridgeCapabilityEnum.SIGN_WITH_UKEY, noDegradation,
                    item.getCapability() + " 的 degradeTo=" + item.getDegradeTo()
                            + "，与「只有签章一项没有降级」不符");
            if (noDegradation) {
                assertNull(item.getDegradeEndpoint(), item.getCapability());
                assertTrue(item.getReason().contains("I30"),
                        "签章的理由没点名 I30。写成「请用桌面端」的话，用户装完 I23 发现还是没有，"
                                + "而这句话是从我们自己的接口里出来的");
            } else {
                assertNotNull(item.getDegradeEndpoint(), item.getCapability() + " 缺降级端点");
                assertTrue(item.getDegradeEndpoint().startsWith("/admin-api/qlzg/"),
                        item.getCapability() + " 的降级端点不在 qlzg 下：" + item.getDegradeEndpoint());
                assertFalse(item.getDegradeEndpoint().startsWith("/admin-api/qlzg/bridge/"),
                        item.getCapability() + " 的降级指向了 bridge 自己。降级必须是<b>已有</b>的端点 —— "
                                + "bridge 再实现一遍同样的事就有两个真相，"
                                + "而「两个上传入口」正是 §11.1.1 三轮要求 2 花力气合并掉的东西");
            }
        }
    }

    @Test
    @DisplayName("nativeSupported 不按端标识翻：自称 desktop 也不会得到「原生可用」")
    void nativeSupportedDoesNotTrustTheClientTypeHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(QlzgClientTypeResolver.HEADER_CLIENT, "desktop");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        QlzgBridgeCapabilityRespVO respVO = invokeWithNoPayload(
                mappedEndpoints().get("/qlzg/bridge/directory-scan"));
        assertEquals("desktop", respVO.getClientType());
        assertEquals(Boolean.FALSE, respVO.getNativeSupported(),
                "按端标识翻 nativeSupported 的话，一台自称 desktop 的机器会被告知「原生可用」，"
                        + "客户端照着走原生路径 → 调用失败 → 而失败发生在客户端本机，服务端日志里什么都没有。"
                        + "判定的唯一依据是「服务端有没有实现」，不是「对面自称是谁」");
    }

    // ==========================================================================================
    // D14 ②：SignProvider 这个类型在 MVP 里根本不存在（扫全仓源码）
    // ==========================================================================================

    @Test
    @DisplayName("全仓 main 源码里不存在 SignProvider 类型——它随 sign 模块在 I30 才定义")
    void signProviderTypeDoesNotExistAnywhereInMainSources() {
        Path root = repoRoot();
        List<String> hits = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(root)) {
            List<Path> mainSources = paths
                    .filter(Files::isRegularFile)
                    .map(Path::toString)
                    .filter(p -> p.replace('\\', '/').contains("/src/main/java/"))
                    .filter(p -> !p.replace('\\', '/').contains("/target/"))
                    .map(Paths::get)
                    .toList();
            for (Path file : mainSources) {
                String name = file.getFileName().toString();
                if (name.startsWith("SignProvider")) {
                    hits.add(root.relativize(file).toString().replace('\\', '/'));
                    continue;
                }
                String text = Files.readString(file, StandardCharsets.UTF_8);
                // 只认「声明了一个类型」，不认注释里的提及 ——
                // 本仓有三处注释在解释「为什么 MVP 没有这个接口」，
                // 一条因为在注释里解释了纪律而变红的守卫，下一个人的处置是把注释删掉
                if (text.matches("(?s).*(interface|class|enum|record)\\s+SignProvider\\w*.*")) {
                    hits.add(root.relativize(file).toString().replace('\\', '/'));
                }
            }
        } catch (IOException e) {
            fail("扫不动源码树：" + e);
        }
        assertTrue(hits.isEmpty(),
                "MVP 里出现了 SignProvider 类型：" + hits + "。D14 ②：一个没有任何实现的接口"
                        + "不是抽象，是占位符，而占位符的下场是在 I30 被发现签名不对然后重改一遍");
    }

    // ==========================================================================================
    // 辅助
    // ==========================================================================================

    /** 路径（含类级前缀）→ 方法 */
    private Map<String, Method> mappedEndpoints() {
        RequestMapping classMapping = QlzgLocalBridgeController.class.getAnnotation(RequestMapping.class);
        assertNotNull(classMapping, "Controller 上没有 @RequestMapping");
        String prefix = classMapping.value()[0];
        assertEquals("/qlzg/bridge", prefix);

        Map<String, Method> endpoints = new LinkedHashMap<>();
        for (Method method : QlzgLocalBridgeController.class.getDeclaredMethods()) {
            PostMapping post = method.getAnnotation(PostMapping.class);
            if (post != null) {
                for (String path : post.value()) {
                    endpoints.put(prefix + path, method);
                }
                continue;
            }
            GetMapping get = method.getAnnotation(GetMapping.class);
            if (get != null) {
                for (String path : get.value()) {
                    endpoints.put(prefix + path, method);
                }
            }
        }
        return endpoints;
    }

    private RequestBody findRequestBody(Method method) {
        return Arrays.stream(method.getParameters())
                .map(p -> p.getAnnotation(RequestBody.class))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /**
     * 不带载荷调一遍 —— 这正是 Web 端探针的调用方式
     */
    private QlzgBridgeCapabilityRespVO invokeWithNoPayload(Method method) {
        Class<?>[] types = method.getParameterTypes();
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            args[i] = null;
        }
        try {
            Object result = method.invoke(controller, args);
            assertNotNull(result, method.getName() + " 返回了 null");
            @SuppressWarnings("unchecked")
            CommonResult<QlzgBridgeCapabilityRespVO> commonResult =
                    (CommonResult<QlzgBridgeCapabilityRespVO>) result;
            assertNotNull(commonResult.getData(), method.getName() + " 的信封是空的");
            return commonResult.getData();
        } catch (ReflectiveOperationException e) {
            return fail(method.getName() + " 调不通：" + e.getCause());
        }
    }

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 找不到就 {@code fail}，绝不退化成「只扫本模块」——
     * 占位符最可能被放在看起来更合适的 infra 或 framework 里
     */
    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParent()) {
            if (!Files.isRegularFile(dir.resolve("pom.xml"))) {
                continue;
            }
            try (Stream<Path> children = Files.list(dir)) {
                long modules = children.filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("enlev-module-"))
                        .count();
                if (modules >= 5) {
                    return dir;
                }
            } catch (IOException ignored) {
                // 这一层读不动就继续向上，最终由下面的 fail 兜住
            }
        }
        return fail("从 " + Paths.get("").toAbsolutePath() + " 向上 8 层都没找到仓库根"
                + "（认法：有 pom.xml 且直接子目录里 ≥5 个 enlev-module-*）");
    }

}
