package cn.enlev.ainb.module.qlzg.dal.mysql.subject;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectIndexDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 标的属性投影 Mapper —— {@code qlzg_subject_index}
 *
 * <h3>🔴 本 Mapper 的每一个方法都<b>显式</b>带 {@code tenantId} 参数</h3>
 * 这张表是全清单里唯一不继承 {@code TenantBaseDO} 的 qlzg 表。
 * 实测 {@code TenantDatabaseInterceptor#computeIgnoreTable} 对它的返回值是
 * <b>false</b>（已注册的表 + 没打 {@code @TenantIgnore} ⇒ 不忽略），
 * 所以拦截器<b>会</b>自动拼 {@code tenant_id = ?}，脚本 03 第 324 行的注释把机制说反了。
 *
 * <p>🔴 但显式条件<b>照写</b>，理由从「唯一防线」换成了「纵深防御」：
 * 真正会出事的路径是有人把这张表加进 {@code enlev.tenant.ignore-tables}
 * （{@code agent_model_price} 就是这么进去的）—— 那一刻所有隐式过滤同时消失，
 * 而唯一的现象是「A 机构看见 B 机构的标的面积」。写了显式条件，那次配置改动就不会造成泄露。
 *
 * <p>代价是同一条 SQL 里出现两次 {@code tenant_id = ?}（拦截器一次、这里一次）。
 * 这是可接受的冗余：它换来的是「隔离不依赖某个配置项当前没被人动过」。
 *
 * <h3>🔴 物理删除</h3>
 * {@code deleteBySubjectId} 是真删。DO 不继承 {@code BaseDO} ⇒ 没有 {@code @TableLogic}
 * ⇒ MP 生成的是 {@code DELETE FROM}。这是刻意的，理由见 {@link QlzgSubjectIndexDO} 的类注释。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgSubjectIndexMapper extends BaseMapperX<QlzgSubjectIndexDO> {

    /**
     * 清空一个标的的投影，供重投影前调用
     *
     * <p>🔴 重投影的动作是「先 DELETE 再批量 INSERT」，不是「逐 key UPSERT」。
     * 后者会留下<b>已经从 schema 里删掉、但投影里还在</b>的僵尸行，
     * 而僵尸行的表现是「规则判定用了一个界面上根本填不了的属性」——
     * 极难定位，因为用户在标的详情里看不到那个属性。
     *
     * <p>🔴 必须与 {@code qlzg_subject.attrs} 的保存在<b>同一个事务</b>里，
     * 不能异步、不能发事件。理由见 {@link QlzgSubjectIndexDO} 引用的
     * {@code QlzgSubjectDO} 类注释。
     */
    default int deleteBySubjectId(Long tenantId, Long subjectId) {
        return delete(new LambdaQueryWrapperX<QlzgSubjectIndexDO>()
                .eq(QlzgSubjectIndexDO::getTenantId, tenantId)
                .eq(QlzgSubjectIndexDO::getSubjectId, subjectId));
    }

    /**
     * 读一个标的的全部投影
     */
    default List<QlzgSubjectIndexDO> selectListBySubjectId(Long tenantId, Long subjectId) {
        return selectList(new LambdaQueryWrapperX<QlzgSubjectIndexDO>()
                .eq(QlzgSubjectIndexDO::getTenantId, tenantId)
                .eq(QlzgSubjectIndexDO::getSubjectId, subjectId));
    }

    /**
     * 🔴 批量筛查：按属性键值找标的（走 {@code idx_key_str} / {@code idx_key_num}）
     *
     * <p>这张表存在的<b>唯一理由</b>就是让规则能用 SQL 表达，从而支持
     * 「找出本机构所有面积超标的在办项目」这类批量筛查 ——
     * 那是技术负责人和监管闸口的日常动作，不是给单份报告用的。
     */
    default List<QlzgSubjectIndexDO> selectListByAttrKey(Long tenantId, String categoryCode, String attrKey) {
        return selectList(new LambdaQueryWrapperX<QlzgSubjectIndexDO>()
                .eq(QlzgSubjectIndexDO::getTenantId, tenantId)
                .eqIfPresent(QlzgSubjectIndexDO::getCategoryCode, categoryCode)
                .eq(QlzgSubjectIndexDO::getAttrKey, attrKey));
    }

}
