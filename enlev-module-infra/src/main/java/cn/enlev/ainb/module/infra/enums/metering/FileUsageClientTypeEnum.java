package cn.enlev.ainb.module.infra.enums.metering;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 客户端类型：{@code infra_file_usage_log.client_type}。
 *
 * <h3>🔴 为什么不复用 {@code TerminalEnum}</h3>
 * 框架里已有 {@code cn.enlev.ainb.framework.common.enums.TerminalEnum}，但两者回答的不是同一个问题：
 * {@code TerminalEnum} 是<b>登录态的来源渠道</b>（微信小程序 / 公众号 / H5 / App，{@code Integer} 编码，
 * 由 OAuth2 登录时写入 token），而本枚举是<b>这次文件动作从哪一端发起</b>（{@code varchar(16)}）。
 * 差别在两处会咬人：
 * <ul>
 *   <li>{@link #DESKTOP}（LocalBridge 桌面桥）与 {@link #OPEN_API}（第三方系统调用）
 *       在 {@code TerminalEnum} 里没有对应值——它们不是登录渠道；</li>
 *   <li>分享链接的外部访问者<b>根本没有登录态</b>，取不到 terminal，但计量行照样要落
 *       （§11.14.1：{@code user_id} 为 NULL、{@code tenant_id} 仍非空）。</li>
 * </ul>
 *
 * <h3>🔴 MVP 期 {@link #APP} 恒为空，但列与埋点照建</h3>
 * 移动端查勘拍照被移到了 I27（方案 §13.5.2 第 2 条）。但这一列必须现在就建：
 * <b>将来补埋点等于历史数据永久缺一块</b>——计量是收费依据，补不回来的那一块
 * 表现为「账单上移动端流量是 0」，而 0 与「没采」在客户眼里是两件事。
 *
 * <h3>⚠️ 取值由服务端判定，不接受调用方传入</h3>
 * 来源是 {@code X-Client-Type} 请求头（I6 定稿，头名与理由见 qlzg 的 {@code QlzgClientTypeResolver}）。
 * 🔴 <b>判定与落库的唯一入口是那个 Resolver，不是本枚举的 {@link #of(String)}</b>：
 * Resolver 认不出头值时会<b>继续往下判</b>（桌面端 UA 标记 → {@code terminal} → 兜 {@link #WEB}），
 * 而 {@code of()} 直接兜 {@code WEB} —— 先兜就等于让 UA 那一步永远走不到，
 * 一个拼错的头会把一台桌面机记成 Web。{@code of()} 留着是给「已经在库里的字符串」反查用的，
 * 不是请求路径上的校验点。
 * 若不校验，前端随手传一个 {@code desktop}
 * 就能把自己的流量记到别的口径上——而按端分摊正是私有化客户做内部结算的依据。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum FileUsageClientTypeEnum {

    /** Web 管理端（ainb-ui-admin-vue3）。🔴 也是认不出取值时的兜底 */
    WEB("web", "Web 管理端"),

    /** 移动端（ainb-ui-admin-uniapp）。🔴 I27 才有真实流量 */
    APP("app", "移动端"),

    /** 桌面桥 LocalBridge（整包上传 / 目录扫描 / 本地转换）。I6 定稿 */
    DESKTOP("desktop", "桌面桥"),

    /** 开放 API（E 档客户系统对接）。🔴 调用方行为不可观测，故 ai_token_cap 收紧到 2.0× */
    OPEN_API("open_api", "开放接口"),
    ;

    private final String clientType;
    private final String description;

    /**
     * 按已落库的字符串反查，认不出来的一律兜到 {@link #WEB}
     *
     * <p>不返回 null：这一列 {@code NOT NULL}。兜到 WEB 而不是抛异常，是因为
     * 「客户端类型认不出」不该让一次业务操作失败——它是计量维度，不是安全边界。
     *
     * <p>🔴 <b>不要拿它去解析请求头</b>：请求路径上的判定在 qlzg 的
     * {@code QlzgClientTypeResolver}，那里认不出头值会继续按 UA 与 {@code terminal} 往下判，
     * 而这里会当场兜成 {@code WEB}、把后面两步永远挡掉（理由见类注释）
     */
    public static FileUsageClientTypeEnum of(String clientType) {
        for (FileUsageClientTypeEnum item : values()) {
            if (item.clientType.equalsIgnoreCase(clientType)) {
                return item;
            }
        }
        return WEB;
    }

}
