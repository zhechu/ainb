package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.framework.common.enums.TerminalEnum;
import cn.enlev.ainb.framework.web.core.util.WebFrameworkUtils;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 上传端判定 —— {@code qlzg_material.uploader_client_type} 与计量行 {@code client_type} 的<b>唯一</b>来源
 *
 * <h3>🔴 返回枚举，不返回字符串</h3>
 * 这一列同时被两处消费：资料行、{@code infra_file_usage_log}。
 * 若两处各自从请求头推一遍，就会漂移 —— 而漂移的表现是
 * 「资料面板说这批是 desktop 传的、账单上同一批记成了 web」，
 * 两个数都在库里、都合法、没有任何机制发现它们不一致。
 * 让两处都问同一个方法，这个分叉就不存在。
 *
 * <h3>🔴 「服务端判定」不等于「不可伪造」</h3>
 * 服务端<b>无法</b>从密码学上知道对面是哪一端。这里的含义是
 * <b>不从请求体、也不从任何用户可编辑的业务字段里取</b>，
 * 而是取客户端框架在传输层设的身份。这与 {@code infra_file.biz_type} 是同一条纪律：
 * 这一列的价值在于<b>不是用户随手填的</b>，不在于不可伪造。
 * 要伪造它得改客户端，而改客户端的人已经能做更直接的事了。
 *
 * <h3>⚠️ 判定顺序是有讲究的：越具体的信号越先看</h3>
 * {@code X-Client-Type} 是我们自己的客户端<b>刻意</b>设的头 → 桌面端 UA 标记 →
 * 框架的 {@code terminal} 头 → 兜底 {@code web}。
 * 反过来先看 {@code terminal} 的话，一个内嵌 WebView 的桌面客户端
 * （UA 里带着 {@code Chrome}，{@code terminal} 又可能被设成 31）会被判成 {@code app}，
 * 而它其实是 {@code desktop}。这类误判<b>不报错</b>，只是账单上少一个端。
 *
 * <h3>⚠️ MVP 期 {@code app} 恒为空</h3>
 * 移动端在二轮已移出 MVP（§13.5），管理端 Vue3 也<b>不发</b> {@code terminal} 头
 * （那个头是会员/小程序端的约定）。但判定照写、列照建：
 * 将来补埋点等于<b>历史数据永久缺一块</b>（§13.5.2 第 2 条），
 * 而「缺的那一块」在账单上是无法与「本来就是 0」区分的。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
public class QlzgClientTypeResolver {

    /**
     * 端标识头，取值 {@code web} / {@code app} / {@code desktop}（方案 §9.6 那张端无关契约表）
     *
     * <p>🔴 头名<b>定稿为 {@code X-Client-Type}</b>，不是本仓一度用过的 {@code X-Enlev-Client}。
     * 改名的窗口只有现在：MVP 期没有任何客户端发过它（Web 端不发、移动端移出、桌面端在 I23），
     * 所以零迁移成本；等 I23 照着 §9.6 那份文档写出一个发 {@code X-Client-Type} 的 Electron，
     * 而服务端读的是另一个名字，判定链会一路兜到 {@code web} —— <b>全程不报错</b>，
     * 表现是「桌面端上线了、账单上桌面端流量恒为 0」，与「没人用桌面端」在数据上无法区分。
     * 而 §9.6 说这一列缺失等于历史数据永久缺一块。
     *
     * <p>⚠️ 别加「两个名字都收」的兼容：那样错的那个会一直能用，
     * 也就永远没人发现客户端发错了。D14 要的是<b>定稿</b>，不是宽容。
     *
     * <p>桌面客户端（LocalBridge 宿主）刻意设它，因为它的 UA 里必然带着内嵌浏览器的字样，
     * 光看 UA 认不出来。
     */
    public static final String HEADER_CLIENT = "X-Client-Type";

    /**
     * 桌面客户端在 UA 里带的标记
     *
     * <p>🔴 与 {@link #HEADER_CLIENT} 是同一件事的两个信号，都留着：
     * 头是<b>我们</b>设的、能改；UA 是<b>宿主框架</b>设的，改它要动打包配置。
     * 两者都对不上时说明客户端版本不匹配 —— 那时兜底成 {@code web}，
     * 至少这份流量在账上，只是端归错了。
     */
    private static final String[] DESKTOP_UA_MARKERS = {"EnlevDesktop", "QLZGDesktop", "LocalBridge"};

    /**
     * 判定当前请求的上传端
     *
     * @return 永不为 null；无请求上下文（定时任务、MQ 消费）时兜到 {@code web}
     */
    public FileUsageClientTypeEnum resolve() {
        HttpServletRequest request = WebFrameworkUtils.getRequest();
        if (request == null) {
            // 定时任务与 MQ 消费没有请求上下文。兜到 web 而不是抛：
            // 这两个场景确实不产生用户上传（它们跑抽取与归档），
            // 而 client_type 是 NOT NULL 列，抛出来会让整条计量行写不进去 ——
            // 「记不上账」比「端归错了」严重得多
            return FileUsageClientTypeEnum.WEB;
        }

        String header = request.getHeader(HEADER_CLIENT);
        FileUsageClientTypeEnum fromHeader = matchClient(header);
        if (fromHeader != null) {
            return fromHeader;
        }

        String userAgent = request.getHeader("User-Agent");
        if (userAgent != null) {
            for (String marker : DESKTOP_UA_MARKERS) {
                if (userAgent.contains(marker)) {
                    return FileUsageClientTypeEnum.DESKTOP;
                }
            }
        }

        Integer terminal = WebFrameworkUtils.getTerminal();
        if (terminal != null && !TerminalEnum.UNKNOWN.getTerminal().equals(terminal)) {
            return FileUsageClientTypeEnum.APP;
        }
        return FileUsageClientTypeEnum.WEB;
    }

    /**
     * 把 {@link #HEADER_CLIENT} 的值对上枚举
     *
     * <p>🔴 认不出来时返回 null（继续往下判），<b>不</b>抛错也<b>不</b>兜到 web：
     * 一个拼错的头（{@code Desktpo}）如果直接兜成 web，UA 那一步就永远走不到了，
     * 而 UA 本来能认出它是桌面端。让判定链走完，比在第一个信号上就下结论更稳。
     */
    private FileUsageClientTypeEnum matchClient(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String normalized = header.trim();
        for (FileUsageClientTypeEnum item : FileUsageClientTypeEnum.values()) {
            if (item.getClientType().equalsIgnoreCase(normalized)) {
                return item;
            }
        }
        log.warn("[matchClient][{}({}) 不是已知取值，继续按 UA 与 terminal 判定]", HEADER_CLIENT, header);
        return null;
    }

    /**
     * 服务端<b>实际收到</b>的 {@link #HEADER_CLIENT} 原始值；没送到就是 null
     *
     * <p>🔴 与 {@link #resolve()} 并列使用，专治一种<b>全程不报错</b>的故障：
     * 客户端发了个拼错的头（或压根没发），判定链一路兜到 {@code web}，
     * 于是账单上那一端恒为 0，而「0」与「没采」在数据上无法区分。
     * 把原始值回显给客户端（{@code QlzgBridgeCapabilityRespVO#clientTypeHeader}），
     * 它自己一眼就能看出发没发对 —— 不用等到月底对账才发现少一个端。
     */
    public String resolveRawHeader() {
        HttpServletRequest request = WebFrameworkUtils.getRequest();
        return request == null ? null : request.getHeader(HEADER_CLIENT);
    }

}
