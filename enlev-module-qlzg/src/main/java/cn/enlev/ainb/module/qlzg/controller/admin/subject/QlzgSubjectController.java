package cn.enlev.ainb.module.qlzg.controller.admin.subject;

import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.framework.apilog.core.annotation.ApiAccessLog;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.collection.CollectionUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.qlzg.controller.admin.subject.vo.QlzgSubjectPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.subject.vo.QlzgSubjectRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.subject.vo.QlzgSubjectSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgSubjectTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.Column;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectAttrsProcessor;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static cn.enlev.ainb.framework.apilog.core.enums.OperateTypeEnum.EXPORT;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.SUBJECT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.MAX_EXPORT_ROWS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.applyExportPaging;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.column;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.dateTime;

/**
 * 评估标的 Controller
 *
 * <h3>🔴 {@code list-by-project} 不分页，与 {@code /page} 并存不是冗余</h3>
 * 项目详情页要铺「本项目下的全部标的」，而附件清单汇编与评估结论汇总都要<b>全量</b>
 * （{@code QlzgSubjectMapper#selectListByProjectId} 的注释写了理由：少一个标的不会报错，
 * 只会在客户拿到报告之后被发现）。
 * 让详情页去调 {@code /page} 再传一个 {@code pageSize=100}，
 * 就是把「一页装不下怎么办」这个问题交给每一个调用方各自回答 ——
 * 而住宅抵押场景下几十套房是常态，第一个用 {@code pageSize=100} 的人不会想到它会不够。
 *
 * <p>{@code /page} 留给跨项目的标的台账（按类型筛、按名称搜），两者服务的是不同的页面。
 *
 * <h3>🔴 {@code ownershipFileIds} 与 {@code ownershipFiles} 两份都返回，不是冗余</h3>
 * 与 {@code attrs} / {@code attrViews} 是同一条分工：前者给编辑表单原样回传，
 * 后者给展示（文件名、字节数、以及<b>这份文件还在不在</b>）。
 * 只给 id 列表的话前端要么显示「N 个文件」、要么自己去调 infra 的文件接口逐个查 ——
 * 而那个接口按 id 查是不校验业务归属的，等于把「哪些文件对当前机构可见」这条判据
 * 在前端再实现一遍。
 *
 * <p>🔴 写的时候校验（{@code QlzgSubjectServiceImpl#validateOwnershipFileIds}），
 * 读的时候<b>不抛只标</b>（{@code missing = true}）。两者不矛盾：写是「别存进去一个假的」，
 * 读是「存进去之后文件没了要让人看见」。读的时候抛错的表现是整个标的列表打不开，
 * 而真实情况只是其中一份附件取不到了。
 *
 * <h3>🔴 导出里 {@code attrs} 摊成<b>一列</b>，不摊成 N 列</h3>
 * 标的属性由<b>品类的 {@code param_schema}</b> 决定，而一页台账里的标的可以来自不同项目、
 * 不同品类 —— 于是「这一列存不存在」<b>逐行不同</b>。摊成 N 列的话表头就取决于
 * 本次导出命中了哪些品类：这个月导 12 列、下个月多一个品类就 15 列，
 * 机构按列头写的 Excel 公式与数据透视会在某一次导出之后静默错位，而错位不报错。
 * 所以这里摊成一列「标的属性」（{@code 建筑面积：120.5㎡、得房率：7.5%}）。
 *
 * <p>⚠️ 代价要认：这一列<b>不能在 Excel 里排序或筛选</b>。要按属性比大小走
 * {@code qlzg_subject_index} 投影 + R01–R48，那才是属性参与运算的通路
 * （§11.20.4 铁律 2 讲的是扩展字段，而标的属性有投影，两者不是一回事）。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 评估标的")
@RestController
@RequestMapping("/qlzg/subject")
@Validated
public class QlzgSubjectController {

    @Resource
    private QlzgSubjectService subjectService;

    @Resource
    private QlzgProjectService projectService;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private FileApi fileApi;

    @Resource
    private QlzgSubjectAttrsProcessor attrsProcessor;

    @Resource
    private QlzgExtColumnExporter extColumnExporter;

    /**
     * 标的台账的<b>静态列</b>，扩展字段列由导出器追加在其后。
     *
     * <p>🔴 {@code attrs} 与 {@code ownershipFileIds} 都<b>不</b>以原始形态出现：
     * 前者摊成一列文本（理由见类注释），后者渲染成文件名串。
     * 裸 id 对读表的人没有信息量，而裸 {@code attrs} 是一个 Map —— 交给 fastexcel
     * 会写成 {@code {building_area=120.5}} 这种既不能读也不能拆回形态的东西。
     */
    private static final List<Column<QlzgSubjectRespVO>> EXPORT_COLUMNS = List.of(
            column("所属项目编号", QlzgSubjectRespVO::getProjectNo),
            column("所属项目名称", QlzgSubjectRespVO::getProjectName),
            column("标的名称", QlzgSubjectRespVO::getSubjectName),
            column("标的类型", QlzgSubjectRespVO::getSubjectTypeDescription),
            column("标的属性", vo -> renderAttrs(vo.getAttrViews())),
            column("权属附件", vo -> renderOwnershipFiles(vo.getOwnershipFiles())),
            column("账面价值", QlzgSubjectRespVO::getBookValue),
            column("顺序", QlzgSubjectRespVO::getSort),
            column("创建时间", vo -> dateTime(vo.getCreateTime()))
    );

    @PostMapping("/create")
    @Operation(summary = "创建标的",
            description = "🔴 标的类型由项目的品类决定，不接受传入；attrs 按品类 param_schema 校验，"
                    + "并在同一事务里重投影到 qlzg_subject_index")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:create')")
    public CommonResult<Long> createSubject(@Valid @RequestBody QlzgSubjectSaveReqVO reqVO) {
        return success(subjectService.createSubject(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新标的",
            description = "🔴 attrs 传 null = 不动属性也不重投影，传 {} = 清空；"
                    + "所属项目不可改；已作废项目下的标的抛 PROJECT_VOIDED")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:update')")
    public CommonResult<Boolean> updateSubject(@Valid @RequestBody QlzgSubjectSaveReqVO reqVO) {
        subjectService.updateSubject(reqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除标的",
            description = "🔴 名下有资料时抛 SUBJECT_HAS_MATERIAL；标的逻辑删除，"
                    + "投影行物理删除（两张表的删除语义不同）")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:delete')")
    public CommonResult<Boolean> deleteSubject(@RequestParam("id") Long id) {
        subjectService.deleteSubject(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得标的")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:query')")
    public CommonResult<QlzgSubjectRespVO> getSubject(@RequestParam("id") Long id) {
        QlzgSubjectDO subject = subjectService.getSubject(id);
        if (subject == null) {
            throw exception(SUBJECT_NOT_EXISTS);
        }
        return success(toRespVOList(List.of(subject)).get(0));
    }

    @GetMapping("/list-by-project")
    @Operation(summary = "获得项目下的全部标的",
            description = "🔴 不分页：附件清单汇编与评估结论汇总都要全量，少一个标的不会报错")
    @Parameter(name = "projectId", description = "项目编号", required = true, example = "1024")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:query')")
    public CommonResult<List<QlzgSubjectRespVO>> getSubjectListByProjectId(
            @RequestParam("projectId") Long projectId) {
        return success(toRespVOList(subjectService.getSubjectListByProjectId(projectId)));
    }

    @GetMapping("/page")
    @Operation(summary = "获得标的分页",
            description = "跨项目的标的台账。🔴 不支持按属性筛选，理由见 QlzgSubjectPageReqVO 的类注释")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:query')")
    public CommonResult<PageResult<QlzgSubjectRespVO>> getSubjectPage(@Valid QlzgSubjectPageReqVO reqVO) {
        PageResult<QlzgSubjectDO> pageResult = subjectService.getSubjectPage(reqVO);
        return success(new PageResult<>(toRespVOList(pageResult.getList()), pageResult.getTotal()));
    }

    @GetMapping("/export-excel")
    @Operation(summary = "导出标的台账",
            description = "🔴 与 /page 同一份筛选条件、同一份装配代码。attrs 摊成一列文本而不是 N 列"
                    + "（列集合逐品类不同，摊成 N 列会让表头随本次导出的品类漂移）。"
                    + "支持导当前页或全部；全部最多 " + MAX_EXPORT_ROWS + " 条，"
                    + "超了会在文件名与响应头上明确标出来，而不是静默截断")
    @PreAuthorize("@ss.hasPermission('qlzg:subject:query')")
    @ApiAccessLog(operateType = EXPORT)
    public void exportSubjectList(@Valid QlzgSubjectPageReqVO reqVO,
                                  @RequestParam(value = "currentPage", defaultValue = "false")
                                  boolean currentPage,
                                  HttpServletResponse response) throws IOException {
        applyExportPaging(reqVO, currentPage);
        PageResult<QlzgSubjectDO> pageResult = subjectService.getSubjectPage(reqVO);
        extColumnExporter.write(response, "标的台账",
                QlzgEntityTypeEnum.SUBJECT.getType(), EXPORT_COLUMNS,
                toRespVOList(pageResult.getList()), pageResult.getTotal(),
                currentPage, reqVO.getPageNo(), QlzgSubjectRespVO::getExt);
    }

    // ==================== 装配 ====================

    /**
     * 批量装配 RespVO
     *
     * <p>🔴 三个入口（详情 / 项目下全量 / 分页）共用这一个方法，理由与
     * {@code QlzgProjectController#toRespVOList} 相同：两份装配代码一定会漂移，
     * 而漂移的表现是「列表页有所属项目名、详情页没有」—— 没人会当成 bug 报。
     *
     * <p>🔴 这里能用 {@code BeanUtils.toBean} 是因为 {@code QlzgSubjectDO} 与 RespVO 的
     * 同名字段类型<b>完全一致</b>（含 {@code Map<String,Object> attrs} 与
     * {@code List<Long> ownershipFileIds}）。
     * ⚠️ 别把它当通用做法：hutool 的 {@code BeanUtil} 在类型不匹配时不是跳过而是<b>尝试转换</b>，
     * 样板见 {@code QlzgCategoryController#toRespVO}，那里就必须逐字段装配。
     * 🔴 扩展字段是<b>唯一一处刻意不同名</b>的（DO 叫 {@code extJson}、VO 叫 {@code ext}），
     * 所以下面显式装配，理由见 {@code QlzgClientDO#extJson}。
     *
     * <p>🔴 schema 按<b>品类码去重</b>后各解析一次：一页 20 个标的可能同属一个项目，
     * 逐个解析就是把同一份 JSON 反序列化 20 遍。品类一年改不了几次、解析是几十微秒，
     * 所以这里省的不是性能，是「同一份 schema 被解析 20 次、其中一次抛了异常」
     * 这种只有部分行失败的诡异结果。
     */
    private List<QlzgSubjectRespVO> toRespVOList(List<QlzgSubjectDO> list) {
        if (list == null || list.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, QlzgProjectDO> projectMap = projectService.getProjectMap(
                CollectionUtils.convertSet(list, QlzgSubjectDO::getProjectId));
        Map<String, List<QlzgParamSchemaItem>> schemaMap = resolveSchemas(projectMap.values());
        Map<Long, FileRespDTO> fileMap = resolveOwnershipFiles(list);

        List<QlzgSubjectRespVO> result = new ArrayList<>(list.size());
        for (QlzgSubjectDO subject : list) {
            QlzgSubjectRespVO respVO = BeanUtils.toBean(subject, QlzgSubjectRespVO.class);
            QlzgProjectDO project = projectMap.get(subject.getProjectId());
            if (project != null) {
                respVO.setProjectNo(project.getProjectNo());
                respVO.setProjectName(project.getProjectName());
            }
            QlzgSubjectTypeEnum typeEnum = QlzgSubjectTypeEnum.of(subject.getSubjectType());
            respVO.setSubjectTypeDescription(typeEnum != null
                    ? typeEnum.getDescription() : subject.getSubjectType());
            List<QlzgParamSchemaItem> schema = project != null
                    ? schemaMap.get(project.getCategoryCode()) : null;
            respVO.setAttrViews(buildAttrViews(subject.getAttrs(), schema));
            respVO.setOwnershipFiles(buildOwnershipFiles(subject.getOwnershipFileIds(), fileMap));
            // 🔴 库里是 NULL 时补成 {}：前端按字段定义清单渲染扩展字段区块，
            //    拿到 null 要么整块不显示、要么每一处取值都得先判空 —— 两者都不报错。
            //    ⚠️ attrs 不需要这个兜底，它有 attrViews 这条装配好的展示通路
            respVO.setExt(subject.getExtJson() != null ? subject.getExtJson() : Map.of());
            result.add(respVO);
        }
        return result;
    }

    /**
     * 一次取回本页涉及的全部权属附件
     *
     * <p>🔴 跨行合并成一次 {@code IN} 查询：一页 20 个标的、每个挂 3 份附件，
     * 逐行查就是 20 次往返，而它们查的是同一张表。
     *
     * <p>🔴 {@code FileApi#getFileList} 对「不存在」与「不是本机构的」<b>都只是不返回</b>，
     * 刻意不抛（抛了就等于泄露别家机构的 {@code fileId} 是否存在）。
     * 所以这里拿到的是一个<b>可能缺项</b>的 Map，缺项由 {@link #buildOwnershipFiles}
     * 渲染成 {@code missing = true} 的占位行 —— 🔴 不要在这里把缺项当成异常抛出去：
     * 读接口抛错的表现是「整个标的列表打不开」，而真实情况只是「其中一份附件没了」。
     */
    private Map<Long, FileRespDTO> resolveOwnershipFiles(List<QlzgSubjectDO> list) {
        Set<Long> fileIds = new HashSet<>();
        for (QlzgSubjectDO subject : list) {
            if (subject.getOwnershipFileIds() != null) {
                subject.getOwnershipFileIds().stream().filter(Objects::nonNull).forEach(fileIds::add);
            }
        }
        if (fileIds.isEmpty()) {
            return Map.of();
        }
        return CollectionUtils.convertMap(fileApi.getFileList(fileIds), FileRespDTO::getId);
    }

    /**
     * 🔴 按 {@code ownershipFileIds} 的<b>原顺序</b>装配，查不到的也<b>占一个位置</b>
     *
     * <p>理由全文见 {@link QlzgSubjectRespVO.OwnershipFile} 的类注释。一句话版本：
     * 保存时校验过「存在且可见」，但那是保存那一刻的事实，文件之后可能被删；
     * 跳过缺项的话界面显示「权属附件 2 份」而列表里存着 3 个 id，
     * 少的那一份正是 R25 要核的，而 R25 判的是 id 列表非空 —— 它照样判过。
     */
    private List<QlzgSubjectRespVO.OwnershipFile> buildOwnershipFiles(List<Long> fileIds,
                                                                     Map<Long, FileRespDTO> fileMap) {
        if (fileIds == null || fileIds.isEmpty()) {
            return List.of();
        }
        List<QlzgSubjectRespVO.OwnershipFile> result = new ArrayList<>(fileIds.size());
        for (Long fileId : fileIds) {
            QlzgSubjectRespVO.OwnershipFile view = new QlzgSubjectRespVO.OwnershipFile();
            view.setFileId(fileId);
            FileRespDTO file = fileId != null ? fileMap.get(fileId) : null;
            view.setFileName(file != null ? file.getName() : null);
            view.setFileSize(file != null ? file.getSize() : null);
            view.setMissing(file == null);
            result.add(view);
        }
        return result;
    }

    /**
     * 🔴 两趟装配：第一趟按 <b>schema 顺序</b>，第二趟追加 schema 里已经没有的孤儿键
     *
     * <p>为什么不能直接遍历 {@code attrs}：MySQL 的 {@code json} 列在存储时会规范化并
     * <b>重排</b>对象键（先按键长、再按字节序），所以归一化时那个跟着 schema 走的顺序
     * 在读回来时已经不存在了。直接遍历的表现是「建筑面积」排在「土地面积」前面，
     * 而且顺序取决于键名的长度 —— 改一个 key 名就重排一次，
     * 而它不报错，只是让详情页与导出的属性表行序看着别扭。
     *
     * <p>为什么还要第二趟：品类的 schema 会变，被删掉的属性其值仍在 {@code attrs} 里、
     * 仍在参与已经出过的报告。只渲染 schema 里有的键会让它在界面上<b>消失</b> ——
     * 「看不到、但数据在」是最坏的一种不一致。
     *
     * @param schema 可以为 null（项目已被删、或品类查不到），此时全部键走孤儿那一趟
     */
    private List<QlzgSubjectRespVO.AttrView> buildAttrViews(Map<String, Object> attrs,
                                                            List<QlzgParamSchemaItem> schema) {
        if (attrs == null || attrs.isEmpty()) {
            return List.of();
        }
        List<QlzgSubjectRespVO.AttrView> views = new ArrayList<>(attrs.size());
        Set<String> emitted = new HashSet<>(attrs.size() * 2);
        if (schema != null) {
            for (QlzgParamSchemaItem item : schema) {
                String key = item.getKey();
                if (!attrs.containsKey(key)) {
                    continue;
                }
                views.add(toAttrView(key, item, attrs.get(key)));
                emitted.add(key);
            }
        }
        for (Map.Entry<String, Object> entry : attrs.entrySet()) {
            if (!emitted.contains(entry.getKey())) {
                views.add(toAttrView(entry.getKey(), null, entry.getValue()));
            }
        }
        return views;
    }

    private QlzgSubjectRespVO.AttrView toAttrView(String key, QlzgParamSchemaItem item, Object value) {
        QlzgSubjectRespVO.AttrView view = new QlzgSubjectRespVO.AttrView();
        view.setKey(key);
        view.setLabel(item != null && StrUtil.isNotBlank(item.getLabel()) ? item.getLabel() : key);
        view.setType(item != null ? item.getType() : null);
        view.setUnit(item != null ? item.getUnit() : null);
        view.setValueText(attrsProcessor.renderValueText(item, value));
        return view;
    }

    /**
     * 每个品类码只解析一次 {@code param_schema}
     *
     * <p>🔴 必须限定 {@code SUBJECT_ATTR} 这一个 scope，理由见
     * {@code QlzgSubjectAttrsProcessor#normalize}：另两个 scope 的 key 与标的属性是
     * <b>不同的命名空间</b>，混进来会让详情页多出一堆谁也填不了的属性行。
     */
    private Map<String, List<QlzgParamSchemaItem>> resolveSchemas(Collection<QlzgProjectDO> projects) {
        Set<String> codes = new HashSet<>();
        for (QlzgProjectDO project : projects) {
            if (project.getCategoryCode() != null) {
                codes.add(project.getCategoryCode());
            }
        }
        Map<String, List<QlzgParamSchemaItem>> result = new HashMap<>();
        for (String code : codes) {
            result.put(code, categoryService.getParamSchemaItems(code, QlzgParamScopeEnum.SUBJECT_ATTR));
        }
        return result;
    }

    // ==================== 导出渲染 ====================

    /**
     * 把 {@code attrViews} 摊成一格文本：{@code 建筑面积：120.5㎡、得房率：7.5%}
     *
     * <p>🔴 顺序<b>直接沿用</b> {@code attrViews}：那一份已经由
     * {@link #buildAttrViews} 按品类 schema 排过（并保证 MySQL 重排过的 json 键序
     * 不会漏进来），这里再排一次就是第二份排序规则。
     *
     * <p>🔴 单位取自 {@code AttrView#unit} 而不是让 {@code valueText} 自带：
     * {@code renderNumber} 对 {@code unit='%'} 的属性只出数字（否则会是 {@code 7.5%%}），
     * 所以拼接必须在这一层做，且只做这一次。
     *
     * <p>⚠️ 值空的时候写「（未填）」而不是留空：这一格里同时并存着
     * 「这个品类没有这一项」（整项不出现）与「有这一项但没填」，
     * 后者留空的话读表的人分不清是漏了还是空着。
     */
    private static String renderAttrs(List<QlzgSubjectRespVO.AttrView> attrViews) {
        if (attrViews == null || attrViews.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (QlzgSubjectRespVO.AttrView view : attrViews) {
            if (sb.length() > 0) {
                sb.append('、');
            }
            sb.append(view.getLabel()).append('：')
                    .append(StrUtil.isNotBlank(view.getValueText())
                            ? view.getValueText() : "（未填）");
            if (StrUtil.isNotBlank(view.getUnit())) {
                sb.append(view.getUnit());
            }
        }
        return sb.toString();
    }

    /**
     * 把权属附件摊成一格文件名串，<b>取不到的也占位</b>
     *
     * <p>🔴 与 {@link #buildOwnershipFiles} 是同一条纪律：跳过缺项会让「第二份附件没了」
     * 表现成「附件整体上移一位」，而 R25 判的是 id 列表非空 —— 它照样判过。
     * 界面上那一个 {@code missing} 标记在 Excel 里没有对应的视觉形态，
     * 所以这里必须把「取不到」<b>写进文字</b>，否则这一列看着就是齐的。
     */
    private static String renderOwnershipFiles(List<QlzgSubjectRespVO.OwnershipFile> files) {
        if (files == null || files.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (QlzgSubjectRespVO.OwnershipFile file : files) {
            if (sb.length() > 0) {
                sb.append('、');
            }
            if (Boolean.TRUE.equals(file.getMissing())) {
                sb.append("（已取不到，编号 ").append(file.getFileId()).append("）");
            } else {
                sb.append(file.getFileName());
            }
        }
        return sb.toString();
    }

}
