package cn.enlev.ainb.module.qlzg.dal.mysql.report;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 报告字段 Mapper
 *
 * <h3>🔴🔴 两个写通道并存，混用会丢值 —— 这是本 Mapper 唯一需要记住的事</h3>
 * {@code QlzgReportFieldDO} 的四态值列（{@code value_str} / {@code value_num}
 * / {@code value_date} / {@code value_json}）与两个来源列
 * （{@code source_ref_id} / {@code provenance_id}）挂着
 * {@code FieldStrategy.ALWAYS}，所以：
 * <ul>
 * <li><b>改值</b>走 {@code updateById(entity)} —— 只有它能带上
 *     {@code JacksonTypeHandler}（{@code LambdaUpdateWrapper.set()} 会把一个 Map
 *     当普通参数绑进去，写进去的是 {@code toString}），
 *     也只有 ALWAYS 能把「换了一态」之后旧那一态清成 NULL；
 *     🔴 前提是 entity 由「读出整行 → 改 → 写回」得来，
 *     凭空 {@code new} 一个只设两列的 entity 会把值全清掉；</li>
 * <li><b>不碰值的写</b>（确认红标、改占位符名）走本 Mapper 里的
 *     {@code LambdaUpdateWrapper} 方法 —— wrapper 的 {@code set()}
 *     <b>不看</b> {@code updateStrategy}，所以它不会顺手清掉四态。</li>
 * </ul>
 * 🔴 反过来的两种错法都会静默丢数据：
 * 「确认红标」走 {@code updateById(new DO())} → 那个值没了，报告正文渲染成空白；
 * 「改值」走 wrapper → {@code value_json} 写进去一个 {@code {a=1}} 这样的字符串，
 * 而 MySQL 的 {@code json} 列会拒掉它（这一种<b>会</b>报错，是两种里较好的那种）。
 *
 * <h3>🔴 {@link #markConfirmed} 三列一起写，且会把 {@code is_marked} 一并落定</h3>
 * R16 判的是 {@code is_marked=1 AND is_confirmed=0}，
 * 而「确认」这个动作的<b>全部</b>证据是「谁在什么时候确认的」——
 * 少写 {@code confirmed_by} 的话，质询现场问「这段 AI 写的文字是谁放行的」，
 * 系统只能回答「有人确认过」。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgReportFieldMapper extends BaseMapperX<QlzgReportFieldDO> {

    /**
     * 一份报告的<b>全部</b>字段，按 {@code sort} 升序 —— 渲染的取值路径
     *
     * <p>🔴 一次取回全部，而不是按 {@code placeholder} 逐个查：
     * 一份报告有几百个字段，逐个查是几百次往返，
     * 而渲染器要的是一个 {@code Map<placeholder, value>}。
     *
     * <p>🔴 {@code sort} 的事实源是<b>模板 docx 里占位符出现的先后</b>，
     * 所以本方法的顺序就是正文里的顺序 ——
     * 复核清单也按它显示（评估师是顺着报告读的，
     * 清单按 {@code field_key} 字典序排的话，他在报告里找不到对应的那一项）。
     *
     * <p>🔴 次级排序键是 {@code id}：同一个 {@code placeholder} 在一份报告里
     * 可以出现多次（正文与表格里都有建筑面积），
     * 没有确定的次级键，两次打开作业台看到的顺序可能不同。
     */
    default List<QlzgReportFieldDO> selectListByReportId(Long reportId) {
        if (reportId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgReportFieldDO>()
                .eq(QlzgReportFieldDO::getReportId, reportId)
                .orderByAsc(QlzgReportFieldDO::getSort)
                .orderByAsc(QlzgReportFieldDO::getId));
    }

    /**
     * 一节里的字段，按 {@code sort} 升序
     *
     * <p>🔴 走 {@code idx_section (section_id, sort)}。
     * 🔴 报告作业台是<b>按节</b>展开的，所以这是页面上的主查询；
     * {@link #selectListByReportId} 是渲染与出稿期闸 B 用的。
     * 两个方法<b>刻意不合并</b>成一个带 {@code sectionId} 可空参数的：
     * 「不传就是全报告」这种约定，迟早有人在页面上传一个 {@code null}
     * 于是把几百行全捞回来分页显示。
     */
    default List<QlzgReportFieldDO> selectListBySectionId(Long sectionId) {
        if (sectionId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgReportFieldDO>()
                .eq(QlzgReportFieldDO::getSectionId, sectionId)
                .orderByAsc(QlzgReportFieldDO::getSort)
                .orderByAsc(QlzgReportFieldDO::getId));
    }

    /**
     * 🔴 R16 的判定：一份报告里「标红但未确认」有几条
     *
     * <p>🔴 走 {@code idx_mark_unconfirmed (is_marked, is_confirmed)}，
     * 那个索引就是为这一句建的。
     * {@code is_marked=1 AND is_confirmed=0} → R16 BLOCK，不许出稿。
     * 「标红但没确认」是 AI 内容进入法定报告的<b>唯一</b>通道，必须堵死。
     *
     * <p>🔴 返回<b>条数</b>而不是列表：闸 C 的报错信息要写
     * 「还有 3 处 AI 生成的内容未确认」，而清单由复核面板另查。
     * 一个 {@code COUNT} 与一次「捞回来再 {@code size()}」的差别，
     * 在一份几百字段的报告上是几百行的传输与反序列化。
     */
    default Long countMarkedUnconfirmed(Long reportId) {
        if (reportId == null) {
            return 0L;
        }
        return selectCount(new LambdaQueryWrapperX<QlzgReportFieldDO>()
                .eq(QlzgReportFieldDO::getReportId, reportId)
                .eq(QlzgReportFieldDO::getIsMarked, true)
                .eq(QlzgReportFieldDO::getIsConfirmed, false));
    }

    /**
     * 「标红但未确认」的<b>清单</b>，供复核面板逐条给评估师看
     *
     * <p>🔴 与 {@link #countMarkedUnconfirmed} 是同一个条件的两种投影，
     * 而两个方法<b>都要有</b>：只留清单的话，闸 C 每次都要把几百行捞回来数一遍；
     * 只留条数的话，评估师面对「还有 3 处」却<b>不知道是哪 3 处</b> ——
     * 而一句没有清单的报错，处置方式只能是「把整份报告翻一遍」。
     * 🔴 两边的 WHERE 必须逐字一致，改一边就要改另一边。
     */
    default List<QlzgReportFieldDO> selectMarkedUnconfirmedList(Long reportId) {
        if (reportId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgReportFieldDO>()
                .eq(QlzgReportFieldDO::getReportId, reportId)
                .eq(QlzgReportFieldDO::getIsMarked, true)
                .eq(QlzgReportFieldDO::getIsConfirmed, false)
                .orderByAsc(QlzgReportFieldDO::getSort)
                .orderByAsc(QlzgReportFieldDO::getId));
    }

    /**
     * 🔴 定稿那道<b>溯源覆盖率</b>闸的判定：一份报告里「有值、是数字、却没有任何溯源」有几格
     *
     * <p>🔴 判据是 {@code provenance_id IS NULL} ＋ {@code field_kind != TEXT}
     * （{@link QlzgReportFieldKindEnum#isNumeric()}：六个值里五个是数字，只有 TEXT 不是）。
     * 一句话：<b>报告上每一个数字都要答得出出处</b>，而一段文字答不出出处是
     * R15（法定章节齐不齐）/ R31（案例可不可追溯）/ R36（依据有没有）管的事，
     * 不是本闸管的 —— 两个判据混在一道闸里，报错就没法说清该去改哪一处。
     *
     * <p>🔴 与 {@code REPORT_VALUE_MISSING} 同一条纪律：<b>与机构的复核档位无关</b>。
     * 闸 C 是「机构的内控配置」，降到 {@code ADVISORY} 或 {@code OFF} 是机构的权力；
     * 而「一个数字有没有出处」不是内控口径，是《资产评估法》第 29 条的档案要求 ——
     * 让机构自己配掉它，等于让机构自己决定要不要留档案。
     *
     * <p>🔴 返回<b>条数</b>，清单由 {@link #selectUntracedNumericList} 另查，
     * 理由与 {@link #countMarkedUnconfirmed} / {@link #selectMarkedUnconfirmedList}
     * 那一对逐字相同。
     *
     * <p>🔴 WHERE 里<b>刻意没有</b>「这一格有值」那半句，因为它走到这里时恒真：
     * 一道数值格要么没占位符（被 {@code REPORT_PLACEHOLDER_REMAINING} 的反向差集拦下），
     * 要么有占位符而没值（渲染出来印着【缺值】，被 {@code REPORT_VALUE_MISSING} 拦下），
     * 两道都在本闸<b>之前</b>，而 {@code compose_stale} 又保证那三个数是这一次成文量的。
     * 真把「有值」写进来的话得在四个值列上做 OR，
     * 而两个投影的 WHERE 要逐字一致 —— 多一个四列 OR 就多一处改一边忘一边的机会。
     */
    default Long countUntracedNumeric(Long reportId) {
        if (reportId == null) {
            return 0L;
        }
        return selectCount(new LambdaQueryWrapperX<QlzgReportFieldDO>()
                .eq(QlzgReportFieldDO::getReportId, reportId)
                .isNull(QlzgReportFieldDO::getProvenanceId)
                .ne(QlzgReportFieldDO::getFieldKind, QlzgReportFieldKindEnum.TEXT.getKind()));
    }

    /**
     * 「没有溯源的数值字段」的<b>清单</b>，供定稿那道闸把字段键写进报错
     *
     * <p>🔴 与 {@link #countUntracedNumeric} 是同一个条件的两种投影，
     * <b>两边的 WHERE 必须逐字一致</b>，改一边就要改另一边 ——
     * 不一致的后果是「报错说有 3 格，而列出来的只有 2 个字段键」，
     * 评估师会去找那第 3 格，找不到，于是认为平台在胡说
     *
     * <p>🔴 只取 {@code field_key} 与 {@code sort} 两列够用的形状（整行取回也行，
     * 这里走的是「一份报告几十格」的量级，不是几百格），按阅读顺序排 ——
     * 报错里字段键的出现顺序与报告正文一致，评估师才能顺着找
     */
    default List<QlzgReportFieldDO> selectUntracedNumericList(Long reportId) {
        if (reportId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgReportFieldDO>()
                .eq(QlzgReportFieldDO::getReportId, reportId)
                .isNull(QlzgReportFieldDO::getProvenanceId)
                .ne(QlzgReportFieldDO::getFieldKind, QlzgReportFieldKindEnum.TEXT.getKind())
                .orderByAsc(QlzgReportFieldDO::getSort)
                .orderByAsc(QlzgReportFieldDO::getId));
    }

    /**
     * 一份报告里用到的全部占位符名 —— 出稿期闸 B 的左项
     *
     * <p>🔴 闸 B 在这一层的判据是「模板里的 {@code {{x}}} 集合
     * 与本方法返回的集合是否相等」，差集两个方向都要报：
     * <ul>
     * <li>模板有、字段没有 → 渲染出来会印着 {@code {{x}}}；</li>
     * <li>字段有、模板没有 → 评估师填了一个值，而它<b>不会</b>出现在报告里
     *     （这一种更隐蔽：他会以为报告上有，而客户看到的没有）。</li>
     * </ul>
     * 两个方向的差集之和写进 {@code qlzg_report.placeholder_remaining}，
     * {@code > 0} 则 {@code REPORT_PLACEHOLDER_REMAINING} 阻断出稿。
     *
     * <p>🔴 只 {@code select} 一列，理由与
     * {@code QlzgProvenanceMapper#selectIdsBySource} 相同。
     * 🔴 {@code placeholder} 可空（不属于任何占位符的字段，比如只进
     * {@code ext_json} 的机构自定义属性），所以这里<b>过滤掉 null 与空串</b> ——
     * 不过滤的话差集里会多出一个 {@code null}，
     * 而「模板里有个占位符叫 null」这句报错会把排查方向带跑。
     */
    default List<String> selectPlaceholdersByReportId(Long reportId) {
        if (reportId == null) {
            return Collections.emptyList();
        }
        // 🔴 isNotNull / ne / orderByAsc / select 都【没有】被 LambdaQueryWrapperX 重写，
        //    返回的是父类型 LambdaQueryWrapper，链式赋值会在声明处编译不过 ——
        //    一律写成独立语句（与 QlzgCaseMapper 同一条纪律）
        LambdaQueryWrapperX<QlzgReportFieldDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(QlzgReportFieldDO::getReportId, reportId);
        wrapper.isNotNull(QlzgReportFieldDO::getPlaceholder);
        wrapper.ne(QlzgReportFieldDO::getPlaceholder, "");
        wrapper.orderByAsc(QlzgReportFieldDO::getSort);
        wrapper.select(QlzgReportFieldDO::getPlaceholder);
        return selectList(wrapper).stream()
                .map(QlzgReportFieldDO::getPlaceholder)
                .toList();
    }

    /**
     * 🔴 确认一个红标：{@code is_confirmed} / {@code confirmed_by} / {@code confirmed_at} 一起写
     *
     * <p>🔴 走 wrapper 而不是 {@code updateById}，理由见类注释 ——
     * 本方法<b>不碰值</b>，而 {@code updateById} 会顺手把四态值清成 NULL。
     *
     * <p>🔴 {@code WHERE is_marked = 1} 是刻意加的：确认一个<b>没有</b>标红的字段
     * 是一次误操作（前端把一个不该显示确认按钮的字段显示出来了），
     * 而它写下去的后果是 {@code is_confirmed=1 AND is_marked=0} ——
     * 一个「确认过但没什么要确认」的行。这一行<b>不报错</b>，
     * 但它在 I26 统计「评估师到底认真看了多少红标」时是一个假分子。
     *
     * @return 实际改动行数。🔴 返回 0 有两种可能（字段不存在 / 没有标红），
     *         调用方要<b>先</b> {@code selectById} 判存在，再据本方法的返回值
     *         落 {@code REPORT_FIELD_NOT_EXISTS}；顺序反了会把「没标红」报成「不存在」。
     */
    default int markConfirmed(Long fieldId, Long confirmedBy, LocalDateTime confirmedAt) {
        if (fieldId == null || confirmedBy == null || confirmedAt == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportFieldDO>()
                .set(QlzgReportFieldDO::getIsConfirmed, true)
                .set(QlzgReportFieldDO::getConfirmedBy, confirmedBy)
                .set(QlzgReportFieldDO::getConfirmedAt, confirmedAt)
                .eq(QlzgReportFieldDO::getId, fieldId)
                .eq(QlzgReportFieldDO::getIsMarked, true));
    }

    /**
     * 改一个字段的名字与占位符 —— 只给「字段清单与模板对不上」时用
     *
     * <p>🔴 {@code fieldKey} 与 {@code placeholder} <b>一起</b>改，
     * 因为它们要么一起对（模板作者用中文名 + {@code field_mapping} 映射），
     * 要么一起错。分成两个方法的话，中间态是
     * 「{@code field_key} 已经改成 schema 里存在的键，
     * 而 {@code placeholder} 还是模板里那个不存在的名字」——
     * 那个状态下闸 B 的反向检查过了、正向检查没过，
     * 而两次检查的报错文案完全不同，评估师会以为是两个毛病。
     *
     * <p>🔴 本方法<b>不</b>改值，所以走 wrapper（见类注释）。
     */
    default int updateKeyAndPlaceholder(Long fieldId, String fieldKey, String placeholder) {
        if (fieldId == null || fieldKey == null || fieldKey.isBlank()) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgReportFieldDO>()
                .set(QlzgReportFieldDO::getFieldKey, fieldKey)
                .set(QlzgReportFieldDO::getPlaceholder, placeholder)
                .eq(QlzgReportFieldDO::getId, fieldId));
    }

    /**
     * 一节里有几个字段，供章节树实例化的对账用
     *
     * <p>🔴 品类 schema 声明了 {@code field_keys}，实例化时按它建行；
     * 建完之后用本方法数一遍，对不上就是<b>插入丢行了</b>
     * （批量插入在某一行上失败而没有回滚整个事务）。
     * 丢行的表现是「报告上少一项，而模板里那个占位符原样印着」——
     * 出稿期闸 B 会拦，但那已经是评估师点了「出稿」之后，
     * 而在实例化那一刻对账，报错能直接指着品类 schema。
     */
    default Long selectCountBySectionId(Long sectionId) {
        if (sectionId == null) {
            return 0L;
        }
        return selectCount(QlzgReportFieldDO::getSectionId, sectionId);
    }

}
