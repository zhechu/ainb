package cn.enlev.ainb.module.qlzg.service.archive;

import cn.hutool.core.collection.CollUtil;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.infra.api.file.FileRetentionChecker;
import cn.enlev.ainb.module.qlzg.dal.dataobject.archive.QlzgArchiveDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.archive.QlzgArchiveMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.provenance.QlzgProvenanceMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 启凌智估的<b>档案保留期锁</b>（方案 §5.2 B9 第 ① 步、§11.12 闸 G-09）
 *
 * <p>{@code infra} 的 {@code FileServiceImpl} 在删任何文件之前会问一遍容器里全部
 * {@link FileRetentionChecker}，本类是 qlzg 那一份回答：
 * <b>这个文件是不是某份档案的组成部分，而那份档案还在保留期内</b>。
 *
 * <h3>🔴 为什么不能只查 {@code qlzg_archive}（V5 第 ① 步的字面写法）</h3>
 * V5 的原话是「查 {@code qlzg_archive.file_manifest} 里的 {@code file_id} 集合，
 * 命中且 {@code retain_until > today} → 抛」。那一支<b>照做了</b>（{@link #lockByArchive}，
 * 只把 {@code >} 收成了 {@code >=}：到期日当天算「未到期」，理由与这处<b>有记录的偏离</b>
 * 写在 {@code QlzgArchiveMapper#selectListInRetention} 上），
 * 而它<b>不够</b>，理由是一个很具体的事实：
 * <p>⚠️ <b>归档动作（往 {@code qlzg_archive} 写行）是 I31 的交付物，MVP 里那张表恒为空。</b>
 * 于是「只查那张表」的检查器在 MVP 里<b>一个文件也保护不到</b>，
 * 而 MVP 里已经能定稿报告了（I4 / I5 交付）——
 * 定稿那一刻起，报告的 Word / 计算成果表 Excel / 全部溯源快照 / 项目资料
 * 就是法第 29 条意义上的档案（法定评估 30 年、非法定 15 年）。
 * 那段时间里，「基础设施 → 文件管理」页上的删除按钮能把它们连字节一起销毁，
 * 而对象存储的删除<b>不可撤销</b>。
 * <p>🔴 这就是 B9 原文描述的那个后果：「如果 qlzg 的档案文件被这个端点扫到，
 * 等于帮客户违法销毁档案」（第 50 条罚则：机构停业 6–12 个月 + 违法所得 1–5 倍罚款）。
 * 一个恒返回空 Map 的检查器不是「暂时还没用上」，是<b>把这道闸装成了样子</b> ——
 * 而它比没装更坏：装了之后，下一个人会以为档案有锁看着。
 *
 * <h3>🔴 锁的范围照 {@code qlzg_archive.file_manifest} 那一列的注释抄，不是自己拟的</h3>
 * 脚本 05 逐字列了归档件清单：
 * 「报告 Word / 计算成果表 Excel / 签章页扫描 / 全部溯源快照 / 审批记录 / 委托合同 / 承诺函」。
 * 本类锁其中<b>MVP 够得着</b>的那几项，另外加上工作底稿（{@code qlzg_material}）：
 * <table border="1">
 *   <tr><th>清单里的项</th><th>MVP 落点</th><th>本类</th></tr>
 *   <tr><td>报告 Word / 计算成果表 Excel</td>
 *       <td>{@code qlzg_report} 与 {@code qlzg_report_version} 的 word/excel/pdf_file_id</td>
 *       <td>🔒 {@link #lockByFinalizedReport} / {@link #lockByVersion}</td></tr>
 *   <tr><td>全部溯源快照</td><td>{@code qlzg_provenance.snapshot_file_id}</td>
 *       <td>🔒 {@link #lockByProvenance}</td></tr>
 *   <tr><td>委托合同</td><td>{@code qlzg_project.contract_file_id}</td>
 *       <td>🔒 {@link #lockByProjectContract}</td></tr>
 *   <tr><td>工作底稿（法第 29 条的档案本体之一）</td><td>{@code qlzg_material.file_id}</td>
 *       <td>🔒 {@link #lockByMaterial}</td></tr>
 *   <tr><td>签章页扫描</td><td>{@code qlzg_sign.sign_file_id}</td>
 *       <td>⬜ 签发是后续迭代，MVP 没有那张表的 Mapper</td></tr>
 *   <tr><td>审批记录 / 承诺函</td><td>bpm 侧 / 未定</td>
 *       <td>⬜ 审批链是 I30，承诺函 V5 没给落点</td></tr>
 * </table>
 * 🔴 那三行 ⬜ 是<b>欠账不是设计</b>：等对应迭代交付时，在这里各加一个 {@code lockByXxx}。
 * 加的时候照抄现有几个的形状 —— 判据永远是「它属于一份<b>已定稿</b>的报告吗」。
 *
 * <h3>🔴 判据是「已定稿」，不是「已归档」，也不是「项目没作废」</h3>
 * {@code QlzgReportStatusEnum#FINALIZED} 的注释写了：定稿之后要改，不改原件，
 * 新建版本走回 DRAFT。所以一份报告的<b>第一次</b>定稿就是它成为档案的那一刻，
 * 而 {@code qlzg_report.finalized_at} 只写一次、永不更新。
 * <p>⚠️ {@code VOIDED}（已作废）<b>同样锁</b>：那一行的注释写着
 * 「不物理删除，作废报告连同其全部溯源、审批链、签章记录一起保留，
 * 因为『为什么作废』本身就是审计对象」。
 * 🔴 所以本类的判据写成 {@code status != DRAFT}，而<b>不是</b> {@code status == FINALIZED} ——
 * 后一种写法会把作废报告的档案放出去，而「作废」恰好是最容易被质询的一类。
 *
 * <h3>⚠️ 一律走租户拦截器</h3>
 * 本类的每一个查询都<b>不</b>用 {@code TenantUtils.executeIgnore}：
 * 删除文件本来就只能删自己租户的（{@code FileServiceImpl#validateFileTenant}），
 * 跨租户读一次档案等于用别人的保留期去锁自己的文件，或者反过来 —— 两个都是错的。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
public class QlzgFileRetentionChecker implements FileRetentionChecker {

    /** {@code file_manifest} 里存文件编号的那一个键（脚本 05：「逐项带 file_id + sha256」） */
    private static final String MANIFEST_FILE_ID = "file_id";

    @Resource
    private QlzgArchiveMapper archiveMapper;
    @Resource
    private QlzgReportMapper reportMapper;
    @Resource
    private QlzgReportVersionMapper reportVersionMapper;
    @Resource
    private QlzgProvenanceMapper provenanceMapper;
    @Resource
    private QlzgProjectMapper projectMapper;
    @Resource
    private QlzgMaterialMapper materialMapper;

    @Override
    public Map<Long, String> findLockedFiles(Collection<Long> fileIds) {
        Set<Long> ids = new LinkedHashSet<>();
        if (fileIds != null) {
            // 🔴 摘掉 null：infra_file.id 是主键不可能为 null，
            //    但调用方拼出来的集合可能含 null（比如某个 DO 的 wordFileId 没填），
            //    而 null 进了 IN (...) 之后不同驱动的表现不一致
            fileIds.stream().filter(Objects::nonNull).forEach(ids::add);
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        LocalDate today = LocalDate.now();
        Map<Long, String> locked = new LinkedHashMap<>();

        // ① V5 第 ① 步的字面要求：归档清单 + retain_until > today
        lockByArchive(locked, ids, today);

        // ② 已定稿（含已作废）报告自己那一串文件 —— MVP 里真正在保护东西的是这一支，见类注释。
        //    🔴 前三支各自往 archivedProjectIds 里攒，攒完了才跑后两支：
        //    委托合同与资料的锁范围是「该项目下已有报告定稿」，而「哪几个项目算」
        //    要从【版本行】与【溯源行】那两条路也能推出来 —— 先跑后两支会漏掉它们
        Set<Long> archivedProjectIds = new LinkedHashSet<>();
        lockByFinalizedReport(locked, ids, archivedProjectIds);
        lockByVersion(locked, ids, archivedProjectIds);
        lockByProvenance(locked, ids, archivedProjectIds);
        // ③ 🔴 上面三支只能认出「本次要删的文件<b>正好</b>挂在报告 / 版本 / 溯源上」的那些项目，
        //    而委托合同与工作底稿压根不在这三张表里 —— 见 extendArchivedProjectsByDeletedFiles
        extendArchivedProjectsByDeletedFiles(ids, archivedProjectIds);
        lockByProjectContract(locked, ids, archivedProjectIds);
        lockByMaterial(locked, ids, archivedProjectIds);

        if (!locked.isEmpty()) {
            log.info("[findLockedFiles][档案保留期挡住了 {} 个文件的删除：{}]", locked.size(), locked.keySet());
        }
        return locked;
    }

    // ==================== ① 归档清单 ====================

    private void lockByArchive(Map<Long, String> locked, Set<Long> ids, LocalDate today) {
        for (QlzgArchiveDO archive : archiveMapper.selectListInRetention(today)) {
            if (CollUtil.isEmpty(archive.getFileManifest())) {
                continue;
            }
            String reason = "已归档"
                    + (archive.getArchiveNo() == null || archive.getArchiveNo().isBlank()
                            ? "" : "（档案号 " + archive.getArchiveNo() + "）")
                    + "，保留至 " + archive.getRetainUntil()
                    + "（法第 29 条，归档后不可删除）";
            for (Map<String, Object> item : archive.getFileManifest()) {
                Long fileId = fileIdOf(item);
                // 🔴 只锁【这一次要删的】那些：清单里其余的文件与本次调用无关，
                //    把它们一起塞进返回值会让报错列出一屏不相干的编号
                if (fileId != null && ids.contains(fileId)) {
                    locked.putIfAbsent(fileId, reason);
                }
            }
        }
    }

    /**
     * 从清单的一项里取出 {@code file_id}
     *
     * <p>🔴 认 {@link Number} 与 {@link String} 两种：{@code file_manifest} 是 {@code json} 列，
     * 而 JSON 里的一个大整数会被 Jackson 读成 {@link Long}、{@link Integer}，
     * 也可能（如果当初是拼字符串写进去的）读成 {@link String}。
     * <p>⚠️ 认不出来就返回 {@code null}（= 不锁），而不是抛：
     * 一行写坏了的清单不该让整个文件管理页删不了任何东西。
     * 🔴 但那<b>不</b>等于静默 —— 这里打一条 WARN，因为「清单里有一项认不出 file_id」
     * 意味着那一份归档件<b>不在锁的保护下</b>，而这是 G-09 完整性判定要报的事。
     */
    private Long fileIdOf(Map<String, Object> item) {
        if (item == null) {
            return null;
        }
        Object raw = item.get(MANIFEST_FILE_ID);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ignored) {
                // 落到下面那条 WARN
            }
        }
        if (raw != null) {
            log.warn("[fileIdOf][归档清单里有一项的 {} 认不出来（{}），那一份归档件不在保留期锁的保护下]",
                    MANIFEST_FILE_ID, raw);
        }
        return null;
    }

    // ==================== ② 已定稿报告自己那一串 ====================

    private void lockByFinalizedReport(Map<Long, String> locked, Set<Long> ids,
                                       Set<Long> archivedProjectIds) {
        List<QlzgReportDO> reports = reportMapper.selectList(
                new LambdaQueryWrapperX<QlzgReportDO>()
                        .ne(QlzgReportDO::getStatus, QlzgReportStatusEnum.DRAFT.getStatus())
                        .and(w -> w.in(QlzgReportDO::getWordFileId, ids)
                                .or().in(QlzgReportDO::getExcelFileId, ids)
                                .or().in(QlzgReportDO::getPdfFileId, ids)));
        for (QlzgReportDO report : reports) {
            if (report.getProjectId() != null) {
                archivedProjectIds.add(report.getProjectId());
            }
            lockAll(locked, ids, "已定稿报告 " + report.getReportNo() + " 的交付物"
                            + "（定稿即成档案，法第 29 条：法定 30 年 / 非法定 15 年）",
                    report.getWordFileId(), report.getExcelFileId(), report.getPdfFileId());
        }
    }

    private void lockByVersion(Map<Long, String> locked, Set<Long> ids, Set<Long> archivedProjectIds) {
        List<QlzgReportVersionDO> versions = reportVersionMapper.selectList(
                new LambdaQueryWrapperX<QlzgReportVersionDO>()
                        .and(w -> w.in(QlzgReportVersionDO::getWordFileId, ids)
                                .or().in(QlzgReportVersionDO::getExcelFileId, ids)
                                .or().in(QlzgReportVersionDO::getPdfFileId, ids)));
        if (versions.isEmpty()) {
            return;
        }
        // 🔴 版本行自己不带报告状态，所以要回查一次：一份 DRAFT 报告的历史版本
        //    是【还在改的稿子】，删掉它是正常的编辑动作，不是销毁档案
        Map<Long, QlzgReportDO> reports = reportsByIds(versions.stream()
                .map(QlzgReportVersionDO::getReportId).collect(Collectors.toSet()));
        for (QlzgReportVersionDO version : versions) {
            QlzgReportDO report = reports.get(version.getReportId());
            if (report == null || isDraft(report)) {
                continue;
            }
            if (report.getProjectId() != null) {
                archivedProjectIds.add(report.getProjectId());
            }
            lockAll(locked, ids, "已定稿报告 " + report.getReportNo() + " 第 " + version.getVersionNo()
                            + " 版的成稿文件（定稿之后改报告是新建版本、不改原件，所以每一版都在档案里）",
                    version.getWordFileId(), version.getExcelFileId(), version.getPdfFileId());
        }
    }

    private void lockByProvenance(Map<Long, String> locked, Set<Long> ids, Set<Long> archivedProjectIds) {
        List<QlzgProvenanceDO> rows = provenanceMapper.selectList(
                new LambdaQueryWrapperX<QlzgProvenanceDO>()
                        .in(QlzgProvenanceDO::getSnapshotFileId, ids));
        if (rows.isEmpty()) {
            return;
        }
        Map<Long, QlzgReportDO> reports = reportsByIds(rows.stream()
                .map(QlzgProvenanceDO::getReportId).collect(Collectors.toSet()));
        for (QlzgProvenanceDO row : rows) {
            QlzgReportDO report = reports.get(row.getReportId());
            // ⚠️ report_id 由脚本 15 放开为可空（I3 阶段报告行还不存在），
            //    那种溯源行不属于任何一份档案，不锁
            if (report == null || isDraft(report)) {
                continue;
            }
            if (report.getProjectId() != null) {
                archivedProjectIds.add(report.getProjectId());
            }
            locked.putIfAbsent(row.getSnapshotFileId(),
                    "已定稿报告 " + report.getReportNo() + " 的溯源原文快照"
                            + "（法第 29 条要求报告档案期间可读，而快照是那个数字当时唯一的自证）");
        }
    }

    /**
     * 把「本次要删的合同 / 资料所属的项目」也算进已定稿项目集合里
     *
     * <p>🔴 <b>这一步不做，委托合同与工作底稿那一支的锁在多数真实场景下是空的。</b>
     * 上面三支认项目的方式是「报告 / 版本 / 溯源行上的三个 {@code file_id} 命中本次待删集合」，
     * 而删除一份委托合同时，待删集合里<b>只有那个合同的编号</b> ——
     * 报告行上的 word / excel / pdf 一个也不在里面，三支全部落空，
     * {@code archivedProjectIds} 是空的，后两支直接 {@code return}。
     * 表现是「定稿项目的委托合同能删」，全程 200、无异常、无日志。
     *
     * <p>⚠️ 同一种落空还会发生在<b>报告自己一个成稿文件都没有</b>的时候：
     * I4 的定稿并不强制生成 Word（模板没配就是没有），
     * 那种 FINALIZED 行的三列全是 {@code NULL}，而 {@code NULL IN (...)} 恒不成立 ——
     * 报告定过稿这件事从待删文件这一侧<b>根本推不出来</b>，只能反过来问库。
     *
     * <p>所以判定的方向在这里<b>掉了个头</b>：不是「待删文件属于哪份已定稿报告」，
     * 而是「待删文件属于哪几个项目 → 那几个项目里有没有报告已经定稿（含作废）」。
     * 两条查询都走已有索引、都只挑一列，比反向扫 {@code qlzg_report} 全表便宜。
     */
    private void extendArchivedProjectsByDeletedFiles(Set<Long> ids, Set<Long> archivedProjectIds) {
        Set<Long> candidates = new LinkedHashSet<>();

        LambdaQueryWrapperX<QlzgProjectDO> contractWrapper = new LambdaQueryWrapperX<QlzgProjectDO>()
                .in(QlzgProjectDO::getContractFileId, ids);
        contractWrapper.select(QlzgProjectDO::getId);
        for (QlzgProjectDO project : projectMapper.selectList(contractWrapper)) {
            if (project.getId() != null) {
                candidates.add(project.getId());
            }
        }

        LambdaQueryWrapperX<QlzgMaterialDO> materialWrapper = new LambdaQueryWrapperX<QlzgMaterialDO>()
                .in(QlzgMaterialDO::getFileId, ids);
        materialWrapper.select(QlzgMaterialDO::getProjectId);
        for (QlzgMaterialDO material : materialMapper.selectList(materialWrapper)) {
            if (material.getProjectId() != null) {
                candidates.add(material.getProjectId());
            }
        }

        // 已经认定过的不必再问一遍
        candidates.removeAll(archivedProjectIds);
        if (candidates.isEmpty()) {
            return;
        }

        LambdaQueryWrapperX<QlzgReportDO> reportWrapper = new LambdaQueryWrapperX<QlzgReportDO>()
                .in(QlzgReportDO::getProjectId, candidates);
        // 🔴 ne 与 select 都没有被 LambdaQueryWrapperX 重写成返回自己（只有 neIfPresent），
        //    所以只能先建对象、再逐个调用，不接返回值 —— 写成链式的那一支编译不过
        reportWrapper.ne(QlzgReportDO::getStatus, QlzgReportStatusEnum.DRAFT.getStatus());
        reportWrapper.select(QlzgReportDO::getProjectId);
        for (QlzgReportDO report : reportMapper.selectList(reportWrapper)) {
            if (report.getProjectId() != null) {
                archivedProjectIds.add(report.getProjectId());
            }
        }
    }

    private void lockByProjectContract(Map<Long, String> locked, Set<Long> ids, Set<Long> archivedProjectIds) {
        if (archivedProjectIds.isEmpty()) {
            // 🔴 这一支的锁范围是【已经有报告定稿的那些项目】，而不是全部项目：
            //    一个刚立项、还没出过报告的项目，它的委托合同还不是档案，
            //    删错了要能删（否则「上传错文件」变成一个没有出口的操作）
            return;
        }
        List<QlzgProjectDO> projects = projectMapper.selectList(
                new LambdaQueryWrapperX<QlzgProjectDO>()
                        .in(QlzgProjectDO::getId, archivedProjectIds)
                        .in(QlzgProjectDO::getContractFileId, ids));
        for (QlzgProjectDO project : projects) {
            locked.putIfAbsent(project.getContractFileId(),
                    "项目 " + project.getProjectNo() + " 的委托合同，而该项目下已有报告定稿"
                            + "（〔2017〕33 号要求的档案件之一）");
        }
    }

    private void lockByMaterial(Map<Long, String> locked, Set<Long> ids, Set<Long> archivedProjectIds) {
        if (archivedProjectIds.isEmpty()) {
            return;
        }
        List<QlzgMaterialDO> materials = materialMapper.selectList(
                new LambdaQueryWrapperX<QlzgMaterialDO>()
                        .in(QlzgMaterialDO::getProjectId, archivedProjectIds)
                        .in(QlzgMaterialDO::getFileId, ids));
        for (QlzgMaterialDO material : materials) {
            locked.putIfAbsent(material.getFileId(),
                    "项目下已有报告定稿，而这份资料是它的工作底稿（法第 29 条的档案本体之一）");
        }
    }

    // ==================== 公共小件 ====================

    /**
     * 🔴 判据写成「<b>是</b> DRAFT 就不锁」，与 {@code QlzgReportStatusEnum#editable()} 同一条纪律：
     * I30 装上 workflow 之后会多出 4 个中间状态，那些状态下报告已经交出去审了，
     * 它的文件<b>不该</b>还能被删。写成「是 FINALIZED 才锁」会把它们默认判成可删（危险方向）
     */
    private static boolean isDraft(QlzgReportDO report) {
        return QlzgReportStatusEnum.DRAFT.getStatus().equals(report.getStatus());
    }

    /**
     * 按编号取报告，只挑判定要的四列
     *
     * <p>🔴 摘掉 {@code null} 与空集合再发 SQL：{@code IN ()} 是语法错误，
     * 而 {@code report_id} 可空的那几张表（见 {@code QlzgProvenanceDO}）
     * 一定会给出含 {@code null} 的集合
     */
    private Map<Long, QlzgReportDO> reportsByIds(Set<Long> reportIds) {
        Set<Long> wanted = reportIds.stream().filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (wanted.isEmpty()) {
            // 🔴 HashMap 不是 Map.of()：两个调用点（版本行 / 溯源行）都是拿
            //    【未过滤的原始 report_id】回查的，而 report_id 由脚本 15 放开为可空。
            //    不可变空 Map 的 get(null) 抛 NPE（ImmutableCollections.MapN 头一句就是
            //    Objects.requireNonNull），HashMap 答 null —— 而下一句正是
            //    「report == null 就跳过，这种溯源行不属于任何档案」。
            //    ⚠️ 触发条件是【数据相关】的：待删文件命中的溯源行里只要有一行
            //    绑着报告，wanted 就非空、走下面那条 toMap（HashMap）、get(null) 安静答 null。
            //    全是 I3 阶段那种 report_id IS NULL 的行时才炸，炸在【删除文件】的入口上：
            //    用户看到 500「系统异常」，而真相是「这些文件谁也没锁，可以删」。
            //    同一个方法两条分支可变性不同就是埋雷，理由全文见
            //    QlzgSubjectServiceImpl#getSubjectMap（那一处已实测炸过）
            return new HashMap<>();
        }
        LambdaQueryWrapperX<QlzgReportDO> wrapper = new LambdaQueryWrapperX<QlzgReportDO>()
                .in(QlzgReportDO::getId, wanted);
        wrapper.select(QlzgReportDO::getId, QlzgReportDO::getReportNo,
                QlzgReportDO::getProjectId, QlzgReportDO::getStatus);
        return reportMapper.selectList(wrapper).stream()
                .collect(Collectors.toMap(QlzgReportDO::getId, Function.identity(), (a, b) -> a));
    }

    /**
     * 把这几个编号里<b>属于本次待删集合</b>的那些锁上
     *
     * <p>🔴 那个 {@code ids.contains} 不是多余的：查询是按「三列里<b>任一</b>列命中」把行捞回来的，
     * 于是一行报告可能只有 {@code word_file_id} 在本次待删集合里，
     * 而 {@code excel_file_id} 不在。不过滤的话返回值里会多出几个<b>用户没打算删</b>的编号，
     * 而 infra 那一侧是把整个 Map 拼进报错文案的 ——
     * 用户会读到一句「文件 200 在保留期内」，而他删的是 100。
     */
    private static void lockAll(Map<Long, String> locked, Set<Long> ids, String reason, Long... fileIds) {
        for (Long fileId : fileIds) {
            if (fileId != null && ids.contains(fileId)) {
                locked.putIfAbsent(fileId, reason);
            }
        }
    }

}
