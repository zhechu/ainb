package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgOrgReviewConfigRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgProjectReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReportReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants;

/**
 * 复核档位的<b>变更</b>入口 —— 三级配置（§11.9.2）的写路径
 *
 * <h3>🔴🔴 本 Service 是三级配置的<b>唯一</b>写路径</h3>
 * {@code qlzg_org_review_config.review_mode}、{@code qlzg_project.review_mode}、
 * {@code qlzg_report.review_mode} 这三列只能由本 Service 改。
 * 理由不是洁癖：每一次变更都要<b>同时</b>做四件事，缺任何一件都会留下一个
 * 查不出来的矛盾状态 ——
 * <ol>
 * <li>撤销上一行留痕（回填 {@code effective_to} / {@code revoked_by} / {@code revoked_at}）；</li>
 * <li>插入一行新留痕（{@code reason} 原文 + {@code ack_text} 逐字快照）；</li>
 * <li>改配置列本身（CAS，防并发覆盖）；</li>
 * <li>报告级还要重算 {@code review_mode_effective} / {@code gate_c_bypassed} /
 *     {@code review_waiver_id} 三列。</li>
 * </ol>
 * 🔴 所以<b>不要</b>在 {@code QlzgProjectServiceImpl#updateProject} 或
 * 报告的任何更新入口里顺手改这三列：那条路上没有留痕，
 * 而「机构关闭了机器复核却没有记录」正是我方<b>唯一</b>抗辩基础的缺失
 * （{@code QlzgReviewWaiverDO} 类注释第四条）。
 * 项目 / 报告的保存 VO 里<b>压根不该出现</b> {@code reviewMode} 字段，
 * 出现了就应当被评审当成缺陷退回。
 *
 * <h3>🔴 权限点是 {@code qlzg:review:config}，三级<b>共用</b>，且刻意不给租户管理员</h3>
 * §11.9.2.6 第 1 条把入口放在「系统管理 → 机构内控配置」，
 * 走到管理界面才能改，这个「路程」本身就是防护。
 * 而「只有技术负责人能改」这件事由<b>授权</b>实现（那个权限点只授给技术负责人角色），
 * <b>不由代码里的一个 {@code if} 实现</b>：
 * 代码判 {@code qlzg_org_appraiser.review_level = 3} 的话，
 * 「谁是技术负责人」就在系统里有了两个定义，而它们会漂开 ——
 * 授权树上勾了、代码里判不过，表现是「我明明有权限却改不了」，
 * 而排查会一路跑到人员配置上去。
 * 🔴 所以本 Service <b>不</b>查 {@code qlzg_org_appraiser}。
 *
 * <h3>🔴 三个变更方法<b>都不带</b> {@code @Transactional}</h3>
 * 事务由实现类里的 {@code TransactionTemplate} 开，且<b>只包住上面那四步</b>。
 * {@link QlzgReviewWaiverService#assertProcedurallyCompleteAndTrace} 必须在事务
 * <b>之外</b>先跑完 —— 它写的那一行「程序性拒绝」要活得比随后抛出的异常久，
 * 挂在方法上的 {@code @Transactional} 会把它一起回滚掉，
 * 而「有人试图关掉复核」这条记录消失时<b>不报错</b>。
 * 🔴 所以别为了「看起来更整齐」把 {@code @Transactional} 加到这三个方法上。
 *
 * @author 走进新时代
 */
public interface QlzgReviewModeService {

    /**
     * 读机构级配置页要的全部数据 —— 一次读完，几个值是<b>同一时刻</b>的快照
     *
     * <p>🔴 不把「已在编制的 N 份报告」拆成第二个端点：
     * 前端要在用户点「确认」之前把它显示在弹层里（§11.9.2.6 第 7 条），
     * 分两次请求的话，弹层上的 N 与当前档位来自两个时刻，
     * 两处对不上时用户会认为界面在胡说
     *
     * <p>⚠️ 返回的 VO 里 {@code updatedByNickname} <b>是空的</b>，
     * 由 Controller 用 {@code AdminUserApi} 补：昵称是展示用的、会随人员表漂移，
     * 而 {@code updated_by} 那一列是事实。与本模块其他 Controller 同一条分工
     *
     * @return 配置页数据；本机构从没配过时 {@code configured = false} 且
     *         {@code reviewMode} 是平台默认值 ADVISORY
     */
    QlzgOrgReviewConfigRespVO getOrgConfig();

    /**
     * 改<b>机构级</b>档位（三级配置的第 ① 级）
     *
     * <p>🔴 只对<b>之后新建</b>的报告生效（{@code QlzgWaiveScopeEnum#prospectiveOnly()}）。
     * 已在编制的报告档位是冻结的，界面弹层必须把这件事说出来，
     * 否则用户会以为「关掉就能让我手上这份过」
     *
     * <p>⚠️ {@link QlzgReviewModeSaveReqVO#INHERIT} 在这一级<b>没有意义</b>
     * （{@code review_mode} 是 {@code NOT NULL}，机构级没有上一级可继承），
     * 传它的后果与传任何一个错字相同：
     * {@code QlzgReviewModeEnum#of} 按「配置坏了」回落 ENFORCE。
     * 🔴 本方法<b>刻意不</b>为它单独报一个错：那会在代码里造出
     * 「哪些取值算错字」的第二份定义，而 {@code of()} 已经是唯一权威
     *
     * @return 新写下那行留痕的 {@code id}
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@link ErrorCodeConstants#REVIEW_MODE_UNCHANGED} /
     *         {@link ErrorCodeConstants#REVIEW_WAIVER_REASON_REQUIRED} /
     *         {@link ErrorCodeConstants#REVIEW_WAIVER_ACK_REQUIRED} /
     *         {@link ErrorCodeConstants#REVIEW_MODE_CONFIG_CONCURRENT}
     */
    Long changeOrgMode(QlzgReviewModeSaveReqVO reqVO);

    /**
     * 改<b>项目级</b>档位（三级配置的第 ② 级）
     *
     * <p>🔴 传 {@link QlzgReviewModeSaveReqVO#INHERIT} = 清空本级配置、回到继承机构级。
     * 那<b>不是</b>一次无事发生：机构是 OFF、本项目原来钉着 ENFORCE 的话，
     * 清空之后本项目就跟着变成 OFF —— 一次<b>实际的</b>控制放松，所以要留痕
     *
     * <p>🔴 承办评估师本人不得变更（{@code REVIEW_MODE_CHANGE_BY_APPRAISER}，
     * §11.9.2.7 第 3 条）。判据是 {@code qlzg_project.appraiser_user_ids}
     * 里含不含操作人
     *
     * @return 新写下那行留痕的 {@code id}
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         另加 {@link ErrorCodeConstants#REVIEW_MODE_CHANGE_BY_APPRAISER}
     */
    Long changeProjectMode(QlzgProjectReviewModeSaveReqVO reqVO);

    /**
     * 改<b>报告级</b>档位（三级配置的第 ③ 级）—— 🔴 三级里<b>唯一</b>会重算
     * {@code review_mode_effective} 的一级
     *
     * <p>🔴 两道额外的闸，另外两级都没有：只有 {@code DRAFT} 能改
     * （{@code REVIEW_MODE_REPORT_NOT_DRAFT}），且承办评估师本人不能改。
     * 报告级是「自己关自己那份」这条判据<b>最</b>要紧的一级 ——
     * 机构级与项目级的变更不追溯，赶稿的评估师关它们并不能让自己手上这份过闸，
     * 而报告级能
     *
     * <p>🔴 {@code from_mode} / {@code to_mode} 记的是<b>解析后的生效档位</b>，
     * 不是 {@code qlzg_report.review_mode} 这一列的前后值。
     * 于是「项目已经是 OFF、再把本报告钉成 OFF」会被判
     * {@code REVIEW_MODE_UNCHANGED}：解析结果没变，这一行就是噪音。
     * ⚠️ 而「钉住以求免疫于将来的项目级恢复」这个意图<b>不需要</b>表达 ——
     * 项目级变更本来就不追溯已存在的报告，钉与不钉对这一份没有任何差别
     *
     * @return 新写下那行留痕的 {@code id}，也就是回填进
     *         {@code qlzg_report.review_waiver_id} 的那个值
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         另加 {@link ErrorCodeConstants#REVIEW_MODE_REPORT_NOT_DRAFT}
     */
    Long changeReportMode(QlzgReportReviewModeSaveReqVO reqVO);

}
