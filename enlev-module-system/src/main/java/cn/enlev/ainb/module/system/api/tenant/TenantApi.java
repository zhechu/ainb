package cn.enlev.ainb.module.system.api.tenant;

/**
 * 多租户的 API 接口（业务模块用的那一半）
 *
 * <h3>🔴 为什么不把这两个方法加进 {@code TenantCommonApi}</h3>
 * 那一个住在 {@code enlev-common}，是给<b>框架</b>用的（租户拦截器要列出租户、要校验租户），
 * 它的实现者只有一个、但它的<b>读者</b>是全部框架 starter。
 * 往那里加「取机构名」这种业务读法，等于让每一个 starter 都看见一个它用不到的方法，
 * 而下一个人加业务读法时会照着加进去 —— 那个接口就会长成
 * 「系统模块的公开面」，而它本来的边界是「框架需要知道租户的哪几件事」。
 * 所以业务侧另开一个接口，与 {@code AdminUserApi} / {@code DeptApi} 同一层。
 *
 * @author 走进新时代
 */
public interface TenantApi {

    /**
     * 取机构（租户）名，取不到返回 {@code null}
     *
     * <p>🔴 启凌智估的报告页眉要印它（§11.17.1 把「页眉页脚内容来源：机构名 / 报告编号 / 页码」
     * 划给<b>平台</b>管，所以它不是 {@code param_schema} 里的一项、也不经 {@code field_mapping}）。
     *
     * <p>🔴 取不到<b>不抛</b>：机构名缺失的后果应该是页眉上那一处留白并被成文引擎
     * 记成一条 {@code missing}，而不是整份报告渲不出来 ——
     * 而「渲不出来」在评估师眼里等于「平台坏了」，他手上有几百个字段的报告，
     * 却没有一个界面能补上一个机构名。
     */
    String getTenantName(Long id);

}
