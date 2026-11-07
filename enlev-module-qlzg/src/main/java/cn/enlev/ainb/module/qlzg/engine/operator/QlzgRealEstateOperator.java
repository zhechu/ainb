package cn.enlev.ainb.module.qlzg.engine.operator;

import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgSubjectTypeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import jakarta.annotation.Resource;

/**
 * 四个 MVP 算子实现的公共父类：把「适不适用于这个品类」收成一句<b>数据驱动</b>的判定
 *
 * <h3>🔴 判据是 {@code qlzg_category.subject_type == REAL_ESTATE}，不是品类码白名单</h3>
 * 写成 {@code Set.of("REAL_ESTATE_MORTGAGE_RESIDENTIAL", ...)} 的话，
 * 机构自建一个房地产品类（{@code tenant_id != 0}，本仓允许）时，
 * 四个算子会对它一律 {@code supports == false}，
 * 于是装配期落 {@code CALCULATION_OPERATOR_NOT_IMPLEMENTED} ——
 * 而那句提示说的是「本平台还没实现这个算子」，评估师会以为要等版本。
 * 🔴 实际原因是<b>品类没被认出来</b>，这是两件完全不同的事。
 *
 * <p>用 {@code subject_type} 而不是 {@code case_kind}：后者讲的是「比什么案例」
 * （房地产成交案例 / 上市公司 / 交易案例），一个 {@code subject_type=REAL_ESTATE}
 * 的品类完全可能没有案例库（例如在建工程），此时比较法不该被装配、
 * 而成本法<b>应该</b>能装配。按 {@code case_kind} 判会把成本法一起挡掉。
 *
 * <h3>🔴 本类<b>不</b>缓存品类，也不做批量查询</h3>
 * {@code supports} 在一次测算里被调用的次数等于该方法
 * {@code requiredOperators()} 的长度（最多 3），而一次测算本身要读标的、读项目、
 * 读品类 schema、召回案例、冻结参数 —— 多两三次主键级查询在这个量级上不可见。
 * 加一层缓存的话，「改了品类的 {@code subject_type} 之后算子还认不认它」
 * 就变成一个取决于缓存 TTL 的问题，而品类配置页（I5）改完是要立刻生效的。
 *
 * @author 走进新时代
 */
public abstract class QlzgRealEstateOperator implements QlzgOperator {

    @Resource
    protected QlzgCategoryService categoryService;

    @Override
    public boolean supports(String categoryCode) {
        if (categoryCode == null) {
            return false;
        }
        // 🔴 getVisibleCategory 在品类不存在时抛 CATEGORY_NOT_EXISTS，这里刻意不接住：
        //    装配发生在「品类已校验可用」之后（QlzgCalcEngineServiceImpl 先调
        //    validateCategoryUsable），走到抛异常这一步说明两个调用点的品类码不是同一个，
        //    那是代码缺陷，静默返回 false 会把它变成「算子不支持本品类」这条误导性提示
        QlzgCategoryDO category = categoryService.getVisibleCategory(categoryCode);
        return QlzgSubjectTypeEnum.REAL_ESTATE.getType().equals(category.getSubjectType());
    }

}
