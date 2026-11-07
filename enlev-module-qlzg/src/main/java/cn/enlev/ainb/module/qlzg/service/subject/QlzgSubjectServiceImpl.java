package cn.enlev.ainb.module.qlzg.service.subject;

import cn.hutool.core.collection.CollUtil;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.collection.CollectionUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.qlzg.controller.admin.subject.vo.QlzgSubjectPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.subject.vo.QlzgSubjectSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectIndexDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectIndexMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgExtFieldValidator;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.*;

/**
 * 评估标的 Service 实现
 *
 * <h3>🔴 为什么 {@code QlzgCategoryService} 走的是 {@code getVisibleCategory}
 * 而不是 {@code validateCategoryUsable}</h3>
 * 后者的错误文案是「品类已停用，<b>不能用于新项目</b>」。而这里是在一个<b>已经立过项</b>的
 * 项目下加标的 —— 立项那一刻品类是启用的，之后被停用不该让这个项目变成只读。
 * 用 {@code validateCategoryUsable} 的话，运营停用一个品类的动作会连带锁死
 * 所有在办项目，而那个后果与「停用」这个操作的直觉完全不符（停用是为了不让<b>新</b>项目再用它）。
 *
 * <h3>🔴 一次创建 / 更新会读两遍 {@code qlzg_category}</h3>
 * 一遍取 {@code subject_type}（{@code getVisibleCategory}），
 * 一遍取 {@code param_schema}（{@code getParamSchemaItems} 内部又走一次
 * {@code getVisibleCategory}）。这是刻意接受的冗余：品类一年改不了几次，
 * 而两次读走的是同一个唯一索引；换成给 {@code QlzgCategoryService} 加一个
 * 「吃 DO 的重载」会让「哪些品类对当前机构可见」这个判据多一个入口 ——
 * 那个判据现在被封在 {@code getVisibleCategory} 一处，是本模块少数几条
 * 「结构上不可能绕过」的约束之一，不值得为省一次索引查询打开它。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgSubjectServiceImpl implements QlzgSubjectService {

    @Resource
    private QlzgSubjectMapper qlzgSubjectMapper;
    @Resource
    private QlzgSubjectIndexMapper subjectIndexMapper;
    @Resource
    private QlzgMaterialMapper materialMapper;
    @Resource
    private QlzgProjectService projectService;
    @Resource
    private QlzgCategoryService categoryService;
    /**
     * 🔴 字段名与 Bean 名（{@code qlzgExtFieldValidator}）刻意一致：{@code @Resource} 先按名字找，
     * 名字对不上才退回按类型找。本模块已经因为「字段名撞了别处的 Bean 名」起不来过一次
     * （{@code subjectMapper}），所以这里不给它留第二次机会
     */
    @Resource
    private QlzgExtFieldValidator qlzgExtFieldValidator;
    @Resource
    private QlzgSubjectAttrsProcessor attrsProcessor;
    @Resource
    private FileApi fileApi;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createSubject(QlzgSubjectSaveReqVO reqVO) {
        QlzgProjectDO project = projectService.validateProjectModifiable(reqVO.getProjectId());
        QlzgCategoryDO category = categoryService.getVisibleCategory(project.getCategoryCode());
        validateSubjectNameUnique(reqVO.getProjectId(), reqVO.getSubjectName(), null);
        validateOwnershipFileIds(reqVO.getOwnershipFileIds());

        QlzgSubjectDO subject = BeanUtils.toBean(reqVO, QlzgSubjectDO.class);
        subject.setId(null);
        // 🔴 从品类取，不看入参（入参里也没有这个字段）。理由见 QlzgSubjectSaveReqVO 的类注释：
        //    attrs 的校验用的是项目品类的 schema、投影行带的也是项目品类的 category_code，
        //    这两者都与 subjectType 无关，所以让 subjectType 可填只会多出两种静默的错位
        subject.setSubjectType(category.getSubjectType());

        List<QlzgParamSchemaItem> schema = loadSubjectAttrSchema(project.getCategoryCode());
        // 🔴 归一化在 insert 之前：属性不合法就该整个请求失败，
        //    而不是先落一行标的、再因为投影写不进去而回滚（虽然事务会兜住，
        //    但那样 auto_increment 会白跳一号，而号段跳空在排查「这一行是谁建的」时是干扰项）
        Map<String, Object> attrs = attrsProcessor.normalize(reqVO.getAttrs(), schema);
        subject.setAttrs(attrs);
        // 🔴 与 attrs 分两次归一化、两套错误码：attrs 不合法落 SUBJECT_ATTR_INVALID，
        //    扩展字段不合法落 EXT_FIELD_*。合成一趟的话用户看到的一条报错里
        //    会同时出现「建筑面积」和「内部风险等级」，而前者要改的是标的属性页、
        //    后者要改的是扩展字段区块 —— 两个不同的地方
        subject.setExtJson(qlzgExtFieldValidator.normalize(
                QlzgEntityTypeEnum.SUBJECT.getType(), reqVO.getExt(), null));

        qlzgSubjectMapper.insert(subject);
        reproject(subject, project, schema, attrs);
        return subject.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateSubject(QlzgSubjectSaveReqVO reqVO) {
        QlzgSubjectDO existing = validateSubjectExists(reqVO.getId());
        // 🔴 标的不能改挂到别的项目下。改挂会让投影行的 project_id / category_code 全错，
        //    而挂在旧标的下的资料会变成跨项目的悬空引用 —— 三样都不报错。
        //    界面上不提供这个操作，所以这里用 invalidParamException 而不是单独发一个错误码：
        //    能走到这一支的只有手工构造的请求，给它一个业务错误码等于承认它是一个功能
        if (reqVO.getProjectId() != null && !Objects.equals(existing.getProjectId(), reqVO.getProjectId())) {
            throw invalidParamException("标的不能改挂到别的项目下：属性的合法集合与投影的品类码都来自原项目，"
                    + "改挂会让两者同时失效而不报错。请在新项目下重新创建标的");
        }
        QlzgProjectDO project = projectService.validateProjectModifiable(existing.getProjectId());
        validateSubjectNameUnique(existing.getProjectId(), reqVO.getSubjectName(), existing.getId());
        // 🔴 null 与空列表都没有需要校验的编号：前者因 MP 的 NOT_NULL 字段策略压根不进
        //    UPDATE 列表（= 本次不动这一列），后者是把附件清空。两种情况都直接放过
        validateOwnershipFileIds(reqVO.getOwnershipFileIds());

        QlzgSubjectDO updateObj = BeanUtils.toBean(reqVO, QlzgSubjectDO.class);
        updateObj.setSubjectType(null);   // 🔴 类型由品类决定，改不了；显式置 null 让它不进 UPDATE 列表
        updateObj.setProjectId(null);     // 🔴 同上，projectId 不接受修改

        List<QlzgParamSchemaItem> schema = null;
        Map<String, Object> attrs = null;
        if (reqVO.getAttrs() != null) {
            schema = loadSubjectAttrSchema(project.getCategoryCode());
            attrs = attrsProcessor.normalize(reqVO.getAttrs(), schema);
            updateObj.setAttrs(attrs);
        }
        // 🔴 ext == null 是「本次不动扩展字段」，此时不 set（MP 的 NOT_NULL 策略让这一列
        //    压根不进 SET 清单）；非 null 而归一化后为空 Map 时必须照样 set ——
        //    那是「用户清空了扩展字段」，不写的话旧值留在库里，刷新之后又回来了
        if (reqVO.getExt() != null) {
            // 🔴 第三个参数是库里现值：停用的字段不在表单里渲染、前端交不上来，
            //    不带过去就会被这次整列覆盖删掉（详见 QlzgExtFieldValidator#carryOverReadOnly）
            updateObj.setExtJson(qlzgExtFieldValidator.normalize(
                    QlzgEntityTypeEnum.SUBJECT.getType(), reqVO.getExt(), existing.getExtJson()));
        }
        qlzgSubjectMapper.updateById(updateObj);

        // 🔴 attrs 为 null 时**不碰投影**：那是「只改名字、不动属性」，
        //    此时把投影删了再按库里的旧 attrs 重投，结果一样但白白多两次写；
        //    更要紧的是，若在 schema 已经变过的情况下重投，
        //    一次改名操作会顺带把属性判成不合法 —— 用户会看到「我只改了个名字，却报建筑面积缺失」
        if (attrs != null) {
            reproject(existing, project, schema, attrs);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSubject(Long id) {
        QlzgSubjectDO existing = validateSubjectExists(id);
        projectService.validateProjectModifiable(existing.getProjectId());

        Long materialCount = materialMapper.selectCount(QlzgMaterialDO::getSubjectId, id);
        if (materialCount != null && materialCount > 0) {
            throw exception(SUBJECT_HAS_MATERIAL, existing.getSubjectName(), materialCount);
        }

        Long tenantId = TenantContextHolder.getRequiredTenantId();
        qlzgSubjectMapper.deleteById(id);
        // 🔴 物理删投影。qlzg_subject 是逻辑删除、qlzg_subject_index 是物理删除，
        //    两张表的语义**不同**，所以这一步不能被「上面已经删过了」这个直觉省掉。
        //    留着投影行的现象是「批量筛查捞出一个界面上看不见的标的」，
        //    而 selectListByAttrKey 的调用方不会想到要去查一个已删标的
        int removed = subjectIndexMapper.deleteBySubjectId(tenantId, id);
        log.info("[deleteSubject][标的({}/{}) 已删除，连带清掉 {} 行投影]",
                id, existing.getSubjectName(), removed);
    }

    @Override
    public QlzgSubjectDO getSubject(Long id) {
        return qlzgSubjectMapper.selectById(id);
    }

    @Override
    public QlzgSubjectDO validateSubjectExists(Long id) {
        QlzgSubjectDO subject = qlzgSubjectMapper.selectById(id);
        if (subject == null) {
            throw exception(SUBJECT_NOT_EXISTS);
        }
        return subject;
    }

    @Override
    public List<QlzgSubjectDO> getSubjectListByProjectId(Long projectId) {
        return qlzgSubjectMapper.selectListByProjectId(projectId);
    }

    @Override
    public Map<Long, QlzgSubjectDO> getSubjectMap(Collection<Long> ids) {
        if (CollUtil.isEmpty(ids)) {
            // 🔴 空的时候也【必须】是 HashMap，不能是 Map.of()：
            //    Map.of() 那一家（ImmutableCollections.MapN）的 get 头一句就是
            //    Objects.requireNonNull(key) —— 拿 null 去查它【抛 NPE】，而 HashMap 答 null。
            //    调用方（QlzgMaterialController#toRespVOList）查的键是 qlzg_material.subject_id，
            //    而那一列【可空】：一份委托合同属于项目、不属于任何一个标的。
            //    于是「一页资料里恰好没有一份挂标的」时 convertSet 滤掉全部 null → 传进来是空集
            //    → 这里返回不可变空 Map → 下一句 get(null) 就是 500「系统异常」。
            //    ⚠️ 它是【数据相关】的：同一段代码，只要那页里有【一份】资料挂着标的，
            //    ids 就非空、走下面那条 convertMap（返回 HashMap）、get(null) 安静地答 null。
            //    所以这个 500 在开发库上一直复现不出来，直到一份只属于项目的资料被传上来。
            //    同一个方法两条分支返回【可变性不同】的 Map 才是根因，不是调用方忘了判 null
            return new HashMap<>();
        }
        return CollectionUtils.convertMap(qlzgSubjectMapper.selectList(QlzgSubjectDO::getId, ids),
                QlzgSubjectDO::getId);
    }

    @Override
    public PageResult<QlzgSubjectDO> getSubjectPage(QlzgSubjectPageReqVO reqVO) {
        return qlzgSubjectMapper.selectPage(reqVO, new LambdaQueryWrapperX<QlzgSubjectDO>()
                .eqIfPresent(QlzgSubjectDO::getProjectId, reqVO.getProjectId())
                .likeIfPresent(QlzgSubjectDO::getSubjectName, reqVO.getSubjectName())
                .eqIfPresent(QlzgSubjectDO::getSubjectType, reqVO.getSubjectType())
                .betweenIfPresent(QlzgSubjectDO::getCreateTime, reqVO.getCreateTime())
                // 🔴 与 selectListByProjectId 同一套排序：sort 升序、同序按 id 升序。
                //    两处排序不一致的话，「列表页第 1 行」与「报告里的第 1 个标的」会不是同一个，
                //    而那个错位只在多标的且 sort 有重复时才出现
                .orderByAsc(QlzgSubjectDO::getSort)
                .orderByAsc(QlzgSubjectDO::getId));
    }

    // ==================== 内部 ====================

    /**
     * 重投影：先按标的清空，再批量插入
     *
     * <p>🔴 「先 DELETE 再 INSERT」而不是「逐 key UPSERT」：后者会留下
     * <b>已经从 schema 里删掉、但投影里还在</b>的僵尸行，
     * 而僵尸行的表现是「规则判定用了一个界面上根本填不了的属性」——
     * 用户在标的详情里看不到那个属性，所以永远不会怀疑到它。
     *
     * <p>🔴 {@code tenantId} 手工赋值：{@link QlzgSubjectIndexDO} 不继承 {@code BaseDO}，
     * 自动填充的 {@code instanceof} 判断放过它；而这一列没有 DB 默认值，
     * 漏填会因 NOT NULL 直接报错（这是刻意的，静默写成 0 会变成所有租户都可见的平台行）。
     */
    private void reproject(QlzgSubjectDO subject, QlzgProjectDO project,
                           List<QlzgParamSchemaItem> schema, Map<String, Object> attrs) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        subjectIndexMapper.deleteBySubjectId(tenantId, subject.getId());
        List<QlzgSubjectIndexDO> rows = attrsProcessor.project(tenantId, subject.getId(),
                project.getId(), project.getCategoryCode(), attrs, schema);
        if (!rows.isEmpty()) {
            subjectIndexMapper.insertBatch(rows);
        }
    }

    /**
     * 🔴 名称查重在<b>项目内</b>，不是全机构
     *
     * <p>同一套房（「XX路1号1幢101室」）在两个不同项目下各出现一次是完全正常的：
     * 抵押评估一年一做，续贷就是新项目、同名标的。
     * 全机构查重会把这种正常业务判成重复，而用户看不出该改什么 ——
     * 他不能给房子改个名字。
     *
     * @param excludeId 更新时排除自己；创建时传 null
     */
    private void validateSubjectNameUnique(Long projectId, String subjectName, Long excludeId) {
        if (subjectName == null || subjectName.isBlank()) {
            return;   // 🔴 交给 @NotBlank 报，那里带字段名；这里再报一次会有两条口径不同的文案
        }
        Long count = qlzgSubjectMapper.selectCount(new LambdaQueryWrapperX<QlzgSubjectDO>()
                .eq(QlzgSubjectDO::getProjectId, projectId)
                .eq(QlzgSubjectDO::getSubjectName, subjectName.trim())
                .neIfPresent(QlzgSubjectDO::getId, excludeId));
        if (count != null && count > 0) {
            throw exception(SUBJECT_NAME_DUPLICATE, subjectName);
        }
    }

    /**
     * 🔴 权属附件的 {@code fileId} 必须<b>存在且本机构可见</b>
     *
     * <p>{@code qlzg_subject.ownership_file_ids} 是一个 JSON 数组里的弱引用：
     * 没有外键、没有级联，数据库不会拦。放过去的表现是 R25「权属依据齐备」判过
     * （列表非空），复核报告上写着「已核验权属证明」，而点开附件是 404 ——
     * 那正是《资产评估法》第 25 条要评估师对其真实性负责的那一项。
     *
     * <p>🔴 与资料服务共用 {@code FileApi#getFileList} 与 {@code MATERIAL_FILE_NOT_VISIBLE}，
     * 不另发一个错误码，理由见该错误码的注释：两处判据完全相同，分成两个码的结果是
     * 同一条规则有两个入口，将来放宽一边就会漂移。
     *
     * <p>🔴 对跨租户<b>不区分</b>地报「不存在或不属于本机构」：区分就等于确认了
     * 别家机构的 {@code fileId} 是否存在。
     *
     * <p>🔴 一次性报出<b>全部</b>对不上的编号，不报第一个就抛：只报一个的话，
     * 用户改完一个再撞第二个，一次保存要点三回。
     *
     * <p>🔴 {@code null} 元素<b>不过滤</b>，让它落进「对不上」那一堆一起报出去。
     * 过滤掉的话 {@code [null]} 就是一个非空的权属附件列表 —— R25 判过，
     * 而一份附件都没有。产生它的正是一个会犯的前端错（选择器取消时仍然 append），
     * 所以这条通路必须被拦住，不能靠「前端不会传」来假设。
     */
    private void validateOwnershipFileIds(List<Long> fileIds) {
        if (CollUtil.isEmpty(fileIds)) {
            return;
        }
        // 🔴 先去重再比对：重复的 id 会让「入参 3 个、可见 2 个」看着像丢了一份文件，
        //    实际上是同一份写了两遍。LinkedHashSet 保住入参顺序，报错时按用户填的顺序念
        Set<Long> requested = new LinkedHashSet<>(fileIds);
        Set<Long> visible = CollectionUtils.convertSet(fileApi.getFileList(requested), FileRespDTO::getId);
        List<Long> invisible = requested.stream().filter(id -> !visible.contains(id)).toList();
        if (!invisible.isEmpty()) {
            throw exception(MATERIAL_FILE_NOT_VISIBLE, invisible);
        }
    }

    private List<QlzgParamSchemaItem> loadSubjectAttrSchema(String categoryCode) {        // 🔴 必须由调用方保证只取 SUBJECT_ATTR 这一个 scope。另两个 scope
        //    （PARAM / REPORT_FIELD）的 key 与标的属性是**不同的命名空间**，
        //    混进来的后果是「报告字段里也有一个 purpose」会让标的多出几个谁也填不了的必填项 ——
        //    而这个错在编译期看不出来，两边都是 List<QlzgParamSchemaItem>
        return categoryService.getParamSchemaItems(categoryCode, QlzgParamScopeEnum.SUBJECT_ATTR);
    }

}
