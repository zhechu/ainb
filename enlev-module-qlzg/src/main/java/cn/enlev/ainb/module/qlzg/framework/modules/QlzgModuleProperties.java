package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * {@code enlev.qlzg.modules} —— 这个部署是什么<b>形态</b>
 *
 * <h3>🔴 本类是「运行期问形态」的唯一入口，而「装配期问形态」走 {@link QlzgModuleCondition}</h3>
 * 两者都落在 {@link QlzgModuleAssembly} 上，所以口径不可能分岔。
 *
 * <p>运行期需要它的三处，全是 §2.6.3 明文允许的位置：
 * <ol>
 *   <li><b>菜单过滤器</b>（{@code QlzgMenuVisibilityCustomizer}）—— §2.6.3 第 3 条
 *       「菜单和路由按 {@code modules} 过滤 …… 关掉模块 → 菜单自动消失 → 路由 404」；</li>
 *   <li><b>形态查询端点</b>（{@code GET /qlzg/module/current}）—— 前端的红色警示区
 *       要先知道自己在哪种形态下（D17 ⑦）；</li>
 *   <li><b>部署脚本的表清单</b> —— {@link #tables()}，D17 ③「要么全建要么全不建」。</li>
 * </ol>
 * 🔴 <b>业务 Service 一个都不许有</b>：判据是
 * {@code grep -rn "modules.contains"} 在 {@code enlev-module-qlzg} 的 {@code service} 包下
 * 零命中（测试 #31 ②）。Service 要问「复核在不在」，问的是
 * {@code ObjectProvider<QlzgReviewModeResolver>} 能不能取到 —— 那是<b>Bean 存在性</b>，
 * 不是配置字符串，而 §2.6.3 第 2 条点名的正是这个手法
 *
 * <h3>⚠️ 改了配置要重启，这不是缺陷</h3>
 * §2.6.7 第 3 条：「不做运行时动态切换形态（改配置要重启）。
 * 装配是 Spring 启动期的事。运行时切换 = 两套 Bean 图共存 = 内存泄漏 + 状态不一致。
 * 🔴 重启一次是可以接受的运维成本」。
 * 所以本类<b>没有</b> {@code @RefreshScope}，也刻意在第一次读取之后把结果缓存住
 *
 * @author 走进新时代
 */
@Component
@ConfigurationProperties(prefix = "enlev.qlzg")
@Slf4j
public class QlzgModuleProperties {

    /**
     * 装配的模块；可以写模块码，也可以写形态预设名（就地展开），两者可以混写
     *
     * <p>🔴 键名与 {@link QlzgModuleAssembly#PROPERTY} 是同一个事实的两份写法：
     * 那边写的是全限定键 {@code enlev.qlzg.modules}（条件装配在扫描期只能读
     * {@code Environment}，读不到本类），这边是 {@code prefix + 字段名}。
     * 改一边必须改另一边，由 {@code QlzgModulePropertiesTest} 钉住
     */
    private List<String> modules = new ArrayList<>();

    /**
     * 解析结果。🔴 第一次读取之后就固定住 ——
     * 配置在运行期不会变（变了也要重启），而缓存住之后菜单过滤器
     * 每次请求就不必把这份集合重解析一遍
     */
    private volatile Set<QlzgModuleEnum> resolved;

    @PostConstruct
    public void logForm() {
        Set<QlzgModuleEnum> current = resolve();
        // 🔴 这一行是「这个部署是什么形态」在日志里唯一的自证。
        //    私有化现场排障时，运维手上有的是启动日志；
        //    形态不明会让「复核为什么没跑」这类问题变成猜谜
        log.info("[启凌智估] 装配形态 = {}（{} 个模块，退化形态 = {}，建表 {} 张）",
                QlzgModulePresets.describe(current), current.size(),
                QlzgModulePresets.degraded(current), QlzgModuleEnum.tablesOf(current).size());
        log.info("[启凌智估] 装配的模块：{}；没装配的模块：{}",
                current.stream().map(QlzgModuleEnum::getModule).toList(),
                Arrays.stream(QlzgModuleEnum.values())
                        .filter(item -> !current.contains(item))
                        .map(item -> item.getModule() + "(" + item.getDeliveredIn() + ")")
                        .toList());
    }

    public List<String> getModules() {
        return modules;
    }

    public void setModules(List<String> modules) {
        this.modules = modules;
        this.resolved = null;
    }

    /**
     * 当前形态装配的模块集合
     *
     * @throws IllegalStateException 配置里有认不出的名字，或缺了不可关的模块
     */
    public Set<QlzgModuleEnum> resolve() {
        Set<QlzgModuleEnum> current = resolved;
        if (current == null) {
            current = QlzgModuleAssembly.parse(modules, String.join(",", modules));
            resolved = current;
        }
        return current;
    }

    /** 某个模块装没装 */
    public boolean isEnabled(QlzgModuleEnum module) {
        return resolve().contains(module);
    }

    /**
     * 🔴 是不是退化形态（判据见 {@link QlzgModulePresets#degraded}）
     *
     * <p>用途是 §2.6.4 底线 2 / D17 ⑦：法定评估业务在退化形态下必须
     * 「告知 + 勾选确认 + {@code ack_text} 逐字快照」，
     * 而<b>不</b>是拒绝（V4 的 {@code DEGRADED_MODE_NOT_ALLOWED_FOR_STATUTORY} 已撤回，
     * 错误码编号保留不复用）
     */
    public boolean isDegraded() {
        return QlzgModulePresets.degraded(resolve());
    }

    /** 形态的名字：命中预设就报预设名，命不中照实报模块清单 */
    public String getForm() {
        return QlzgModulePresets.describe(resolve());
    }

    /**
     * 当前形态下要建的表 —— D17 ③「关掉的模块不在数据库里留半张表」的依据
     *
     * <p>🔴 <b>不含</b>三张计量表（{@code infra_file_usage_log} /
     * {@code infra_storage_snapshot} / {@code infra_resource_quota}）：
     * 它们不是 {@code qlzg_*}，由 {@code qlzg-01-platform-metering.sql} 建，
     * 而<b>所有形态都跑这一份脚本</b>（§2.6.6，计量没有开关）
     */
    public Set<String> tables() {
        return QlzgModuleEnum.tablesOf(resolve());
    }

}
