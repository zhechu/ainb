package cn.enlev.ainb.module.qlzg.service.client;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.collection.CollectionUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.mybatis.core.type.EncryptTypeHandler;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.client.QlzgClientDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.client.QlzgClientMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgClientTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgExtFieldValidator;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.*;

/**
 * 委托方 Service 实现
 *
 * <h3>🔴 这个类里最贵的两件事：三态字段与判重</h3>
 * 两件都源于同一个事实 —— {@code id_card_no} 与 {@code contact_mobile}
 * 在库里是<b>列级加密</b>的，在响应体里是<b>脱敏</b>的。
 * 于是「编辑表单里那个框是空的」有两种完全不同的含义：本来就没有，或者有但不给你看。
 * 把这两种混成一种，就会得到「用户清空了输入框、点了保存、值又回来了」这种
 * <b>系统对着用户说谎</b>的行为（详见 {@link QlzgClientSaveReqVO} 的类注释）。
 *
 * <h3>🔴 判重是服务层做的，库里刻意没有唯一键</h3>
 * 理由见 {@link QlzgClientDO} 的类注释：唯一键撞上 {@code @TableLogic} 之后，
 * 「删掉再重建同名客户」会永远失败，而用户看到的「已存在」在界面上查不到那条。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgClientServiceImpl implements QlzgClientService {

    @Resource
    private QlzgClientMapper clientMapper;

    /**
     * 🔴 直接注入另一个聚合的 Mapper，不注入 {@code QlzgProjectService}
     *
     * <p>{@code QlzgProjectServiceImpl} 要注入本 Service（立项时校验委托方存在），
     * 本类再注入它就成环了。Spring 能靠三级缓存把 setter 注入的环解开，
     * 但构造器注入（{@code @Resource} 在字段上等效于 setter）遇到环时
     * 报的是 {@code BeanCurrentlyInCreationException}，
     * 而且<b>只在某些启动顺序下报</b> —— 换一台机器、换一个 profile 就可能起来。
     * Mapper 没有依赖，注进来不构成环。
     */
    @Resource
    private QlzgProjectMapper projectMapper;

    /**
     * 🔴 字段名与 Bean 名一致，理由见 {@code QlzgSubjectServiceImpl} 上那个同名字段的注释
     */
    @Resource
    private QlzgExtFieldValidator qlzgExtFieldValidator;

    /**
     * 脱敏占位符，{@link #validateSecretsNotMasked} 的判据。
     *
     * <p>🔴 与 {@code IdCardDesensitize#replacer()} / {@code MobileDesensitize#replacer()}
     * 的默认值同源。改那边就要改这里，否则这道守卫会<b>静默</b>失效 ——
     * 它只是查不到星号而已，不报错，掩码照样存得进去。
     */
    private static final String MASK_CHAR = "*";

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createClient(QlzgClientSaveReqVO reqVO) {
        validateClientType(reqVO.getClientType());
        validateSecretsNotMasked(reqVO);
        // 创建时 null 与 "" 是同一个意思（都没有），三态只在更新时才有意义
        String idCardNo = normalizePlain(reqVO.getIdCardNo());
        String contactMobile = normalizePlain(reqVO.getContactMobile());
        validateDuplicate(reqVO.getClientName(), idCardNo, reqVO.getUnifiedSocialCreditCode(), null);

        QlzgClientDO client = BeanUtils.toBean(reqVO, QlzgClientDO.class);
        // 🔴 显式抹掉 id：VO 上有 id 字段（更新用），BeanUtils 会连它一起拷过来。
        //    带着 id 插入的话 MP 会用这个 id 而不是自增值 ——
        //    前端传一个已存在的 id 就能把别人的委托方整行覆盖掉，
        //    而这条路径是 POST /create，权限串只有 qlzg:client:create
        client.setId(null);
        client.setIdCardNo(idCardNo);
        client.setContactMobile(contactMobile);
        client.setIsReportUser(Boolean.TRUE.equals(reqVO.getIsReportUser()));
        // 🔴 BeanUtils 复制不过去（VO 叫 ext、DO 叫 extJson），必须显式赋值。
        //    归一化在 insert 之前：扩展字段不合法就该整个请求失败，
        //    而不是先落一行委托方再回滚（auto_increment 会白跳一号）
        client.setExtJson(qlzgExtFieldValidator.normalize(
                QlzgEntityTypeEnum.CLIENT.getType(), reqVO.getExt(), null));
        clientMapper.insert(client);
        return client.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateClient(QlzgClientSaveReqVO reqVO) {
        QlzgClientDO existing = validateClientExists(reqVO.getId());
        validateClientType(reqVO.getClientType());
        validateSecretsNotMasked(reqVO);

        // 三态解析：null → 取库里现值（不改）；"" → null（清空）；非空 → 覆盖
        String finalIdCardNo = resolveSecret(reqVO.getIdCardNo(), existing.getIdCardNo());
        String finalContactMobile = resolveSecret(reqVO.getContactMobile(), existing.getContactMobile());
        validateDuplicate(reqVO.getClientName(), finalIdCardNo,
                reqVO.getUnifiedSocialCreditCode(), reqVO.getId());

        QlzgClientDO updateObj = BeanUtils.toBean(reqVO, QlzgClientDO.class);
        updateObj.setIdCardNo(normalizePlain(reqVO.getIdCardNo()));
        updateObj.setContactMobile(normalizePlain(reqVO.getContactMobile()));
        // 🔴 ext 不需要上面那套「再走一条 wrapper set(null)」的把戏：
        //    清空扩展字段的形状是【空 Map】而不是 null，而空 Map 本身非 null，
        //    所以它能进 updateById 的 SET 清单、能被 JacksonTypeHandler 写成 '{}'。
        //    两个个人信息列之所以要额外一条语句，是因为它们的「清空」是 SQL NULL，
        //    而 NOT_NULL 字段策略压根不把 null 放进 SET 清单
        if (reqVO.getExt() != null) {
            // 🔴 第三个参数是库里现值：停用的字段不在表单里渲染、前端交不上来，
            //    不带过去就会被这次整列覆盖删掉（详见 QlzgExtFieldValidator#carryOverReadOnly）
            updateObj.setExtJson(qlzgExtFieldValidator.normalize(
                    QlzgEntityTypeEnum.CLIENT.getType(), reqVO.getExt(), existing.getExtJson()));
        }
        clientMapper.updateById(updateObj);

        // 🔴 清空必须再走一条 wrapper 的 set(null)，updateById 写不出 SQL NULL：
        //    MP 的默认字段策略是 NOT_NULL，实体上为 null 的字段根本不出现在 UPDATE 的列清单里
        //    （这正是「不改」的实现方式），而 "" 会被 EncryptTypeHandler 加密成
        //    「空字符串的密文」—— 一段非 NULL 的乱码。于是「清空」既不能靠 null 也不能靠 ""。
        //    两条语句在同一个事务里，不存在中间态。
        LambdaUpdateWrapper<QlzgClientDO> clearWrapper = new LambdaUpdateWrapper<>();
        boolean needClear = false;
        if (isClear(reqVO.getIdCardNo())) {
            // ⚠️ 这里刻意不给 set 带 typeHandler 映射：值为 null 时
            //    BaseTypeHandler.setParameter 会要求显式 jdbcType，否则抛 TypeException。
            //    不带映射走的是 MyBatis 的默认 null 绑定，与 DeptServiceImpl 清 leaderUserId 同一条路
            clearWrapper.set(QlzgClientDO::getIdCardNo, null);
            needClear = true;
        }
        if (isClear(reqVO.getContactMobile())) {
            clearWrapper.set(QlzgClientDO::getContactMobile, null);
            needClear = true;
        }
        if (needClear) {
            clearWrapper.eq(QlzgClientDO::getId, reqVO.getId());
            clientMapper.update(null, clearWrapper);
        }
    }

    @Override
    public void deleteClient(Long id) {
        QlzgClientDO client = validateClientExists(id);
        Long projectCount = projectMapper.selectCountByClientId(id);
        if (projectCount != null && projectCount > 0) {
            throw exception(CLIENT_HAS_PROJECT, client.getClientName(), projectCount);
        }
        clientMapper.deleteById(id);
    }

    @Override
    public QlzgClientDO getClient(Long id) {
        return clientMapper.selectById(id);
    }

    @Override
    public QlzgClientDO validateClientExists(Long id) {
        QlzgClientDO client = clientMapper.selectById(id);
        if (client == null) {
            throw exception(CLIENT_NOT_EXISTS);
        }
        return client;
    }

    @Override
    public Map<Long, QlzgClientDO> getClientMap(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            // 🔴 HashMap 不是 Map.of()：不可变空 Map 的 get(null) 抛 NPE。
            //    理由全文见 QlzgSubjectServiceImpl#getSubjectMap
            return new HashMap<>();
        }
        return CollectionUtils.convertMap(clientMapper.selectList(QlzgClientDO::getId, ids),
                QlzgClientDO::getId);
    }

    @Override
    public PageResult<QlzgClientDO> getClientPage(QlzgClientPageReqVO reqVO) {
        return clientMapper.selectPage(reqVO);
    }

    // ==================== 校验 ====================

    /**
     * 🔴 判重的口径是「同名 <b>且</b> 同证件号」，而不是「同名」
     *
     * <p>错误码 {@code CLIENT_NAME_DUPLICATE} 的文案写的就是「同名同证件号的委托方已存在」。
     * 只按名字判会拦掉合法数据：中国叫「张伟」的人有几十万个，
     * 一家评估机构同时服务两个张伟完全正常。
     *
     * <p>🔴 两个证件号都没有时<b>不判重</b>，直接放过。
     * 这不是偷懒：此时系统对「是不是同一个主体」没有任何依据，
     * 拦下来的话用户连绕过的办法都没有（他手上真的还没拿到证件号）。
     * 重复的委托方是可恢复的（合并主数据），而被拦住的录入是不可恢复的（用户放弃录入）。
     *
     * <p>⚠️ 判重<b>不加锁</b>：委托方没有可锁的父行，而并发建出两条同名记录的代价
     * 只是主数据里多一行，合并即可。为它引一把分布式锁不值当。
     */
    private void validateDuplicate(String clientName, String idCardNoPlain, String uscc, Long excludeId) {
        String encryptedIdCardNo = idCardNoPlain == null ? null : EncryptTypeHandler.encrypt(idCardNoPlain);
        String usccValue = normalizePlain(uscc);
        if (encryptedIdCardNo == null && usccValue == null) {
            return;
        }
        Long count = clientMapper.selectDuplicateCount(clientName, encryptedIdCardNo, usccValue, excludeId);
        if (count != null && count > 0) {
            throw exception(CLIENT_NAME_DUPLICATE);
        }
    }

    private void validateClientType(String clientType) {
        if (QlzgClientTypeEnum.of(clientType) == null) {
            throw invalidParamException("委托方类型（{}）不认识，可选值：PERSON 个人 / ENTERPRISE 企业"
                    + " / GOVERNMENT 政府 / COURT 法院", clientType);
        }
    }

    /**
     * 🔴 拦住「把脱敏值回填后又提交上来」这一支 —— 它会<b>不可恢复地</b>毁掉库里的真号码
     *
     * <p>{@link cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientRespVO}
     * 返回的身份证号与联系电话是<b>掩码</b>（{@code 330106**********34} /
     * {@code 138****8000}），而系统<b>没有任何接口能取到明文</b>。
     * 所以 Web 端 {@code ClientForm.vue} 只能把这两个输入框留空、用 placeholder 显示掩码，
     * 并在提交时把没碰过的键<b>整个摘掉</b>（三态约定，见 {@link QlzgClientSaveReqVO} 的类注释）。
     *
     * <p>但那是<b>前端</b>的自律，后端不能拿它当保证：脚本按 {@code /get} 的结果回写、
     * 移动端另写一份表单、或者哪天有人「顺手把详情值填进表单省得用户重输」，
     * 提交上来的都是掩码。而掩码是一段合法长度、非空白的字符串，
     * {@code @Size(max = 32)} 拦不住，{@code EncryptTypeHandler} 也照样加密存进去 ——
     * 全程 200、无异常、无日志，库里那一列就从真号码变成了一串星号，
     * 原来的密文<b>已经被覆盖，恢复不了</b>。等到要用身份证号做核验或判重时才会发现。
     *
     * <p>🔴 判据用「含 {@code *}」而不是完整格式校验。真身份证号是 18 位数字
     * （末位可能是 X），真手机号是 11 位数字，两者都不含星号，所以这个判据<b>不会误伤</b>。
     * 而完整校验（18 位 + 校验位、{@code 1[3-9]\d{9}}）会一并拒掉 15 位老身份证、
     * 境外证件与座机号 —— V5 没有定这个口径，而拦掉一次合法录入的代价
     * （用户录不进去、且不明白为什么）比放过一个格式怪的值高得多。
     * 真要收格式，先拿库里的存量跑一遍看会拒掉多少，再决定。
     */
    private void validateSecretsNotMasked(QlzgClientSaveReqVO reqVO) {
        rejectMaskedEcho(reqVO.getIdCardNo(), "身份证号");
        rejectMaskedEcho(reqVO.getContactMobile(), "联系电话");
    }

    /**
     * {@code null}（不修改）与空白串（清空）都要放过 —— 三态里这两支是合法的，
     * 只有「非空且含星号」才是掩码回填
     */
    private static void rejectMaskedEcho(String incoming, String label) {
        if (incoming != null && incoming.contains(MASK_CHAR)) {
            throw exception(CLIENT_SECRET_IS_MASKED, label);
        }
    }

    /**
     * 三态里的「清空」：入参是<b>非 null 的空白串</b>
     *
     * <p>🔴 用 {@code != null} 而不是 {@code StrUtil.isEmpty}：{@code null} 的语义是「不改」，
     * 这两个分支一旦混起来，「清空」就再也不可能表达出来。
     */
    private static boolean isClear(String incoming) {
        return incoming != null && incoming.trim().isEmpty();
    }

    /**
     * 归一化入参：{@code null} 与空白串都变成 {@code null}，其余去首尾空白
     *
     * <p>🔴 去空白不是洁癖，是判重的前提：{@code EncryptTypeHandler} 是确定性 AES，
     * 同一段文本永远得到同一段密文，但 {@code "110101..."} 与 {@code " 110101..."}
     * 是两段不同的文本，于是同一个人的身份证号从 Excel 粘进来时带了个空格，
     * 判重就查不到 —— 表现是「同一个人建了两条委托方」，而这正是判重要防的事。
     */
    private static String normalizePlain(String incoming) {
        if (incoming == null) {
            return null;
        }
        String trimmed = incoming.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 解析三态后的<b>最终值</b>（明文），供判重用
     *
     * @param incoming 请求里的值，三态
     * @param current  库里的现值。🔴 是<b>明文</b>：{@code selectById} 走
     *                 {@code EncryptTypeHandler} 的 {@code getNullableResult}，读出来已经解密过了
     */
    private static String resolveSecret(String incoming, String current) {
        if (incoming == null) {
            return current;
        }
        return normalizePlain(incoming);
    }

}
