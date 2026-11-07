package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialParagraphRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgExtractStatusEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_NOT_EXISTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code GET /qlzg/material/paragraphs} 的下发形状 —— 溯源段落选择器的取数口
 *
 * <h3>🔴 这个端点存在的全部理由：<b>前端不许自己切段</b></h3>
 * 切分规则全平台只有一份实现（{@code QlzgTextParagraphs}），
 * 而段落序号会落进 {@code qlzg_provenance.locator}。
 * 前端另切一套的话，选择器上显示的「第 12 段」与落库的 {@code s12}
 * 会指向<b>不同的文字</b> —— 两个数都合法、都不报错，
 * 只有三年后翻档案的人会发现指错了位置。
 *
 * <h3>🔴 所以本文件钉住的是「下发的那一份就是要落库的那一份」</h3>
 * 三条性质，缺一不可：
 * <ol>
 *   <li><b>序号从 1 起</b>（{@code numberingStartsAtOne}）—— 与 locator 口径同一句话，
 *       档案里出现 {@code s0} 会让翻档案的人以为漏了一段；</li>
 *   <li><b>段内文字逐字下发</b>（{@code textIsNotReprocessed}）——
 *       {@code split} 已经定下了字面形状（逐行 trim、按换行拼接），
 *       这一层<b>再</b>折叠一次空白或换一次引号，就会让选择器上看到的
 *       与落库的那一份差一点，而差的那一点在质询现场叫「与原件不符」；</li>
 *   <li><b>没有正文时是空列表而不是 null</b>（{@code noTextIsAnEmptyListNotNull}）——
 *       前端少写一个判空分支的代价是白屏，而 {@code paragraphCount} 恒等于列表长度
 *       这句承诺也只有在非 null 时才成立。</li>
 * </ol>
 *
 * <h3>🔴 {@code extractTerminal} 是「空列表」这个结果的<b>唯一</b>处置依据</h3>
 * {@code false} = 还在抽（等一下再来），{@code true} = 这份资料真的没有可检索正文
 * （扫描件 / 太大被跳过 / 抽取失败）。两种在界面上必须给出<b>不同</b>的处置，
 * 否则评估师会对着一份还在抽的资料以为「这份用不了」，转而去挂另一份更差的依据
 */
@DisplayName("资料 - 分段正文（溯源段落选择器）")
class QlzgMaterialParagraphTest extends BaseMockitoUnitTest {

    private static final Long MATERIAL_ID = 4096L;

    @InjectMocks
    private QlzgMaterialServiceImpl service;

    @Mock
    private QlzgMaterialMapper materialMapper;

    private QlzgMaterialDO material(String extractStatus) {
        QlzgMaterialDO material = new QlzgMaterialDO();
        material.setId(MATERIAL_ID);
        material.setFileName("不动产权证.pdf");
        material.setExtractStatus(extractStatus);
        return material;
    }

    @Test
    @DisplayName("🔴 序号从 1 起，段内换行保留，段间空行不算一段")
    void numberingStartsAtOneAndTextIsNotReprocessed() {
        when(materialMapper.selectById(MATERIAL_ID))
                .thenReturn(material(QlzgExtractStatusEnum.SUCCESS.getStatus()));
        when(materialMapper.selectTextContentById(MATERIAL_ID))
                .thenReturn("权证号 0012345\n建筑面积 128.60 ㎡\n\n权利人：张三\n\n\n附记：住宅");

        QlzgMaterialParagraphRespVO respVO = service.getParagraphs(MATERIAL_ID);

        assertEquals(3, respVO.getParagraphCount());
        assertEquals(3, respVO.getParagraphs().size());
        assertEquals(1, respVO.getParagraphs().get(0).getNo());
        assertEquals(2, respVO.getParagraphs().get(1).getNo());
        assertEquals(3, respVO.getParagraphs().get(2).getNo());
        // 🔴 逐字：段内的换行原样在，连续空行没有多切出一段
        assertEquals("权证号 0012345\n建筑面积 128.60 ㎡", respVO.getParagraphs().get(0).getText());
        assertEquals("权利人：张三", respVO.getParagraphs().get(1).getText());
        assertEquals("附记：住宅", respVO.getParagraphs().get(2).getText());
        assertTrue(respVO.getExtractTerminal());
    }

    @Test
    @DisplayName("🔴 抽不出正文 → 空列表（不是 null）、总段数 0、extractTerminal=true")
    void noTextIsAnEmptyListNotNull() {
        QlzgMaterialDO scanned = material(QlzgExtractStatusEnum.SUCCESS.getStatus());
        scanned.setExtractError("这份是扫描件，抽不出文本层");
        when(materialMapper.selectById(MATERIAL_ID)).thenReturn(scanned);
        when(materialMapper.selectTextContentById(MATERIAL_ID)).thenReturn(null);

        QlzgMaterialParagraphRespVO respVO = service.getParagraphs(MATERIAL_ID);

        assertNotNull(respVO.getParagraphs(), "🔴 null 会让前端少写的那个判空分支变成白屏");
        assertTrue(respVO.getParagraphs().isEmpty());
        assertEquals(0, respVO.getParagraphCount());
        assertEquals("这份是扫描件，抽不出文本层", respVO.getExtractError());
        // 🔴 true = 真的没有正文，界面该说「这份资料定位不到某一段」
        //    而不是「等一下再来」—— 后者会让评估师反复刷新一个永远不会好的页面
        assertTrue(respVO.getExtractTerminal());
    }

    @Test
    @DisplayName("🔴 还在抽 → 同样是空列表，但 extractTerminal=false，界面要说「等一下再来」")
    void stillExtractingIsDistinguishableFromNoTextAtAll() {
        when(materialMapper.selectById(MATERIAL_ID))
                .thenReturn(material(QlzgExtractStatusEnum.PENDING.getStatus()));
        when(materialMapper.selectTextContentById(MATERIAL_ID)).thenReturn(null);

        QlzgMaterialParagraphRespVO respVO = service.getParagraphs(MATERIAL_ID);

        assertTrue(respVO.getParagraphs().isEmpty());
        // 🔴 与上一个用例的<b>唯一</b>差别就在这一列：空列表有两种成因，
        //    只下发列表的话它们在界面上长得一模一样
        assertFalse(respVO.getExtractTerminal());
    }

    @Test
    @DisplayName("资料不存在 → MATERIAL_NOT_EXISTS，不去读正文那一列")
    void unknownMaterialIsRejected() {
        when(materialMapper.selectById(MATERIAL_ID)).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getParagraphs(MATERIAL_ID));

        assertEquals(MATERIAL_NOT_EXISTS.getCode(), ex.getCode());
        // 🔴 text_content 在 DO 上标了 select = false，读它要单独一趟。
        //    资料都不存在还去读正文，就是白拖一次可能几 MB 的列
        verify(materialMapper, never()).selectTextContentById(anyLong());
    }
}
