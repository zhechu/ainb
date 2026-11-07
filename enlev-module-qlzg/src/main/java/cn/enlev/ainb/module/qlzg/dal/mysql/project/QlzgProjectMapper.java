package cn.enlev.ainb.module.qlzg.dal.mysql.project;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectPageReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 评估项目 Mapper
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgProjectMapper extends BaseMapperX<QlzgProjectDO> {

    default PageResult<QlzgProjectDO> selectPage(QlzgProjectPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<QlzgProjectDO>()
                .likeIfPresent(QlzgProjectDO::getProjectNo, reqVO.getProjectNo())
                .likeIfPresent(QlzgProjectDO::getProjectName, reqVO.getProjectName())
                .eqIfPresent(QlzgProjectDO::getClientId, reqVO.getClientId())
                .eqIfPresent(QlzgProjectDO::getCategoryCode, reqVO.getCategoryCode())
                .eqIfPresent(QlzgProjectDO::getStatus, reqVO.getStatus())
                .eqIfPresent(QlzgProjectDO::getPurpose, reqVO.getPurpose())
                .eqIfPresent(QlzgProjectDO::getValueType, reqVO.getValueType())
                .eqIfPresent(QlzgProjectDO::getIsStatutory, reqVO.getIsStatutory())
                .eqIfPresent(QlzgProjectDO::getOwnerUserId, reqVO.getOwnerUserId())
                .eqIfPresent(QlzgProjectDO::getOwnerDeptId, reqVO.getOwnerDeptId())
                .betweenIfPresent(QlzgProjectDO::getBaseDate, reqVO.getBaseDate())
                .betweenIfPresent(QlzgProjectDO::getCreateTime, reqVO.getCreateTime())
                .orderByDesc(QlzgProjectDO::getId));
    }

    /**
     * 按项目编号查（机构内唯一，{@code uk_tenant_project_no}）
     */
    default QlzgProjectDO selectByProjectNo(String projectNo) {
        return selectOne(QlzgProjectDO::getProjectNo, projectNo);
    }

    /**
     * 数一数这个委托方名下有几个项目，供删除委托方前的引用检查用
     *
     * <p>🔴 <b>含已作废（{@code VOIDED}）的项目</b>，所以这里刻意不加
     * {@code status != 'VOIDED'} 的条件；也<b>不含</b>逻辑删除的项目
     * （{@code @TableLogic} 自动加 {@code deleted = 0}，这里要的正是这个默认行为）。
     * 两种口径的取舍写在 {@code ErrorCodeConstants#CLIENT_HAS_PROJECT} 的注释里。
     *
     * <p>⚠️ 用 {@code COUNT} 而不是把项目列表捞回来数：一个委托方名下可能有几百个项目，
     * 而调用方只需要「有几个」这一个数字，把它显示在报错里。
     */
    default Long selectCountByClientId(Long clientId) {
        return selectCount(QlzgProjectDO::getClientId, clientId);
    }

    /**
     * 🔴 改<b>项目级</b>复核档位（{@code qlzg_project.review_mode}）
     *
     * <p>🔴 {@code reviewMode} 传 {@code null} = <b>清空本级配置、回到继承机构级</b>，
     * 这是一次合法且常见的动作（「这个项目不特殊了」），
     * 所以本方法<b>刻意不</b>用 {@code updateById}：MP 的默认策略会跳过 null 字段，
     * 于是「清空」永远做不到，而用户看到的是「我改回继承了，档位却还钉在 OFF」。
     *
     * <p>🔴 {@code WHERE review_mode = 旧值}（{@code expectedMode} 为 {@code null} 时
     * 是 {@code review_mode IS NULL}）是一次 CAS：返回 0 说明有人抢先改过了，
     * Service 报 {@code REVIEW_MODE_CONFIG_CONCURRENT} 让用户刷新。
     * 少了这半句的话，两个人同时改同一个项目的档位会各自成功一次，
     * 而 {@code qlzg_review_waiver} 里会留下<b>两行</b>都在生效期内的降级记录，
     * {@code QlzgReviewModeResolver} 挑哪一行取决于 {@code create_time} 的秒级顺序 ——
     * 于是「谁授权的」这个问题的答案会随时间漂移
     */
    default int casReviewMode(Long projectId, String expectedMode, String reviewMode) {
        if (projectId == null) {
            return 0;
        }
        LambdaUpdateWrapper<QlzgProjectDO> wrapper = new LambdaUpdateWrapper<>();
        wrapper.set(QlzgProjectDO::getReviewMode, reviewMode)
                .eq(QlzgProjectDO::getId, projectId);
        if (expectedMode == null) {
            wrapper.isNull(QlzgProjectDO::getReviewMode);
        } else {
            wrapper.eq(QlzgProjectDO::getReviewMode, expectedMode);
        }
        return update(null, wrapper);
    }

    /**
     * 本机构名下<b>非作废</b>的法定评估项目数 —— 供机构级档位变更判
     * 「要不要弹法定告知」用
     *
     * <p>🔴 口径是「有没有做过法定业务」，不是「手上正做着几个」，
     * 所以<b>含</b> {@code SIGNED} / {@code ARCHIVED}，只排 {@code VOIDED}。
     * 理由是机构级变更<b>只影响之后新建的报告</b>
     * （{@code QlzgWaiveScopeEnum#prospectiveOnly()}）：一个做过法定业务的机构，
     * 下一单法定业务随时会来，而那时它已经落在 OFF 档里了。
     * 只数「在办」的话，一个法定项目刚归档的机构就能不勾告知直接关掉复核 ——
     * 而 {@code ack_text} 是「撤掉 V4 代码硬锁」能够成立的<b>唯一前提</b>
     * （{@code QlzgReviewWaiverDO} 类注释第五条），少一行就等于我方少一份抗辩基础。
     * 🔴 所以这里刻意<b>往严的一侧倒</b>：多弹一次告知只是多一次点击，
     * 少弹一次的代价是档案里那一行永远补不回来。
     *
     * <p>⚠️ 返回 {@code 0} 不代表「这个机构永远不做法定业务」，
     * 只代表「到目前为止一个都没有」。它<b>不是</b>一道禁止性的判据，
     * 只是「要不要多一道告知」的开关。
     */
    default long countStatutoryActive() {
        LambdaQueryWrapperX<QlzgProjectDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(QlzgProjectDO::getIsStatutory, Boolean.TRUE);
        // 🔴 ne 没有被 LambdaQueryWrapperX 重写，链式赋值会退成父类型，所以写成独立语句
        wrapper.ne(QlzgProjectDO::getStatus, QlzgProjectStatusEnum.VOIDED.getStatus());
        Long count = selectCount(wrapper);
        return count == null ? 0L : count;
    }

}
