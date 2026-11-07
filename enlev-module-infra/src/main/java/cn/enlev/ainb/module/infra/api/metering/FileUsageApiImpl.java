package cn.enlev.ainb.module.infra.api.metering;

import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.module.infra.api.metering.dto.FileUsageLogCreateReqDTO;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileConfigDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.service.file.FileConfigService;
import cn.enlev.ainb.module.infra.service.metering.FileUsageLogService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

/**
 * 文件计量 API 实现类
 *
 * <h3>这个类只做两件补全，其余原样交给 {@link FileUsageLogService}</h3>
 * <ol>
 *   <li>{@code storageKind} ← 按 {@code configId} 解析。
 *       🔴 刻意不让调用方填：业务模块不知道那个 config 是 S3 还是 LOCAL，
 *       而填错的表现是账单上「已对账 / 暂估」的比例解释不了 —— 它不报错。</li>
 *   <li>{@code userId} / {@code deptId} ← 当前登录用户。
 *       🔴 {@code deptId} 落的是<b>快照</b>，不是外键：人会调部门，
 *       事后 join 会把历史账单算到新部门头上。</li>
 * </ol>
 *
 * <p>🔴 不吞异常、不开新事务 —— 计量与业务同事务是 §11.14.1 纪律 ①，理由见接口注释。
 *
 * @author 走进新时代
 */
@Service
@Validated
public class FileUsageApiImpl implements FileUsageApi {

    @Resource
    private FileUsageLogService fileUsageLogService;

    @Resource
    private FileConfigService fileConfigService;

    @Override
    public Long createFileUsageLog(FileUsageLogCreateReqDTO reqDTO) {
        FileUsageLogDO usageLog = BeanUtils.toBean(reqDTO, FileUsageLogDO.class);
        usageLog.setStorageKind(resolveStorageKind(reqDTO.getConfigId()));
        if (usageLog.getUserId() == null) {
            usageLog.setUserId(SecurityFrameworkUtils.getLoginUserId());
        }
        if (usageLog.getDeptId() == null) {
            usageLog.setDeptId(SecurityFrameworkUtils.getLoginUserDeptId());
        }
        return fileUsageLogService.createUsageLog(usageLog);
    }

    /**
     * 🔴 配置查不到时<b>抛</b>，不静默落一个默认介质
     *
     * <p>落 {@code 20}（S3）的话，一次 LOCAL 部署的上传会被记成「INTENT、待对账」，
     * 而对账 Job 永远找不到它的对象存储访问日志 —— 这笔流量在账单上永久标「暂估」，
     * 且没有任何一条日志说明为什么。让它在写入那一刻就失败，
     * 与「记不上账比记错账好」是同一条取舍。
     */
    private Integer resolveStorageKind(Long configId) {
        FileConfigDO config = fileConfigService.getFileConfig(configId);
        if (config == null || config.getStorage() == null) {
            throw new IllegalArgumentException("计量流水无法解析存储介质：文件配置(" + configId + ") 不存在");
        }
        return config.getStorage();
    }

}
