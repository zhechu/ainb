package cn.enlev.ainb.module.qlzg.service.client;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.client.QlzgClientDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.client.QlzgClientMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgExtFieldValidator;
import cn.hutool.extra.spring.SpringUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CLIENT_SECRET_IS_MASKED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgClientServiceImpl} 的单元测试 —— 只盯「脱敏值被回填后又提交上来」这一支
 *
 * <h3>🔴 为什么单独给这一支写测试，而三态、判重那些更复杂的东西没有</h3>
 * 因为这一支的失败是<b>不可恢复</b>的，而且<b>不报错</b>。三态搞错了，用户当场就看到
 * 「清空了又回来」，会去报 bug；判重搞错了，界面上有一句「已存在」。
 * 而掩码存进去是一次成功的 200、一行正常的密文、界面上照样显示 {@code 330106**********34}
 * —— 与它被正确保存时<b>长得一模一样</b>。真号码要等到做核验或跨机构判重时才会被用到，
 * 那时候密文已经被覆盖，谁也拿不回来。
 *
 * <p>换句话说：其它分支坏了会被发现，这一支坏了不会。所以只有它值得在这里钉死。
 *
 * @author 走进新时代
 */
public class QlzgClientServiceImplTest extends BaseMockitoUnitTest {

    @InjectMocks
    private QlzgClientServiceImpl clientService;

    @Mock
    private QlzgClientMapper clientMapper;

    @Mock
    private QlzgProjectMapper projectMapper;

    /**
     * 🔴 字段名必须与被测类里的 {@code @Resource} 字段名一致，否则 {@code @InjectMocks}
     * 注不进去（本仓已经栽过一次：{@code QlzgResourceFieldNameGuardTest} 守的就是这件事）
     */
    @Mock
    private QlzgExtFieldValidator qlzgExtFieldValidator;

    /** 详情页返回的身份证号掩码，与 {@code IdCardDesensitize} 的默认形状一致 */
    private static final String MASKED_ID_CARD = "330106**********34";

    /** 详情页返回的手机号掩码，与 {@code MobileDesensitize} 的默认形状一致 */
    private static final String MASKED_MOBILE = "138****8000";

    private static final String PLAIN_ID_CARD = "330106199001011234";

    private static final String PLAIN_MOBILE = "13800138000";

    @Test
    @DisplayName("新建：身份证号是掩码 → 拒绝，且一行都不许落库")
    public void createRejectsMaskedIdCard() {
        // 准备参数
        QlzgClientSaveReqVO reqVO = buildReqVO();
        reqVO.setIdCardNo(MASKED_ID_CARD);

        // 调用 + 断言
        assertServiceException(() -> clientService.createClient(reqVO),
                CLIENT_SECRET_IS_MASKED, "身份证号");
        // 🔴 必须验到「没落库」：这一支的危险不在于报错，而在于它<b>本来不报错</b>。
        //    守卫要是哪天被挪到 insert 之后，异常照样抛，但脏数据已经进去了
        verifyNoInteractions(clientMapper, projectMapper);
    }

    @Test
    @DisplayName("新建：联系电话是掩码 → 拒绝")
    public void createRejectsMaskedMobile() {
        // 准备参数
        QlzgClientSaveReqVO reqVO = buildReqVO();
        reqVO.setContactMobile(MASKED_MOBILE);

        // 调用 + 断言
        assertServiceException(() -> clientService.createClient(reqVO),
                CLIENT_SECRET_IS_MASKED, "联系电话");
        verifyNoInteractions(clientMapper, projectMapper);
    }

    @Test
    @DisplayName("修改：身份证号是掩码 → 拒绝，库里的真值不许被覆盖")
    public void updateRejectsMaskedIdCard() {
        // 准备参数：库里有一条真号码的记录
        QlzgClientDO existing = new QlzgClientDO();
        existing.setId(1024L);
        existing.setClientName("杭州启凌资产评估有限公司");
        existing.setClientType("PERSON");
        existing.setIdCardNo(PLAIN_ID_CARD);
        existing.setContactMobile(PLAIN_MOBILE);
        when(clientMapper.selectById(1024L)).thenReturn(existing);

        QlzgClientSaveReqVO reqVO = buildReqVO();
        reqVO.setId(1024L);
        reqVO.setIdCardNo(MASKED_ID_CARD);

        // 调用 + 断言
        assertServiceException(() -> clientService.updateClient(reqVO),
                CLIENT_SECRET_IS_MASKED, "身份证号");
        // 🔴 只读了一次，一次写都不许有。这条才是这个测试的主要内容：
        //    危险不在于报错，而在于掩码<b>本来存得进去</b>，而原密文一被覆盖就恢复不了。
        //    守卫要是哪天被挪到 updateById 之后，异常照样抛、脏数据已经落库，
        //    只看异常的那版断言发现不了。
        //    ⚠️ 用 verifyNoMoreInteractions 而不是逐个 never()：MP 的 updateById 有
        //    (T) 与 (Collection) 两个重载，any() 会「引用不明确」编译不过
        verify(clientMapper).selectById(1024L);
        verifyNoMoreInteractions(clientMapper);
        verifyNoInteractions(projectMapper, qlzgExtFieldValidator);
    }

    /**
     * 🔴 三态里合法的两支（{@code null} = 不修改、{@code ""} = 清空）必须<b>照样放过</b>
     *
     * <p>这条与上面几条同等重要：守卫写得太宽（比如「不含数字就拒」）会把
     * 「用户清空了手机号」这一支一起拦掉，表现是「怎么都存不进去」，
     * 而那正是三态设计要解决的问题。
     */
    @Test
    @DisplayName("新建：null 与空串都是合法的三态值，不许被守卫拦掉")
    public void createAllowsNullAndBlankSecrets() {
        // 准备参数：证件号不传（null），手机号传空串（清空）
        QlzgClientSaveReqVO reqVO = buildReqVO();
        reqVO.setIdCardNo(null);
        reqVO.setContactMobile("   ");
        when(clientMapper.insert(any(QlzgClientDO.class))).thenReturn(1);

        // 调用：不抛异常就是这条测试的主要内容
        clientService.createClient(reqVO);

        // 断言：真的走到了 insert，且两个值都归一成了 null
        ArgumentCaptor<QlzgClientDO> captor = ArgumentCaptor.forClass(QlzgClientDO.class);
        verify(clientMapper).insert(captor.capture());
        QlzgClientDO saved = captor.getValue();
        assertNull(saved.getIdCardNo());
        assertNull(saved.getContactMobile(), "空白串要归一成 null，不能原样存三个空格");
        // 🔴 id 必须被显式抹掉：VO 上带着 id 走 BeanUtils 会拷过来，
        //    而 MP 会拿它当主键，等于「传一个已存在的 id 就能覆盖别人的整行」
        assertNull(saved.getId());
    }

    @Test
    @DisplayName("新建：真号码不许被误伤")
    public void createAllowsRealSecrets() {
        // 准备参数
        QlzgClientSaveReqVO reqVO = buildReqVO();
        reqVO.setIdCardNo("  " + PLAIN_ID_CARD + " "); // 从 Excel 粘进来常带空格
        reqVO.setContactMobile(PLAIN_MOBILE);
        when(clientMapper.insert(any(QlzgClientDO.class))).thenReturn(1);

        // 调用。🔴 必须套 withEncryptorPassword：这一支的证件号非空，
        //    validateDuplicate 会走 EncryptTypeHandler.encrypt，而那个 AES 是
        //    靠 SpringUtil.getProperty 取密钥的静态缓存，纯 Mockito 测试里没有 Spring 上下文
        withEncryptorPassword(() -> clientService.createClient(reqVO));

        // 断言：首尾空白被去掉（判重的前提：确定性 AES 下带空格就是另一段密文）
        ArgumentCaptor<QlzgClientDO> captor = ArgumentCaptor.forClass(QlzgClientDO.class);
        verify(clientMapper).insert(captor.capture());
        assertEquals(PLAIN_ID_CARD, captor.getValue().getIdCardNo());
        assertEquals(PLAIN_MOBILE, captor.getValue().getContactMobile());
    }

    /**
     * 给 {@code EncryptTypeHandler} 那个静态 AES 喂一个密钥，跑完即释放。
     * 形状与 {@code AiApiKeyEncryptTypeHandlerTest#withPassword} 一致。
     *
     * <p>⚠️ 那个 {@code aes} 是<b>静态缓存</b>：同一 fork 里若已有别的测试先把它填上，
     * 这里的桩就不会被读到（{@code getEncryptor()} 直接返回缓存）。
     * 两种情况都能跑通，所以不去动那个缓存 —— 反射改静态字段会污染同一 fork 里的其它测试。
     */
    private void withEncryptorPassword(Runnable action) {
        try (MockedStatic<SpringUtil> springUtil = Mockito.mockStatic(SpringUtil.class)) {
            springUtil.when(() -> SpringUtil.getProperty("mybatis-plus.encryptor.password"))
                    .thenReturn("0123456789abcdef");
            action.run();
        }
    }

    private QlzgClientSaveReqVO buildReqVO() {
        QlzgClientSaveReqVO reqVO = new QlzgClientSaveReqVO();
        reqVO.setClientName("杭州启凌资产评估有限公司");
        reqVO.setClientType("PERSON");
        // ⚠️ 统一社会信用代码刻意留 null：它非空的话 validateDuplicate 就会走
        //    EncryptTypeHandler.encrypt，于是每条测试都得套 withEncryptorPassword。
        //    留着 null，掩码那几条（守卫在判重之前就抛）与「null/空串」那条就完全不碰加密器，
        //    只有「真号码」那一条需要套 —— 那条的证件号非空，躲不开
        reqVO.setIdCardNo(PLAIN_ID_CARD);
        reqVO.setContactMobile(PLAIN_MOBILE);
        return reqVO;
    }

}
