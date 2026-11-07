package cn.enlev.ainb.module.qlzg.dal.mysql.subject;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 评估标的 Mapper
 *
 * <h3>🔴 注入它的字段必须叫 {@code qlzgSubjectMapper}，不能叫 {@code subjectMapper}</h3>
 * 本模块的 Service 一律把类型上的 {@code Qlzg} 前缀在字段名里省掉（{@code materialMapper}、
 * {@code categoryService}……读起来干净），唯独这一个<b>不能</b>省：
 * {@code @Resource} 是<b>按名字优先</b>的，而 {@code subjectMapper} 这个 Bean 名
 * 已经被 {@code cn.enlev.ainb.module.system.dal.mysql.permission.SubjectMapper}
 * （授权主体，跟评估标的是两个毫不相干的领域概念，只是撞了名）占住了。
 *
 * <p>于是 {@code @Resource private QlzgSubjectMapper subjectMapper;} 会去取 system 那个
 * Mapper 的 JDK 代理，类型对不上，抛
 * {@code BeanNotOfRequiredTypeException: Bean named 'subjectMapper' is expected to be of type
 * 'QlzgSubjectMapper' but was actually of type 'jdk.proxy2.$Proxy152'} ——
 * <b>整个应用起不来</b>。而且它不是「qlzg 的测试挂了」这种小事：qlzg 依赖 system，
 * 那个 Bean 在任何部署形态下都在。
 *
 * <p>⚠️ 所以本模块的其余字段名<b>也只是暂时安全</b>：哪天别处冒出一个 {@code ProjectMapper}
 * 或 {@code CategoryService}，同样的启动崩溃会再来一次，而报错会把人引到「Spring 配置」上去。
 * {@code QlzgResourceFieldNameGuardTest} 扫源码钉住这件事。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgSubjectMapper extends BaseMapperX<QlzgSubjectDO> {

    /**
     * 列出项目下的全部标的，按 {@code sort} 升序
     *
     * <p>🔴 不分页：一项目多标的在住宅抵押场景下是几套到几十套，
     * 而附件清单汇编、评估结论汇总都要<b>全量</b>。分页会诱导调用方写成
     * 「取第一页就当全部」，那种 bug 的表现是「报告里少了一套房」——
     * 而少的那一套不会报错，只会在客户拿到报告之后被发现。
     */
    default List<QlzgSubjectDO> selectListByProjectId(Long projectId) {
        return selectList(new LambdaQueryWrapperX<QlzgSubjectDO>()
                .eq(QlzgSubjectDO::getProjectId, projectId)
                .orderByAsc(QlzgSubjectDO::getSort)
                .orderByAsc(QlzgSubjectDO::getId));
    }

}
