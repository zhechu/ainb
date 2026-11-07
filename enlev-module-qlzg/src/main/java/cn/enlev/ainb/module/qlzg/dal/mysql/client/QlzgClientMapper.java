package cn.enlev.ainb.module.qlzg.dal.mysql.client;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientPageReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.client.QlzgClientDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 委托方 Mapper
 *
 * <h3>🔴 这里没有任何按 {@code idCardNo} / {@code contactMobile} 的模糊查询</h3>
 * 理由写在 {@link QlzgClientPageReqVO} 的类注释里，一句话：
 * {@code LambdaQueryWrapperX.like} 拼出来的参数<b>不过</b> {@code EncryptTypeHandler}，
 * 明文比密文永远不命中，而且<b>不报错</b>。
 *
 * <h3>🔴 {@link #selectDuplicateCount} 的证件号参数必须是<b>密文</b></h3>
 * 调用方（Service）先做 {@code EncryptTypeHandler.encrypt(明文)}。
 * 参数名带 {@code encrypted} 就是为了在调用点上把这件事说出来 ——
 * 一个叫 {@code idCardNo} 的参数，几乎必然会有人把明文传进来，
 * 然后「查重永远查不到重复」，而表现是「同名同证件号的客户建了两条」。
 *
 * <p>能这么做的前提是 AES/ECB 是<b>确定性</b>加密：同一明文 + 同一密钥 → 同一密文。
 * 🔴 这也意味着一旦轮换 {@code mybatis-plus.encryptor.password}，
 * 存量密文全部失效、这张表的等值查重会静默地查不到任何东西 —— 轮换必须连带数据迁移。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgClientMapper extends BaseMapperX<QlzgClientDO> {

    default PageResult<QlzgClientDO> selectPage(QlzgClientPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<QlzgClientDO>()
                .likeIfPresent(QlzgClientDO::getClientName, reqVO.getClientName())
                .eqIfPresent(QlzgClientDO::getClientType, reqVO.getClientType())
                // 🔴 这一列是明文存的（企业信息，非个人信息），所以可以等值查
                .eqIfPresent(QlzgClientDO::getUnifiedSocialCreditCode, reqVO.getUnifiedSocialCreditCode())
                .likeIfPresent(QlzgClientDO::getContactName, reqVO.getContactName())
                .eqIfPresent(QlzgClientDO::getIsReportUser, reqVO.getIsReportUser())
                .betweenIfPresent(QlzgClientDO::getCreateTime, reqVO.getCreateTime())
                .orderByDesc(QlzgClientDO::getId));
    }

    /**
     * 查重计数：同名同证件号有几条
     *
     * <p>🔴 返回<b>计数</b>而不是那条记录：这张表<b>没有唯一键</b>，重复行是可能真实存在的
     * （见下），{@code selectOne} 撞上两行会抛 {@code TooManyResultsException} ——
     * 而调用方要问的其实只是「有没有重复」，不需要那一条。
     *
     * <p>🔴 <b>不建唯一键</b>，判重放在服务层（{@code CLIENT_NAME_DUPLICATE}）：
     * 委托方是会被<b>合并 / 作废</b>的主数据，唯一键撞上 {@code @TableLogic} 之后，
     * 「删掉再重建同名客户」会永远失败，而报错信息（{@code Duplicate entry}）
     * 指向一行用户在界面上根本看不见的已删除记录。
     *
     * <p>⚠️ 代价是并发下可能建出两行重复。这里<b>不加锁</b>：没有可供 {@code FOR UPDATE}
     * 的父行，而重复的委托方是可恢复的（合并 / 作废），不值得为它引入一把跨请求的锁。
     *
     * @param clientName         委托方名称（明文，未加密列）
     * @param encryptedIdCardNo  身份证号的<b>密文</b>；个人类型时非空，企业类型传 null
     * @param uscc               统一社会信用代码；企业类型时非空，个人类型传 null
     * @param excludeId          修改时排除自己，新增时传 null
     */
    default Long selectDuplicateCount(String clientName, String encryptedIdCardNo,
                                      String uscc, Long excludeId) {
        return selectCount(new LambdaQueryWrapperX<QlzgClientDO>()
                .eq(QlzgClientDO::getClientName, clientName)
                // 🔴 两条都必须用带 condition 的 eq，不能用 eqIfPresent 之外的写法：
                //    个人客户查重要比 id_card_no、企业客户要比 uscc，
                //    若把 null 也拼进去，等值条件变成 `col = NULL`，永远不成立，
                //    于是查重静默失效 —— 而同名同证件号的客户就这么建了两条
                .eq(encryptedIdCardNo != null, QlzgClientDO::getIdCardNo, encryptedIdCardNo)
                .eq(uscc != null, QlzgClientDO::getUnifiedSocialCreditCode, uscc)
                .ne(excludeId != null, QlzgClientDO::getId, excludeId));
    }

}
