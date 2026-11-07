package cn.enlev.ainb.module.infra.service.datamodel;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.controller.admin.datamodel.vo.DataModelColumnSaveReqVO;
import cn.enlev.ainb.module.infra.controller.admin.datamodel.vo.DataModelSaveReqVO;
import cn.enlev.ainb.module.infra.controller.admin.datamodel.vo.DataModelTablePrefixRespVO;
import cn.enlev.ainb.module.infra.dal.dataobject.datamodel.DataModelDO;
import cn.enlev.ainb.module.infra.dal.mysql.datamodel.DataModelMapper;
import cn.enlev.ainb.module.infra.framework.datamodel.config.DataModelProperties;
import cn.enlev.ainb.module.infra.framework.datamodel.core.SqlSafeGuard;
import cn.enlev.ainb.module.infra.framework.datamodel.core.model.TableColumnModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;

import java.util.List;

import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.DATA_MODEL_DROP_FORBIDDEN;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.DATA_MODEL_SYSTEM_COLUMN_PROFILE_NOT_ALLOWED;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.DATA_MODEL_TABLE_PREFIX_REQUIRED;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 测试 #33：低代码前缀与租户隔离守卫（V5 §19.3，F2 / F4 / F6 的回归守卫）
 *
 * <h3>为什么这三项要放在同一个测试类里</h3>
 * 它们是同一句话的三个面：<b>低代码建出来的表，必须一眼可辨、必须隔离、必须删不掉</b>。
 * 拆开写就会各自漂——前缀放开了但 profile 没锁，等于给每个租户开了一张互相可见的表；
 * profile 锁了但 DROP 没禁，等于台账随时可以被一次误点清空。
 *
 * <h3>与其它测试的分工</h3>
 * <ul>
 *   <li>{@code SqlSafeGuardConventionTest} 测<b>规则本身</b>（给定入参，抛不抛）</li>
 *   <li>{@code DataModelConventionGuardTest} 测<b>规则有没有挂上 Service</b>，以及「新建从严、存量放行」</li>
 *   <li>本类测 V5 §19.3 #33 点名的那四条<b>验收形状</b>，尤其是 ④ ——
 *       「下发给前端的白名单」与「后端实际比对的那一份」必须是同一份配置</li>
 * </ul>
 *
 * <h3>本类的边界</h3>
 * 不连库（{@code BaseMockitoUnitTest}），所以「建出来的表里真有 {@code tenant_id} 列」这件事
 * 不在这里证——那要真跑 DDL。这里证的是<b>建表请求能不能过校验</b>，
 * 而 F4 的全部意义就是「不让 GLOBAL / LEGACY 走到执行 DDL 那一步」。
 *
 * <p>🔴 <b>类名刻意叫 {@code *Test} 而不是 V5 写的 {@code *IT}</b>：本仓 surefire 没有配
 * {@code <includes>}，用的是默认匹配（{@code *Test} / {@code Test*} / {@code *Tests} / {@code *TestCase}），
 * {@code *IT} 一个都不匹配 —— 那样文件会正常编译、{@code mvn test} 报 BUILD SUCCESS，
 * 而这 12 条断言<b>一次也没跑过</b>。V5 §19.3 的编号写在上面第一段，别按 {@code *IT} 找它。
 *
 * @author 走进新时代
 */
public class LowCodePrefixAndTenantGuardTest extends BaseMockitoUnitTest {

    @InjectMocks
    private DataModelServiceImpl dataModelService;

    @Mock
    private DataModelMapper dataModelMapper;

    @Spy
    private DataModelProperties dataModelProperties = new DataModelProperties();

    @BeforeEach
    void setUp() {
        // V5 #33 ① 的验收形状：qlzg_app_,biz_（顺序刻意与 yaml 默认的 biz_,qlzg_app_ 相反，
        // 用来证明「命中任意一项即过」而不是「只认第一项」）
        dataModelProperties.setTablePrefixEnforced(true);
        dataModelProperties.setTablePrefix(List.of("qlzg_app_", "biz_"));
        dataModelProperties.setSnakeCaseEnforced(true);
        dataModelProperties.setIndexPrefixEnforced(true);
        dataModelProperties.setMaxColumnCount(100);
        dataModelProperties.setMaxTableCount(0);
    }

    private DataModelSaveReqVO reqVO(String tableName, String profile) {
        DataModelSaveReqVO vo = new DataModelSaveReqVO();
        vo.setTableName(tableName);
        vo.setTableComment("机构自建台账");
        vo.setModelName("测试模型");
        vo.setSystemColumnProfile(profile);
        return vo;
    }

    private List<TableColumnModel> oneColumn() {
        return List.of(new TableColumnModel().setColumnName("survey_no").setColumnType("STRING")
                .setNullable(true).setPrimaryKey(false).setColumnComment("台账编号"));
    }

    private void validate(String tableName, String profile) {
        dataModelService.validateCreateConvention(reqVO(tableName, profile), oneColumn(), List.of());
    }

    // ==================== ① 前缀是多值白名单 ====================

    @Nested
    @DisplayName("① F2：前缀是多值列表，命中任意一项即合规")
    class MultiValuePrefix {

        @Test
        @DisplayName("qlzg_app_survey 建得出来，xyz_foo 被拒")
        void testWhitelistAndReject() {
            assertDoesNotThrow(() -> validate("qlzg_app_survey", "TENANT"));
            assertDoesNotThrow(() -> validate("biz_order", "TENANT"));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> validate("xyz_foo", "TENANT"));
            assertEquals(DATA_MODEL_TABLE_PREFIX_REQUIRED.getCode(), ex.getCode());
            // 🔴 错误信息要把【全部】合法前缀都列出来。只报第一个，
            //    用户会以为 qlzg_app_ 不合法，而它恰恰是这次放开的那一个
            assertTrue(ex.getMessage().contains("qlzg_app_") && ex.getMessage().contains("biz_"),
                    ex.getMessage());
        }

        @Test
        @DisplayName("🔴 不是单值 String：只认第一项的实现必须在这里红")
        void testNotASingleString() {
            // 这条是「原 bug 仍能被抓到」的自检：F2 之前的实现等价于只拿 List.of("biz_") 去比，
            // 于是 qlzg_app_survey 被误判为「缺少前缀」。把实现改回单值，本条立刻红
            assertThrows(ServiceException.class, () -> SqlSafeGuard.checkBusinessTablePrefix(
                    "qlzg_app_survey", true, List.of("biz_")));
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix(
                    "qlzg_app_survey", true, dataModelProperties.resolveTablePrefixes()));
        }

        @Test
        @DisplayName("🔴 yaml 的两种写法归一化到同一份清单（D18 ② 的验收形状是逗号分隔）")
        void testBothYamlSpellingsNormalize() {
            DataModelProperties commaForm = new DataModelProperties();
            commaForm.setTablePrefix(List.of("qlzg_app_,biz_"));
            assertEquals(List.of("qlzg_app_", "biz_"), commaForm.resolveTablePrefixes());

            DataModelProperties listForm = new DataModelProperties();
            listForm.setTablePrefix(List.of("qlzg_app_", "biz_"));
            assertEquals(List.of("qlzg_app_", "biz_"), listForm.resolveTablePrefixes());

            // 🔴 默认值也要是这两个：新部署不设环境变量时，启凌智估的台账表必须建得出来
            assertEquals(List.of("biz_", SqlSafeGuard.QLZG_APP_PREFIX),
                    new DataModelProperties().resolveTablePrefixes());
        }

        @Test
        @DisplayName("🔴 非空转自检：清单真的是两项，④ 的循环不是空跑")
        void testNotVacuous() {
            List<String> resolved = dataModelProperties.resolveTablePrefixes();
            assertEquals(2, resolved.size(), "清单变了就要回来核 #33 的四条断言：" + resolved);
            assertTrue(resolved.contains("qlzg_app_") && resolved.contains("biz_"), resolved.toString());
        }
    }

    // ==================== ② GLOBAL / LEGACY 建表被拒 ====================

    @Nested
    @DisplayName("② F4：GLOBAL / LEGACY 建表直接拒")
    class TenantProfileLocked {

        @Test
        @DisplayName("GLOBAL 与 LEGACY 都被拒")
        void testGlobalAndLegacyRejected() {
            for (String profile : List.of("GLOBAL", "LEGACY")) {
                ServiceException ex = assertThrows(ServiceException.class,
                        () -> validate("qlzg_app_survey", profile), profile + " 应当被拒");
                assertEquals(DATA_MODEL_SYSTEM_COLUMN_PROFILE_NOT_ALLOWED.getCode(), ex.getCode());
                assertTrue(ex.getMessage().contains(profile), ex.getMessage());
            }
        }

        /**
         * 🔴 判的是<b>归一化之后</b>不是 TENANT，不是「原始串不等于 TENANT」
         *
         * <p>{@code profileOf} 对 null / 空白 / 认不出的值一律回落 TENANT，那是【安全】的那一侧：
         * 回落的结果是一张有 {@code tenant_id} 的表。若按原始串判，
         * 一个安全的手滑（{@code "tenant"} 小写）会被报成错误，
         * 而真正危险的显式 GLOBAL 反倒因为「串不一样」被另一条分支放过。
         */
        @Test
        @DisplayName("null / 空白 / 认不出的值一律放行（回落 TENANT 是安全侧）")
        void testFallbackToTenantIsAllowed() {
            for (String profile : new String[]{null, "", "  ", "tenant", "TENANT", "GLOBALX"}) {
                assertDoesNotThrow(() -> validate("qlzg_app_survey", profile),
                        "应当放行：" + profile);
            }
        }

        /**
         * 🔴 预览与提交必须同源
         *
         * <p>「预览能过、保存被拒」与「预览被拒、保存能过」是同一类错误：
         * AI 与脚本会拿 preview 当可行性判据，两者不一致就会误判。
         * 所以这条规则挂在 {@code validateCreateConvention} 里（两条路径共用），
         * 而不是挂在 {@code createDataModel} 里。
         */
        @Test
        @DisplayName("previewDdl 与 createDataModel 拒绝的是同一条规则")
        void testPreviewRejectsToo() {
            DataModelSaveReqVO vo = reqVO("qlzg_app_survey", "GLOBAL");
            DataModelColumnSaveReqVO col = new DataModelColumnSaveReqVO();
            col.setColumnName("survey_no");
            col.setColumnComment("台账编号");
            col.setColumnType("STRING");
            col.setNullable(true);
            vo.setColumns(List.of(col));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> dataModelService.previewDdl(vo));
            assertEquals(DATA_MODEL_SYSTEM_COLUMN_PROFILE_NOT_ALLOWED.getCode(), ex.getCode());
        }
    }

    // ==================== ③ qlzg_app_ 禁物理 DROP ====================

    @Nested
    @DisplayName("③ F6：qlzg_app_ 的表禁物理 DROP")
    class DropForbidden {

        private DataModelDO registered(String tableName) {
            DataModelDO dataModel = new DataModelDO();
            dataModel.setId(1L);
            dataModel.setTableName(tableName);
            return dataModel;
        }

        @Test
        @DisplayName("dropTable=true 被拒，且勾了「我已知晓风险」也过不去")
        void testPhysicalDropRejected() {
            when(dataModelMapper.selectById(1L)).thenReturn(registered("qlzg_app_survey"));

            for (Boolean riskConfirmed : List.of(false, true)) {
                ServiceException ex = assertThrows(ServiceException.class,
                        () -> dataModelService.deleteDataModel(1L, true, riskConfirmed),
                        "riskConfirmed=" + riskConfirmed + " 也应当被拒");
                assertEquals(DATA_MODEL_DROP_FORBIDDEN.getCode(), ex.getCode());
            }
        }

        /**
         * 🔴 禁的是<b>物理删表</b>，不是「取消登记」
         *
         * <p>后者必须照常可用：表还在库里，随时能「导入已有表」登记回来。
         * 把两者一起禁掉，机构就再也无法把一张废台账从数据模型列表里移走 ——
         * 而列表是按登记行渲染的，移不走等于永久占位。
         */
        @Test
        @DisplayName("dropTable=false（仅删登记）照常放行")
        void testUnregisterStillAllowed() {
            when(dataModelMapper.selectById(1L)).thenReturn(registered("qlzg_app_survey"));

            assertDoesNotThrow(() -> dataModelService.deleteDataModel(1L, false, false));
            verify(dataModelMapper).deleteById(1L);
        }

        @Test
        @DisplayName("🔴 非空转自检：通用业务表仍然删得掉，禁令没有写成「一律禁」")
        void testGenericTableIsStillDroppable() {
            assertFalse(SqlSafeGuard.DROP_FORBIDDEN_PREFIXES.isEmpty(),
                    "名单空了本类全部断言都会变成恒绿");
            assertDoesNotThrow(() -> SqlSafeGuard.checkTableDroppable("biz_order"));
        }
    }

    // ==================== ④ 出口与后端同一份配置 ====================

    @Nested
    @DisplayName("④ list-business-table-prefix 出口与后端比对的是同一份配置")
    class SameSource {

        /**
         * 🔴 这条防的是「前端放开了、后端还拦着」——以及它的镜像「后端放开了、前端还拦着」
         *
         * <p>本仓已经栽过后者：{@code DataModelForm.vue} 把正则硬编码成 {@code ^biz_}，
         * 于是 yaml 改了也没用，提交按钮永远点不动，而界面上没有任何提示。
         * 出口存在的全部意义就是「规则只有一份」，所以这里<b>不写任何前缀字面量</b>——
         * 一律拿出口返回的清单去喂后端的校验函数，两边不一致就红。
         */
        @Test
        @DisplayName("出口返回的每一项，后端都认；后端认的每一项，出口都下发")
        void testWhitelistIsTheSameConfig() {
            DataModelTablePrefixRespVO vo = dataModelService.getTablePrefixRules();
            List<String> published = vo.getBusinessPrefixes();

            assertFalse(published.isEmpty(), "出口返回空清单 = 前端拿不到任何合法前缀");
            assertEquals(dataModelProperties.resolveTablePrefixes(), published,
                    "出口下发的必须就是 validateCreateConvention 传给 SqlSafeGuard 的那一份");

            // 出口说合法的，后端一定放行
            for (String prefix : published) {
                String tableName = prefix + "probe";
                assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix(
                                tableName, vo.getTablePrefixEnforced(), published),
                        "出口下发了 " + prefix + "，后端却不认 " + tableName);
                assertDoesNotThrow(() -> validate(tableName, "TENANT"),
                        "Service 层应当放行 " + tableName);
            }
            // 出口没说的，后端一定拒
            assertThrows(ServiceException.class, () -> SqlSafeGuard.checkBusinessTablePrefix(
                    "not_in_the_list", vo.getTablePrefixEnforced(), published));
        }

        @Test
        @DisplayName("禁 DROP 名单也一并下发 —— 前端要靠它隐藏删除入口")
        void testDropForbiddenPrefixesPublished() {
            DataModelTablePrefixRespVO vo = dataModelService.getTablePrefixRules();
            assertEquals(SqlSafeGuard.DROP_FORBIDDEN_PREFIXES, vo.getDropForbiddenPrefixes());
        }

        /**
         * 🔴 关掉强制之后，出口必须跟着说「不强制」
         *
         * <p>否则运维把 {@code table-prefix-enforced} 关掉，后端放行了，
         * 前端仍按名单校验 —— 那是同一个半通状态的另一半，而且更难查：
         * 后端日志干干净净，用户只说「点不动」。
         */
        @Test
        @DisplayName("tablePrefixEnforced 一并下发，关掉后前端不该再拦")
        void testEnforcedFlagPublished() {
            assertTrue(dataModelService.getTablePrefixRules().getTablePrefixEnforced());

            dataModelProperties.setTablePrefixEnforced(false);
            DataModelTablePrefixRespVO vo = dataModelService.getTablePrefixRules();
            assertFalse(vo.getTablePrefixEnforced());
            // 后端此时放行任意表名（存量库接入的正规姿势）
            assertDoesNotThrow(() -> SqlSafeGuard.checkBusinessTablePrefix(
                    "anything_at_all", vo.getTablePrefixEnforced(), vo.getBusinessPrefixes()));
        }
    }

}
