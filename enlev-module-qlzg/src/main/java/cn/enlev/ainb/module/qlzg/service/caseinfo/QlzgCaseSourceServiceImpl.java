package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSourceSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseSourceMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseProviderTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SOURCE_HAS_CASE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SOURCE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SOURCE_PLATFORM_ROW_IMMUTABLE;

/**
 * 案例数据来源 Service 实现
 *
 * <h3>🔴 更新走「显式 SET 清单」而不是 {@code updateById(整个 DO)}</h3>
 * 与 {@code QlzgFieldDefServiceImpl#updateFieldDef} 同一条纪律，而这里的清单里
 * 刻意<b>没有</b>三样东西：
 * <ul>
 *   <li>{@code tenant_id} —— 改了它，一个机构自建的数据源就变成了平台预置行，
 *       于是全平台都能看见它、并且它的 {@code license_scope}（可能写着「禁止转授权」）
 *       变成了别人也能用的授权。而拦截器在 {@code eq(id)} 之外还会补一个
 *       {@code tenant_id = 当前租户}，所以这条改不动 —— 但<b>不写进 SET 清单</b>
 *       才是让「改不动」这件事在代码里可见，而不是靠一个隐含的 WHERE 条件兜着。</li>
 *   <li>{@code source_code} —— 跨表用裸 varchar 引用，改码等于让已经发出去的
 *       导入模板全部失效（见 {@code QlzgCaseSourceSaveReqVO} 的类注释）。</li>
 *   <li>{@code creator} / {@code create_time} —— 审计列由框架填，
 *       而 {@code BeanUtils.toBean(reqVO, DO)} 拷不到它们（VO 上没有），
 *       但哪天有人给 VO 加一个 {@code createTime} 字段，
 *       {@code updateById} 就会把创建时间一起改掉。</li>
 * </ul>
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseSourceServiceImpl implements QlzgCaseSourceService {

    /**
     * 🔴 来源码的字面约束
     *
     * <p>为什么收得这么死：这个码要出现在 <b>Excel 导入模板的一列</b>里，
     * 由评估师手敲或从模板下拉框里选，再被 {@code String.equals} 拿去匹配库里的行。
     * 允许空格的话，「{@code ALI AUCTION}」与「{@code ALI_AUCTION}」是两个码，
     * 而 Excel 会把行尾空格吃掉、把全角空格留着 —— 匹配不上的表现是
     * 「数据源『ALI_AUCTION』不存在或不属于本机构」，用户对着一个看起来一模一样的码
     * 排查半天，最后发现是一个看不见的空格。
     *
     * <p>🔴 不含小写字母：{@link #normalizeCode} 会先转大写，
     * 所以正则里写小写只会造成「转大写之前先按小写校验」这种顺序依赖。
     */
    private static final Pattern SOURCE_CODE_PATTERN = Pattern.compile("^[A-Z0-9_]{1,64}$");

    @Resource
    private QlzgCaseSourceMapper caseSourceMapper;

    /**
     * 🔴 直接注入另一个聚合的 Mapper，不注入 {@code QlzgCaseService}
     *
     * <p>{@code QlzgCaseServiceImpl} 要注入本 Service（挂案例时校验数据源存在），
     * 本类再注入它就成环了。Spring 能靠三级缓存解开 setter 注入的环，
     * 但<b>只在某些启动顺序下不报</b> —— 换一台机器、换一个 profile 就可能起不来，
     * 报的是 {@code BeanCurrentlyInCreationException}。
     * Mapper 没有依赖，注进来不构成环。
     */
    @Resource
    private QlzgCaseMapper caseMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createCaseSource(QlzgCaseSourceSaveReqVO reqVO) {
        String code = normalizeCode(reqVO.getSourceCode());
        Long apiInterfaceId = validateSourceType(reqVO.getSourceType(), reqVO.getApiInterfaceId());
        validateCodeAvailable(code, null);

        QlzgCaseSourceDO source = BeanUtils.toBean(reqVO, QlzgCaseSourceDO.class);
        // 🔴 显式抹掉 id：VO 上有 id 字段（更新用），BeanUtils 会连它一起拷过来。
        //    带着 id 插入的话 MP 会用这个 id 而不是自增值 ——
        //    前端传一个已存在的 id 就能把别的数据源整行覆盖掉，
        //    而这条路径是 POST /create，权限串只有 qlzg:case-source:create
        source.setId(null);
        source.setSourceCode(code);
        // 🔴 用校验的返回值，不用 reqVO 上的原值：性质不是第三方接口时它恒为 null，
        //    这样「先建成 API 源、再改性质」不会留下一个谁也看不见的旧接口编号
        source.setApiInterfaceId(apiInterfaceId);
        // 🔴 tenant_id 刻意不赋值：交给拦截器填成当前租户。
        //    手工赋 0 就是造一行平台预置数据源，而那是发版级别的动作
        source.setStatus(resolveStatus(reqVO.getStatus(), QlzgCaseSourceDO.STATUS_ENABLE));
        caseSourceMapper.insert(source);
        return source.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateCaseSource(QlzgCaseSourceSaveReqVO reqVO) {
        QlzgCaseSourceDO existing = validateWritable(reqVO.getId(), "修改");
        String code = normalizeCode(reqVO.getSourceCode());
        if (!existing.getSourceCode().equals(code)) {
            throw invalidParamException("来源码建了就不能改：它是跨表用裸 varchar 引用的（导入模板的「数据源」列"
                    + "填的是码不是 id），改了码，已经发出去的模板会全部报「数据源不存在」，"
                    + "而用户对着一个看起来一模一样的码排查不出原因。要换码请新建一个、把旧的停用");
        }
        Long apiInterfaceId = validateSourceType(reqVO.getSourceType(), reqVO.getApiInterfaceId());

        caseSourceMapper.update(null, new LambdaUpdateWrapper<QlzgCaseSourceDO>()
                .eq(QlzgCaseSourceDO::getId, reqVO.getId())
                .set(QlzgCaseSourceDO::getSourceName, reqVO.getSourceName())
                .set(QlzgCaseSourceDO::getSourceType, reqVO.getSourceType())
                // 🔴 传 null 就是要清空，所以这几列必须能写出 SQL NULL。
                //    updateById(整个 DO) 做不到：MP 的默认字段策略是 NOT_NULL，
                //    实体上为 null 的字段压根不出现在 UPDATE 的列清单里
                // 🔴 这一列写的是校验的**返回值**而不是 reqVO 上的原值，
                //    否则「先建成 API 源、再改成公开披露」会留下一个界面上看不见的旧编号
                .set(QlzgCaseSourceDO::getApiInterfaceId, apiInterfaceId)
                .set(QlzgCaseSourceDO::getOriginUrlPattern, trimToNull(reqVO.getOriginUrlPattern()))
                .set(QlzgCaseSourceDO::getAttributionRequired, trimToNull(reqVO.getAttributionRequired()))
                .set(QlzgCaseSourceDO::getLicenseScope,
                        // 🔴 空 Map 与 null 是同一个意思（这一项没有授权条款），
                        //    统一存 NULL：存 '{}' 的话，闸 G-10 判「有没有授权范围」
                        //    就要同时认两种空形状，而少认一种的表现是
                        //    「明明没签授权，却被判成有授权范围」
                        (reqVO.getLicenseScope() == null || reqVO.getLicenseScope().isEmpty())
                                ? null : reqVO.getLicenseScope())
                .set(QlzgCaseSourceDO::getUpdateFrequency, trimToNull(reqVO.getUpdateFrequency()))
                .set(QlzgCaseSourceDO::getStatus,
                        resolveStatus(reqVO.getStatus(), existing.getStatus())));
    }

    @Override
    public void updateCaseSourceStatus(Long id, Integer status) {
        Integer effective = resolveStatus(status, QlzgCaseSourceDO.STATUS_DISABLE);
        // 🔴 动作文案跟着【目标状态】走。原先这里写死「停用」，于是点「启用」时
        //    报的是「平台预置数据源『XXX』不允许停用」—— 一句与用户刚才那个动作
        //    相反的文案，他会以为自己的点击没生效、再点一次，得到同一句话
        String action = QlzgCaseSourceDO.STATUS_ENABLE.equals(effective) ? "启用" : "停用";
        QlzgCaseSourceDO existing = validateWritable(id, action);
        if (Objects.equals(existing.getStatus(), effective)) {
            return;
        }
        caseSourceMapper.update(null, new LambdaUpdateWrapper<QlzgCaseSourceDO>()
                .eq(QlzgCaseSourceDO::getId, id)
                .set(QlzgCaseSourceDO::getStatus, effective));
    }

    @Override
    public void deleteCaseSource(Long id) {
        QlzgCaseSourceDO existing = validateWritable(id, "删除");
        // 🔴 跨租户数：平台预置源会被所有机构的案例引用，只数本机构会把
        //    「全平台 300 条案例都在引用它」判成「0 条，可以删」
        Long caseCount = caseMapper.countBySourceId(id);
        if (caseCount != null && caseCount > 0) {
            throw exception(CASE_SOURCE_HAS_CASE, existing.getSourceName(), caseCount);
        }
        caseSourceMapper.deleteById(id);
    }

    @Override
    public List<QlzgCaseSourceDO> getVisibleSourceList() {
        return caseSourceMapper.selectVisibleList(TenantContextHolder.getRequiredTenantId());
    }

    @Override
    public QlzgCaseSourceDO validateCaseSourceExists(Long id) {
        QlzgCaseSourceDO source = caseSourceMapper.selectVisibleById(
                TenantContextHolder.getRequiredTenantId(), id);
        if (source == null) {
            throw exception(CASE_SOURCE_NOT_EXISTS, id);
        }
        return source;
    }

    @Override
    public QlzgCaseSourceDO getVisibleSourceByCode(String sourceCode) {
        String code = normalizeCode(sourceCode);
        if (code == null) {
            return null;
        }
        return caseSourceMapper.selectVisibleByCode(TenantContextHolder.getRequiredTenantId(), code);
    }

    @Override
    public Map<Long, QlzgCaseSourceDO> getCaseSourceMap(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            // 🔴 HashMap 不是 Map.of()：不可变空 Map 的 get(null) 抛 NPE。
            //    理由全文见 QlzgSubjectServiceImpl#getSubjectMap
            return new HashMap<>();
        }
        // 🔴 在内存里过滤可见列表，不发一条 IN 查询：可见列表就是管理页用的那一份，
        //    再开第二条读路径的话，两条里有一条忘了 executeIgnore 就会静默查不到平台预置行 ——
        //    表现是「列表页数据源名称空白，管理页里却看得见」。
        //    一家机构的数据源是几十行量级，这里的开销可以忽略
        Set<Long> requested = new HashSet<>(ids);
        Map<Long, QlzgCaseSourceDO> result = new LinkedHashMap<>();
        for (QlzgCaseSourceDO source : getVisibleSourceList()) {
            if (requested.contains(source.getId())) {
                result.put(source.getId(), source);
            }
        }
        return result;
    }

    // ==================== 校验 ====================

    /**
     * 归一化 {@code status}：留空取 {@code fallback}，取值只认 0 / 1
     *
     * <p>🔴 这一列<b>没有</b>数据库层的枚举约束（{@code tinyint}），
     * 而所有判断都写成 {@code STATUS_ENABLE.equals(x)} —— 于是塞进去一个 {@code 5}
     * 不会有任何一处报错，后果是这一行在<b>每一个</b>界面上都显示成「停用」、
     * 在导入向导的下拉框里也消失，而管理页上那个开关看着是关的、
     * 点一下会送 {@code status=1} 把它「修好」—— 用户永远不知道自己刚才填错过。
     *
     * <p>⚠️ 三个写入口（创建 / 更新 / 改状态）共用这一个方法：
     * 只在其中一个上做校验的话，另外两个就是绕过它的现成通道，
     * 而 {@code /update-status} 是最容易被忽略的那个（它收的是 {@code @RequestParam}，
     * 不过 {@code @Valid} 那套 VO 校验）。
     */
    private static Integer resolveStatus(Integer incoming, Integer fallback) {
        Integer effective = incoming != null ? incoming : fallback;
        if (!QlzgCaseSourceDO.STATUS_ENABLE.equals(effective)
                && !QlzgCaseSourceDO.STATUS_DISABLE.equals(effective)) {
            throw invalidParamException("状态只能是 0（停用）或 1（启用），收到的是 {}", effective);
        }
        return effective;
    }

    /**
     * 取行并断言「本机构可写」
     *
     * <p>🔴 两件事必须一起做，而且顺序不能反：
     * <ol>
     *   <li>先用<b>可见</b>口径取（平台预置 + 本机构）。用普通 {@code selectById} 的话
     *       平台预置行（{@code tenant_id = 0}）查不到，会落 {@code CASE_SOURCE_NOT_EXISTS} ——
     *       「明明列表里看得见，点停用却说不存在」，而真实原因是「这是平台的行」。</li>
     *   <li>再判是不是平台预置行，是则落 {@code CASE_SOURCE_PLATFORM_ROW_IMMUTABLE}，
     *       并把要做的那个动作（修改 / 停用 / 删除）带进文案。</li>
     * </ol>
     *
     * <p>⚠️ 拦截器<b>兜不住</b>这件事：它对平台预置行的效果是「查不到」，
     * 于是 {@code updateById} 影响 0 行、{@code deleteById} 影响 0 行，
     * 两者都<b>不抛异常</b> —— 用户点完看到「操作成功」，刷新之后一切照旧。
     * 一个静默成功的失败操作比一个报错难排查得多。
     */
    private QlzgCaseSourceDO validateWritable(Long id, String action) {
        QlzgCaseSourceDO existing = validateCaseSourceExists(id);
        if (QlzgCaseSourceDO.TENANT_ID_PLATFORM.equals(existing.getTenantId())) {
            throw exception(CASE_SOURCE_PLATFORM_ROW_IMMUTABLE, existing.getSourceName(), action);
        }
        return existing;
    }

    /**
     * 校验数据源性质，并返回<b>应当写进库的</b>接口编号
     *
     * <p>🔴 有返回值不是洁癖：性质不是 {@code THIRD_PARTY_API} 时一律返回 {@code null}，
     * 即使调用方传了一个编号。这与下面那条「必须填」是同一句话的两半 ——
     * 给公开披露 / 人工搜集 / 政府发布挂一个 {@code api_interface_id}，
     * I15 的同步任务就会去调一个不该调的接口。
     *
     * <p>⚠️ 只拦「该填的没填」拦不住真实路径，真实路径是<b>改性质</b>：
     * 一个源先登记成第三方接口（填了编号），后来换成公开披露。
     * 界面上那一栏会跟着灰掉，但库里的旧编号还躺着 ——
     * 而 {@link #updateCaseSource} 用的是逐列 {@code .set(...)}，
     * 传 null 才写 NULL，不传就保留原值。于是「灰掉」实际变成了「保留旧值」，
     * 而且没有任何一处能看出来：那一栏在界面上根本不显示。
     *
     * @return 应当写库的接口编号；性质不是第三方 API 时恒为 {@code null}
     */
    private Long validateSourceType(String sourceType, Long apiInterfaceId) {
        QlzgCaseProviderTypeEnum typeEnum = QlzgCaseProviderTypeEnum.of(sourceType);
        if (typeEnum == null) {
            throw invalidParamException("数据源性质（{}）不认识，可选值：THIRD_PARTY_API 第三方数据接口"
                    + " / PUBLIC_DISCLOSURE 公开披露 / MANUAL 人工搜集 / GOVERNMENT 政府发布", sourceType);
        }
        // 🔴 只有第三方 API 这一支需要接口编号：其余三种都不是程序化拉取的，
        //    给它们填一个 api_interface_id 会让 I15 的同步任务去调一个不该调的接口
        if (typeEnum != QlzgCaseProviderTypeEnum.THIRD_PARTY_API) {
            return null;
        }
        if (apiInterfaceId == null) {
            throw invalidParamException("数据源性质为「第三方数据接口」时必须填数据接口编号："
                    + "没有它，同步任务不知道去哪儿拉数据，而这个源会一直显示「启用」却一条案例也进不来");
        }
        return apiInterfaceId;
    }

    private void validateCodeAvailable(String code, Long excludeId) {
        Long count = caseSourceMapper.countBySourceCode(code, excludeId);
        if (count != null && count > 0) {
            throw invalidParamException("来源码「{}」已被占用。这个码是【全局】唯一的（唯一键不含 tenant_id），"
                    + "因为导入模板跨环境流转、只能写码不能写 id；"
                    + "占着它的可能是别的机构，也可能是平台预置行。换一个码，或者把已有的那个停用后另建", code);
        }
    }

    /**
     * 归一化来源码：去首尾空白 + 转大写 + 校验字面
     *
     * <p>🔴 转大写不是洁癖，是匹配的前提：导入模板里手敲的码大小写不一，
     * 而 {@code String.equals} 是区分大小写的。
     * 不转的表现是「同一个数据源，有人导得进有人导不进」，
     * 而这取决于他敲键盘时有没有按 Shift。
     *
     * <p>🔴 转大写必须带 {@code Locale.ROOT}：无参的 {@code toUpperCase()} 用 JVM 默认区域设置，
     * 而土耳其语 / 阿塞拜疆语下 {@code "ali_auction"} 里的 {@code i} 会变成
     * {@code U+0130}（带点的 İ）而不是 {@code I} —— 它不匹配下面那个 {@code [A-Z0-9_]}，
     * 于是一个完全合法的码在另一台机器上报「来源码不合法」。
     * 更坏的一支是它<b>能</b>通过的场景：码里没有 {@code i} 时两台机器算出同一个串，
     * 所以故障只在换了服务器区域设置之后出现，而排查的人会去看权限与网络。
     *
     * @return 归一化后的码；入参为空白时返回 {@code null}（由 {@code @NotBlank} 先拦，
     *         这里返回 null 只是为了让 {@link #getVisibleSourceByCode} 能安全地早退）
     */
    private static String normalizeCode(String incoming) {
        String trimmed = trimToNull(incoming);
        if (trimmed == null) {
            return null;
        }
        String code = trimmed.toUpperCase(Locale.ROOT);
        if (!SOURCE_CODE_PATTERN.matcher(code).matches()) {
            throw invalidParamException("来源码「{}」不合法：只能用大写字母、数字与下划线（最长 64）。"
                    + "空格是最常见的坑——Excel 会吃掉行尾空格但留着全角空格，"
                    + "而两个看起来一样的码匹配不上时，报错只会说「数据源不存在」", incoming);
        }
        return code;
    }

    private static String trimToNull(String incoming) {
        if (incoming == null) {
            return null;
        }
        String trimmed = incoming.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

}
