package cn.enlev.ainb.module.infra.framework.datamodel.core;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.module.infra.framework.datamodel.config.DataModelProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 建模规范校验的单元测试（P0b / R5 R6 R7 R8）
 *
 * <p>与 {@link SqlSafeGuardTest} 的分工：那组守的是<b>防注入</b>（别把库搞坏），
 * 这组守的是<b>建模规范</b>（别把库搞乱）。前者不可关，后者可配置关闭 ——
 * 所以每条规则都要有「关掉后放行」的用例，否则配置项形同虚设。
 *
 * @author 走进新时代
 */
public class SqlSafeGuardConventionTest {

    @Nested
    @DisplayName("R6 snake_case 命名")
    class SnakeCase {

        @Test
        @DisplayName("规范名字：通过")
        void testValid() {
            assertTrue(SqlSafeGuard.isSnakeCase("biz_order"));
            assertTrue(SqlSafeGuard.isSnakeCase("biz_order_item_2"));
            assertTrue(SqlSafeGuard.isSnakeCase("id"));
            assertTrue(SqlSafeGuard.isSnakeCase("tenant_id"));
        }

        @Test
        @DisplayName("驼峰：拒绝 —— Linux 下 lower_case_table_names=0 时表名大小写敏感")
        void testCamelCaseRejected() {
            assertFalse(SqlSafeGuard.isSnakeCase("myTableName"));
            assertFalse(SqlSafeGuard.isSnakeCase("BizOrder"));
            assertFalse(SqlSafeGuard.isSnakeCase("biz_Order"));
        }

        @Test
        @DisplayName("下划线开头或结尾：拒绝")
        void testUnderscoreEdgeRejected() {
            assertFalse(SqlSafeGuard.isSnakeCase("_biz_order"));
            assertFalse(SqlSafeGuard.isSnakeCase("biz_order_"));
        }

        @Test
        @DisplayName("数字开头、单字符、空：拒绝")
        void testOtherInvalid() {
            assertFalse(SqlSafeGuard.isSnakeCase("1biz"));
            assertFalse(SqlSafeGuard.isSnakeCase("a"));
            assertFalse(SqlSafeGuard.isSnakeCase(""));
            assertFalse(SqlSafeGuard.isSnakeCase(null));
        }

        @Test
        @DisplayName("表名不规范时抛出，且错误信息带上表名")
        void testCheckTableName() {
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> SqlSafeGuard.checkTableNameSnakeCase("myTable", true));
            assertTrue(ex.getMessage().contains("myTable"), ex.getMessage());
        }

        @Test
        @DisplayName("🔴 关掉开关后放行 —— 否则存量库根本接不进来")
        void testDisabled() {
            assertDoesNotThrow(() -> SqlSafeGuard.checkTableNameSnakeCase("myTable", false));
            assertDoesNotThrow(() -> SqlSafeGuard.checkColumnNameSnakeCase("myColumn", false));
        }
    }

    @Nested
    @DisplayName("R5 业务表前缀")
    class TablePrefix {

        /** 🔴 多值（V5 §5.9.1 F2）：平台同时有通用表与启凌智估的台账表，单值前缀下二者只能取其一 */
        private final List<String> prefixes = List.of("biz_", SqlSafeGuard.QLZG_APP_PREFIX);

        @Test
        @DisplayName("带前缀：通过；大小写不敏感")
        void testValid() {
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix("biz_order", true, prefixes));
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix("BIZ_ORDER", true, prefixes));
        }

        @Test
        @DisplayName("🔴 清单里任意一项命中都放行 —— 单值前缀时 qlzg_app_survey 建不出来")
        void testAnyPrefixInTheListIsAccepted() {
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix(
                    "qlzg_app_survey", true, prefixes));
            // 顺序不该有影响：命中判断是 anyMatch，不是「只看第一项」
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix(
                    "qlzg_app_survey", true, List.of(SqlSafeGuard.QLZG_APP_PREFIX, "biz_")));
        }

        @Test
        @DisplayName("🔴 不带前缀：拒绝 —— abc / t1 / yonghubiao 这类名字此前全都合法")
        void testMissingPrefixRejected() {
            for (String name : new String[]{"abc", "t1", "yonghubiao", "order_main", "qlzg_case"}) {
                ServiceException ex = assertThrows(ServiceException.class,
                        () -> SqlSafeGuard.checkBusinessTablePrefix(name, true, prefixes),
                        "应当拒绝：" + name);
                // 🔴 报错里要把【整份清单】说出来，不能只报第一项。
                //    只报第一项的话，一个拿 qlzg_app_ 建表被拒的人会被指向 biz_，
                //    照做之后表建成了、归属却错了，而后端两边都放行、没人报错
                assertTrue(ex.getMessage().contains("biz_"), ex.getMessage());
                assertTrue(ex.getMessage().contains(SqlSafeGuard.QLZG_APP_PREFIX), ex.getMessage());
            }
        }

        @Test
        @DisplayName("关掉开关、或前缀配成空：放行")
        void testDisabled() {
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix("abc", false, prefixes));
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix("abc", true, List.of()));
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix("abc", true, null));
            // 清单里全是空白项 ⟹ 等于没配，不能因为「清单非空」就拒绝一切
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix(
                    "abc", true, Arrays.asList("", "  ", null)));
        }

        @Test
        @DisplayName("前缀白名单与框架表黑名单是两道独立关卡")
        void testIndependentFromBlacklist() {
            // system_users 撞黑名单，但它也不带 biz_ 前缀 —— 两道各自都能拦住它
            assertThrows(ServiceException.class,
                    () -> SqlSafeGuard.checkBusinessTablePrefix("system_users", true, prefixes));
            assertThrows(ServiceException.class,
                    () -> SqlSafeGuard.checkNotFrameworkTable("system_users"));
            // 反过来：biz_ 开头的表过了白名单，黑名单也放它过
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix("biz_order", true, prefixes));
            assertDoesNotThrow(() -> SqlSafeGuard.checkNotFrameworkTable("biz_order"));
        }

        /**
         * 🔴 钉住对 V5 §5.9.2 决策表的那处改判：{@code qlzg_} 【没有】进
         * {@code SystemTablePolicy.RESERVED_MODULE}。理由写在 {@code SqlSafeGuard.QLZG_APP_PREFIX} 上。
         *
         * <p>照那张表字面做的后果是：{@code qlzg_app_survey} 同时命中「必须以此开头」（F2 白名单）
         * 与「不许以此开头」（黑名单），于是 F2 刚放开的表立刻被拦死 ——
         * 而两份名单分属两个模块，谁都不会红，只有用户建不出表。
         */
        @Test
        @DisplayName("🔴 qlzg_ 不在框架黑名单里，否则 F2 放开的 qlzg_app_ 会被它自己否掉")
        void testQlzgIsNotABlacklistedPrefix() {
            // qlzg_app_survey 两道关都要过：白名单命中 qlzg_app_，黑名单不含 qlzg_
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix("qlzg_app_survey", true, prefixes));
            assertDoesNotThrow(() -> SqlSafeGuard.checkNotFrameworkTable("qlzg_app_survey"));
            // 平台表名靠【白名单】拦，不靠黑名单 —— 拦它的错误码是「必须以前缀开头」，
            // 不是「撞上框架表」。后者会让人去改 SystemTablePolicy，方向是错的
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> SqlSafeGuard.checkBusinessTablePrefix("qlzg_case", true, prefixes));
            assertTrue(ex.getMessage().contains("qlzg_app_"), ex.getMessage());
            assertDoesNotThrow(() -> SqlSafeGuard.checkNotFrameworkTable("qlzg_case"));
        }
    }

    @Nested
    @DisplayName("🔴 F6 受管但禁物理 DROP 的前缀")
    class DropForbidden {

        @Test
        @DisplayName("qlzg_app_ 一律拒；大小写不敏感")
        void testQlzgAppIsForbidden() {
            for (String name : new String[]{"qlzg_app_survey", "qlzg_app_", "QLZG_APP_SURVEY"}) {
                ServiceException ex = assertThrows(ServiceException.class,
                        () -> SqlSafeGuard.checkTableDroppable(name), "应当拒绝：" + name);
                assertTrue(ex.getMessage().contains(name), ex.getMessage());
            }
        }

        @Test
        @DisplayName("🔴 通用 biz_ 表不在禁令里 —— 禁的是「整张都是机构台账」的那一类")
        void testGenericBusinessTableIsStillDroppable() {
            assertDoesNotThrow(() -> SqlSafeGuard.checkTableDroppable("biz_order"));
            assertDoesNotThrow(() -> SqlSafeGuard.checkTableDroppable("test_demo"));
            assertDoesNotThrow(() -> SqlSafeGuard.checkTableDroppable(null));
        }

        @Test
        @DisplayName("🔴 前缀必须完整命中：qlzg_apple_ 不是 qlzg_app_")
        void testThePrefixIsNotASubstringMatch() {
            // startsWith 天然满足这条，但它是「qlzg_app 与 qlzg_apple 撞名」时唯一的防线，
            // 一旦有人把它改成 contains，一张叫 biz_qlzg_app_x 的通用表就会被误禁
            assertDoesNotThrow(() -> SqlSafeGuard.checkTableDroppable("qlzg_apple_survey"));
            assertDoesNotThrow(() -> SqlSafeGuard.checkTableDroppable("biz_qlzg_app_survey"));
        }

        @Test
        @DisplayName("🔴 禁 DROP 的前缀必须同时在建表白名单里 —— 否则这条禁令守着一个建不出来的表")
        void testEveryDropForbiddenPrefixIsAlsoInTheDefaultWhitelist() {
            List<String> defaults = new DataModelProperties().resolveTablePrefixes();
            for (String forbidden : SqlSafeGuard.DROP_FORBIDDEN_PREFIXES) {
                assertTrue(defaults.contains(forbidden),
                        "禁 DROP 的前缀 " + forbidden + " 不在建表白名单 " + defaults
                                + " 里：机构建不出这种表，那条 DROP 禁令就是空转");
            }
        }
    }

    @Nested
    @DisplayName("R7 索引名前缀")
    class IndexPrefix {

        @Test
        @DisplayName("uk_ 配唯一索引、idx_ 配普通索引：通过")
        void testValid() {
            assertDoesNotThrow(() -> SqlSafeGuard.checkIndexNamePrefix("uk_order_no", true, true));
            assertDoesNotThrow(() -> SqlSafeGuard.checkIndexNamePrefix("idx_create_time", false, true));
        }

        @Test
        @DisplayName("🔴 前缀与索引类型不匹配：拒绝")
        void testMismatchRejected() {
            // 唯一索引用了 idx_
            assertThrows(ServiceException.class,
                    () -> SqlSafeGuard.checkIndexNamePrefix("idx_order_no", true, true));
            // 普通索引用了 uk_
            assertThrows(ServiceException.class,
                    () -> SqlSafeGuard.checkIndexNamePrefix("uk_create_time", false, true));
            // 完全没前缀
            assertThrows(ServiceException.class,
                    () -> SqlSafeGuard.checkIndexNamePrefix("order_no_index", false, true));
        }

        @Test
        @DisplayName("关掉开关：放行")
        void testDisabled() {
            assertDoesNotThrow(() -> SqlSafeGuard.checkIndexNamePrefix("whatever", true, false));
        }
    }

    @Nested
    @DisplayName("R8 注释质量下限")
    class CommentQuality {

        @Test
        @DisplayName("正常注释：通过")
        void testValid() {
            assertTrue(SqlSafeGuard.isMeaningfulComment("订单号", "order_no"));
            assertTrue(SqlSafeGuard.isMeaningfulComment("Order No", "order_no"));
            assertTrue(SqlSafeGuard.isMeaningfulComment("金额（元）", "amount"));
        }

        @Test
        @DisplayName("🔴 空、纯空格：拒绝 —— 表注释此前走 @NotEmpty，一个空格就能过")
        void testBlankRejected() {
            assertFalse(SqlSafeGuard.isMeaningfulComment(null, "order_no"));
            assertFalse(SqlSafeGuard.isMeaningfulComment("", "order_no"));
            assertFalse(SqlSafeGuard.isMeaningfulComment("   ", "order_no"));
        }

        @Test
        @DisplayName("🔴 纯数字、纯标点、单字符：拒绝 —— 列注释此前只拦 isBlank，\"1\" 能过")
        void testMeaninglessRejected() {
            assertFalse(SqlSafeGuard.isMeaningfulComment("1", "order_no"));
            assertFalse(SqlSafeGuard.isMeaningfulComment("123", "order_no"));
            assertFalse(SqlSafeGuard.isMeaningfulComment("--", "order_no"));
            assertFalse(SqlSafeGuard.isMeaningfulComment("、。！", "order_no"));
            assertFalse(SqlSafeGuard.isMeaningfulComment("x", "order_no"));
        }

        @Test
        @DisplayName("🔴 注释与字段名相同：拒绝 —— 等于没写")
        void testSameAsNameRejected() {
            assertFalse(SqlSafeGuard.isMeaningfulComment("order_no", "order_no"));
            assertFalse(SqlSafeGuard.isMeaningfulComment("ORDER_NO", "order_no"));
            assertFalse(SqlSafeGuard.isMeaningfulComment("  order_no  ", "order_no"));
        }

        @Test
        @DisplayName("不传字段名时跳过同名判断")
        void testNullName() {
            assertTrue(SqlSafeGuard.isMeaningfulComment("order_no", null));
        }
    }
}
