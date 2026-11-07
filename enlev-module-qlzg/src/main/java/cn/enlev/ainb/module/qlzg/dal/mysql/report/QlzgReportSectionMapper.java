package cn.enlev.ainb.module.qlzg.dal.mysql.report;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collections;
import java.util.List;

/**
 * 报告章节实例 Mapper
 *
 * <h3>🔴 本表<b>不是</b>追加表，但可改的列只有三列</h3>
 * {@code qlzg_report_section} 与 {@code qlzg_provenance} /
 * {@code qlzg_template_version} / {@code qlzg_report_version} 不同：
 * 章节树建出来之后评估师还要在上面干活，所以它有 UPDATE。
 * 而 UPDATE 的范围刻意收窄成三列：
 * <ul>
 * <li>{@code content_mode} —— 这一节的内容来源会随着作业变（先 STATIC，插了话术变 MIXED）；</li>
 * <li>{@code render_status} —— 这一节的渲染状态；</li>
 * <li>{@code word_bookmark} —— 这一节在 Word 里的书签名。</li>
 * </ul>
 *
 * <p>🔴 但后两列在 MVP 里<b>一个调用方都没有</b>：{@link #updateRenderStatus} 与
 * {@link #updateWordBookmark} 至今<b>零调用</b>（2026-11-04 实测全仓 grep）。
 * 原因是 M0 的成文（I4-d）用 poi-tl <b>整份 docx 一次渲染</b>，
 * 「这一节渲染到哪儿了」在那条路径上不是一个有意义的状态；
 * 而书签名要等 M2 <b>章节级生成</b>（I9）按节定位 Word 里的位置时才有人需要。
 * <b>于是这两列在每一份报告的每一节上恒为 NULL —— 包括已定稿、已交付的那一份。</b>
 *
 * <p>⚠️ 读这两列的代码因此必须把 NULL 当成「<b>MVP 不维护这一列</b>」，
 * <b>不能</b>当成「这一节还没渲染过」：后者是一句假话，
 * 而它会以「一份明明有 Word 文件的报告，章节清单上每一节都写着未渲染」的形状出现在界面上。
 * 🔴 保留这两个方法而不删，是因为它们<b>各有各的下家</b>：
 * {@link #updateRenderStatus} 等 Word→PDF（I7，第二个渲染器进来时才需要抽出状态枚举），
 * {@link #updateWordBookmark} 等 M2 章节级生成（I9）——
 * 原先这里三处都写着 I7，而 I7 的验收项通篇是版式一致性与 PDF 计量，
 * 与「按节定位」无关；书签的下家在 I9 那一句「章节级生成（无全文重写口子）」上
 * （V5 §19.6 的 I7 / I9 两行）。
 * 而它们的注释里写明了「零调用」，就是为了让下一个人不要以为功能已经在了。
 *
 * 🔴 其余列（{@code report_id} / {@code parent_id} / {@code section_code}
 * / {@code clause_ref} / {@code schema_path} / {@code level} / {@code sort}）
 * <b>在实例化那一刻就定死</b>，它们是品类 {@code section_schema} 的投影。
 * 能改它们的后果是「一份报告的章节树与它声称遵循的准则脱钩」，
 * 而 G-04（准则有效性校验）查的是 {@code clause_ref}，
 * 改一列就让一条 BLOCK 规则静默失效。
 * 🔴 所以这里<b>不封装</b>通用的 {@code updateById} 业务变体：
 * {@code BaseMapperX} 从 MP 继承了它，编译期拦不住，拦住的是评审。
 *
 * <h3>🔴 {@link #selectListByReportId} 的扁平 {@code ORDER BY sort} <b>就是</b>文档顺序</h3>
 * 不需要递归走树。这不是巧合，而是品类 schema 的 {@code sort} 约定：
 * 主干用 10 的倍数（S01=10、S02=20、…、S07=70、S08=80），
 * 子节插在父节的<b>区间内</b>（S07-1=71、…、S07-5=75、S08-1=81）。
 * 脚本 06 第 337 行的原话是「sort 用 10 的倍数，给品类子节留插入位」。
 *
 * <p>🔴 所以实例化时必须<b>校验</b>这条约定：每个子节的 {@code sort} 要落在
 * 「父节的 sort」与「父节下一个兄弟的 sort」之间。
 * 不校验的话，一个机构自己写的品类 schema 里若出现
 * 「S07 的子节 sort = 85」，扁平排序会把这一节排到 S08 <b>之后</b>，
 * 于是渲染出来的报告里「市场比较法」跑到了「实地查勘」后面 ——
 * 而两处都不报错，报告看起来只是「顺序有点怪」。
 * 校验落在 {@code QlzgReportServiceImpl}（I4-a）。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgReportSectionMapper extends BaseMapperX<QlzgReportSectionDO> {

    /**
     * 一份报告的全部章节，按 {@code sort} 升序 —— 🔴 即文档顺序，见类注释
     *
     * <p>🔴 三个消费者共用这一个方法，口径必须一致：
     * <ol>
     * <li><b>渲染</b>（I4-d）—— 按它决定 poi-tl 填值的顺序；</li>
     * <li><b>复核清单</b>（I5）—— R20 的 {@code sections.S07A.textLen} 这类事实根
     *     按 {@code section_code} 取值，但清单<b>显示</b>要按文档顺序；</li>
     * <li><b>中断</b>（§11.18）—— 「停在<b>章节边界</b>」说的就是本方法返回的这一列的边界。</li>
     * </ol>
     *
     * <p>🔴 次级排序键是 {@code id}：同 {@code sort} 的两行（品类 schema 写重了）
     * 要有确定顺序，否则两次打开报告作业台看到的章节顺序可能不同，
     * 而「顺序变了」会被评估师理解成「我上次填的东西不见了」。
     */
    default List<QlzgReportSectionDO> selectListByReportId(Long reportId) {
        if (reportId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgReportSectionDO>()
                .eq(QlzgReportSectionDO::getReportId, reportId)
                .orderByAsc(QlzgReportSectionDO::getSort)
                .orderByAsc(QlzgReportSectionDO::getId));
    }

    /**
     * 按章节码取一行
     *
     * <p>🔴 同一份报告里 {@code section_code} <b>应当</b>唯一
     * （品类 schema 的 {@code code} 在一棵树里不重复），
     * 但库里<b>没有</b>唯一键 —— 所以本方法用 {@code selectFirstOne}
     * 而不是 {@code selectOne}：后者在命中多行时会抛
     * {@code TooManyResultsException}，而这个异常在报告详情页表现为「打不开」，
     * 排查方向会跑到「报告坏了」上去，实际是章节树被实例化了两遍。
     *
     * <p>🔴 {@code selectFirstOne} 按什么排？按 SQL 的自然顺序，也就是<b>不确定</b>。
     * 这是可接受的：命中多行本身是缺陷，本方法只是不让它升级成一次 500。
     * 真正的防线是实例化时的幂等（同一 {@code reportId} 已存在章节树就不再实例化）。
     */
    default QlzgReportSectionDO selectByReportIdAndSectionCode(Long reportId, String sectionCode) {
        if (reportId == null || sectionCode == null || sectionCode.isBlank()) {
            return null;
        }
        return selectFirstOne(QlzgReportSectionDO::getReportId, reportId,
                QlzgReportSectionDO::getSectionCode, sectionCode);
    }

    /**
     * 一份报告有几节，供实例化幂等判定用
     *
     * <p>🔴 用 {@code COUNT} 而不是把树捞回来数：一份报告十几到几十节，
     * 而判定只需要「是不是 0」。
     */
    default Long selectCountByReportId(Long reportId) {
        if (reportId == null) {
            return 0L;
        }
        return selectCount(QlzgReportSectionDO::getReportId, reportId);
    }

    /**
     * 改「这一节的内容来源」
     *
     * <p>🔴 取值见 {@code QlzgSectionContentModeEnum}。
     * 🔴 只允许从 {@code STATIC} 往 {@code MIXED} / {@code PHRASE} 走，
     * <b>不</b>允许退回 {@code STATIC}：退回去等于宣称「这一节一个字都不是话术或人写的」，
     * 而 I26 要靠 {@code MIXED} 的数量决定往话术库补什么。
     * 那条方向性校验在 Service，不在这里 —— 本方法只负责「改一列」。
     */
    default int updateContentMode(Long sectionId, String contentMode) {
        if (sectionId == null || contentMode == null || contentMode.isBlank()) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportSectionDO>()
                .set(QlzgReportSectionDO::getContentMode, contentMode)
                .eq(QlzgReportSectionDO::getId, sectionId));
    }

    /**
     * 改「这一节的渲染状态」
     *
     * <p>🔴 <b>零调用</b>，见类注释那一段：M0 整份渲染，这一列在 MVP 里恒为 NULL
     */
    default int updateRenderStatus(Long sectionId, String renderStatus) {
        if (sectionId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportSectionDO>()
                .set(QlzgReportSectionDO::getRenderStatus, renderStatus)
                .eq(QlzgReportSectionDO::getId, sectionId));
    }

    /**
     * 绑定 Word 书签名
     *
     * <p>🔴 <b>零调用</b>，见类注释那一段：书签名要等 M2 <b>章节级生成</b>（I9）
     * 按节定位 Word 里的位置时才有人需要。欠账记在 I9 名下，
     * 补它是一次<b>数据迁移</b>（要给已发布的模板版本重新解析并回填历史章节行），
     * 不是一次功能开发 —— 理由全文见 {@code QlzgReportSectionDO} 的类注释
     *
     * <p>🔴 与 {@link #updateRenderStatus} 分成两个方法而不是一个
     * {@code update(id, contentMode, renderStatus, bookmark)}：
     * 三列的写入时机<b>完全不同</b>（插话术时改一次 / 渲染状态随渲染变 / 书签名绑模板时一次），
     * 合成一个方法之后每次调用都要把另外两个参数传 {@code null}，
     * 而 MP 的默认字段策略是 NOT_NULL —— 传 {@code null} 的语义
     * 到底是「不改这列」还是「把这列清空」，在代码里看不出来。
     * 「把一列改成 NULL」在本仓<b>做不到</b>（理由见
     * {@code QlzgParamSnapshotService#changeFrozenValue} 的注释），
     * 而这里恰好也<b>不需要</b>。
     */
    default int updateWordBookmark(Long sectionId, String wordBookmark) {
        if (sectionId == null || wordBookmark == null || wordBookmark.isBlank()) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportSectionDO>()
                .set(QlzgReportSectionDO::getWordBookmark, wordBookmark)
                .eq(QlzgReportSectionDO::getId, sectionId));
    }

}
