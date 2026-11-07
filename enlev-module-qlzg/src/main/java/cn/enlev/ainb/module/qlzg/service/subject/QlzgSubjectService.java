package cn.enlev.ainb.module.qlzg.service.subject;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.qlzg.controller.admin.subject.vo.QlzgSubjectPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.subject.vo.QlzgSubjectSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import jakarta.validation.Valid;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 评估标的 Service
 *
 * <h3>🔴 本接口的每一个写方法都在<b>同一个事务</b>里重写 {@code qlzg_subject_index}</h3>
 * 投影不是缓存，是 R01–R48 的<b>唯一</b>事实来源。异步、发事件、或者「先提交再补投影」
 * 都会产生一个窗口：刚改完属性立刻跑复核，读到的是上一版投影。
 * 那类 bug 的表现是「规则判定莫名其妙」—— 规则没错、界面上的数据也没错，
 * 只有投影是旧的，而它在演示现场必然出现（改完就点复核是最自然的动作）。
 *
 * <h3>🔴 没有 {@code reproject} 之类的公开方法，这是刻意的</h3>
 * 投影只在保存标的时候重写，所以它只可能在一种情况下与 {@code attrs} 不一致：
 * <b>品类的 {@code param_schema} 变了、而标的没有重新保存</b>。
 * 那个场景的正解是一个批量重投影作业（I6），不是这里多一个入口 ——
 * 多一个入口就多一种「有人调了它、但调的时候没有租户上下文」的可能。
 * ⚠️ 真要做那个作业，它必须走 {@link QlzgSubjectAttrsProcessor}，
 * 不能自己再写一遍归一化：两份归一化会在第一次修 bug 时分家，
 * 而分家的表现是「作业跑完之后投影与详情页显示的不是同一个数」。
 *
 * @author 走进新时代
 */
public interface QlzgSubjectService {

    /**
     * 创建标的
     *
     * <p>🔴 {@code subjectType} 从<b>项目的品类</b>取，不看入参 ——
     * 入参里根本没有这个字段，理由见 {@link QlzgSubjectSaveReqVO} 的类注释。
     *
     * @return 编号
     */
    Long createSubject(@Valid QlzgSubjectSaveReqVO reqVO);

    /**
     * 更新标的
     *
     * <p>🔴 {@code attrs} 传 {@code null} = 不动属性、<b>也不重投影</b>；
     * 传 {@code {}} = 清空属性、并把投影行全删掉。两者的区别见
     * {@link QlzgSubjectSaveReqVO} 的类注释。
     *
     * <p>⚠️ 本方法无法把任何一列改成 SQL NULL（MP 的 {@code NOT_NULL} 字段策略），
     * 与 {@code QlzgProjectService#updateProject} 同一条限制。
     */
    void updateSubject(@Valid QlzgSubjectSaveReqVO reqVO);

    /**
     * 删除标的
     *
     * <p>🔴 两件事必须一起做，缺一件就是一个静默的坏状态：
     * <ol>
     *   <li>名下有资料 → 抛 {@code SUBJECT_HAS_MATERIAL}（见该错误码的注释）；</li>
     *   <li>标的逻辑删除，投影行<b>物理</b>删除 ——
     *       两张表的删除语义<b>不同</b>，理由见 {@code QlzgSubjectIndexDO} 的类注释。</li>
     * </ol>
     */
    void deleteSubject(Long id);

    QlzgSubjectDO getSubject(Long id);

    /**
     * 取标的，取不到抛 {@code SUBJECT_NOT_EXISTS}
     *
     * <p>🔴 资料服务（I1-d 按标的归类）、复核规则装载（I5）都要走这个方法，
     * 而不是 {@link #getSubject} —— 后者返回 null，调用方少写一个判空的表现是
     * 「往一个不存在的标的下挂资料」，而 {@code qlzg_material.subject_id} 是弱引用，
     * 数据库不会拦。
     */
    QlzgSubjectDO validateSubjectExists(Long id);

    /**
     * 项目下的全部标的，按 {@code sort} + {@code id} 升序
     *
     * <p>🔴 不分页，理由见 {@code QlzgSubjectMapper#selectListByProjectId}：
     * 附件清单汇编与评估结论汇总都要<b>全量</b>，
     * 少一个标的不会报错，只会在客户拿到报告之后被发现。
     */
    List<QlzgSubjectDO> getSubjectListByProjectId(Long projectId);

    /**
     * 批量取标的，返回 {@code id -> DO} 的映射，缺失的 id 不出现在结果里
     *
     * <p>🔴 与 {@code QlzgProjectService#getProjectMap} 是同一条约定，两条理由也一样：
     * 返回 Map 而不是 List，是因为调用方（资料列表页的「所属标的」列）要按行的
     * {@code subjectId} 去取，而 {@code IN} 查询的返回顺序由数据库决定；
     * 「按下标对位」这个错法在两三个标的时是对的，数据多了才错，
     * 表现是列表页的标的名与行内容对不上 —— 没人会当成 bug 报，只会觉得产品做得糙。
     *
     * <p>🔴 只给列表页拼装用，<b>不要</b>拿它做「这些标的都存在吗」的校验：
     * 它刻意不抛，少一个 id 就少一个 entry，调用方看不出是「不存在」还是「不是本机构的」。
     * 校验一律走 {@link #validateSubjectExists}。
     */
    Map<Long, QlzgSubjectDO> getSubjectMap(Collection<Long> ids);

    PageResult<QlzgSubjectDO> getSubjectPage(QlzgSubjectPageReqVO reqVO);

}
