package cn.enlev.ainb.module.infra.framework.file;

import cn.enlev.ainb.module.infra.dal.dataobject.file.FileConfigDO;
import cn.enlev.ainb.module.infra.service.file.FileConfigService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 启动期自检：主存储能不能做预签名直传直下 —— 启凌智估方案 §5.2 B10 的处置 ③
 *
 * <h3>为什么是启动期打一行 WARN，而不是让应用起不来</h3>
 * B10 的原文写的是「I6 启动时检查 master {@code FileConfig.storage}，非 20 则打 WARN
 * + 管理页挂横幅（🔴 <b>不 throw</b>）」。不 throw 的理由是这件事<b>不是故障</b>：
 * 私有化客户用本地磁盘 / FTP 是一种被支持的部署形态，代价是文件字节必须经服务端中转、
 * 出口带宽由平台承担。为一个合法的部署形态拒绝启动，等于把「选型」变成「起不来」，
 * 而运维在启动失败的日志里读到的是「配置错误」，方向就错了。
 *
 * <p>🔴 但也<b>不能不说</b>。「直传直下没生效」的表现是全程 200、无异常：
 * 前端拿到的是中转 URL 而不是预签名 URL，文件照常能下，只是每一次下载都在过后端的堆。
 * 没人会去翻 {@code meter_kind} 全是 {@code RELAY} 这件事，而它正是唯一的线索。
 * 所以启动时打一行 WARN、管理页挂一条横幅，两处文案同源（见 {@link PresignCapability}）。
 *
 * <h3>为什么放在 Runner 里而不是 {@code @PostConstruct}</h3>
 * 这一步要读库。{@code @PostConstruct} 跑在 Bean 初始化期，此时
 * {@code infra_file_config} 所在的库可能还没就绪（多数据源、连接池懒初始化都会撞上），
 * 而 {@link ApplicationRunner} 跑在容器刷新完之后 —— 与 {@code JobSchedulerSyncRunner}
 * 同一个理由。{@code @Order(40)} 排在它（30）之后，让「定时任务没同步」这类更要紧的话先说。
 *
 * @author 走进新时代
 */
@Slf4j
@Component
@Order(40)
public class PresignCapabilityRunner implements ApplicationRunner {

    @Resource
    private FileConfigService fileConfigService;

    @Override
    public void run(ApplicationArguments args) {
        PresignCapability capability;
        try {
            FileConfigDO master = fileConfigService.getMasterFileConfig();
            capability = PresignCapability.of(master);
        } catch (Exception ex) {
            // 🔴 读不出来也要说清楚，不能静默跳过：静默的表现与「检查过了、一切正常」一模一样，
            //    而这一次的「正常」是假的（连主配置是哪一行都没读到）
            log.error("[run][读取主文件配置失败，无法判断直传直下是否可用。"
                    + "这不影响启动，但意味着本次没有做 B10 的自检]", ex);
            return;
        }
        if (capability.presignCapable()) {
            log.info("[run][主文件配置({}/{}) 的存储器支持预签名直传直下，文件字节不经过后端]",
                    capability.configId(), capability.configName());
            return;
        }
        log.warn("[run][主文件配置({}/{}) 不支持预签名直传直下：{}]",
                capability.configId(), capability.configName(), capability.notice());
    }

}
