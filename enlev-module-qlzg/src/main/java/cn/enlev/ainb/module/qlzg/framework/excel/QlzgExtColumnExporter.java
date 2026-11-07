package cn.enlev.ainb.module.qlzg.framework.excel;

import cn.enlev.ainb.framework.common.pojo.PageParam;
import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.excel.core.util.ExcelUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgFieldDefService;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgFieldOptions;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgValueShapes;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 扩展字段的 Excel 动态列导出 —— §11.20.7 末段与 §11.20.9
 *
 * <h3>🔴 这个类存在的理由：导出是扩展字段【唯一的批量出口】</h3>
 * {@code ext_json} 不可索引，所以列表页<b>永远</b>不能按它筛选或排序（§11.20.4 铁律 2）。
 * 于是「详情页可见 + 导出到 Excel」是它仅剩的两条出口，而详情页一次只看一行。
 * 所长真正要的是「把全所项目导出来，在 Excel 里按『内部风险等级』筛」——
 * <b>一个只能在详情页看见的字段，对所长来说等于不存在</b>。
 * 这就是为什么导出必须在 I29 就有、不能推后到某个「以后再说」的迭代。
 *
 * <h3>🔴 为什么是动态列（{@code List<List<String>>} 表头）而不是注解式 VO</h3>
 * 注解式导出（{@code ExcelUtils.write(response, name, sheet, Class<T>, list)}）的列在
 * <b>编译期</b>就定死了，而扩展字段的列在<b>运行时</b>由 {@code qlzg_field_def} 决定，
 * 且<b>逐机构不同</b>：A 机构导出 12 列、B 机构 18 列（§11.20.9 最后一行）。
 * 一份带注解的 VO 表达不了这件事，所以四个宿主的导出都走
 * {@code ExcelUtils.write(response, filename, sheetName, head, data)} 那一支。
 *
 * <p>🔴 代价要认：动态列拿不到 {@code @ExcelProperty} 的格式化、下拉、列宽注解，
 * 也拿不到 {@code SelectSheetWriteHandler}（它要一个 {@code Class} 表头）。
 * 换来的是列集合能跟着字段定义走 —— 对「机构加字段不发版」这个目标，这笔交易是划算的。
 *
 * <h3>🔴 静态列由调用方声明，本类不认识任何宿主</h3>
 * 四个宿主（项目 / 标的 / 委托方 / 资料）的静态列各不相同，本类不硬编码任何一张表的字段。
 * 调用方传一个 {@link Column} 清单进来，本类只负责在其后<b>追加</b>扩展字段列。
 * 这样第五个宿主（{@code qlzg_report}，I4 才有）接进来时不用改这里一行。
 *
 * <h3>🔴 四个宿主<b>全都</b>要有导出，只做项目是不够的</h3>
 * {@code exportable} 是 {@code qlzg_field_def} 上的列，而字段定义<b>与宿主无关地</b>都能配它 ——
 * 机构管理员在「委托方」上勾了「可导出」，字段管理页会照收、列表页会照显示这个勾。
 * 若只有项目台账能导出，那一个勾就是<b>点了没反应</b>的：不报错、不提示、
 * 界面上还写着「可导出」。这类「配置项没有作用点」是本仓反复在治的失败形态
 * （对照 {@code rule_visible} 恒写 0、{@code deleteFieldDef} 一律抛错 —— 两者都是
 * 「要么让它生效，要么让它自己说清楚不生效」）。
 *
 * <h3>⚠️ 导出的权限点是 {@code :query}，不是新造的 {@code :export}</h3>
 * 理由不在这里、但记在这里以免下次被「补上」：{@code sys_resource} 的承载行由
 * {@code PermissionScanRunner} 按 {@code @PreAuthorize} 的权限串自动建，
 * 而它<b>手里没有菜单</b>，建出来的行 {@code menu_id = NULL}；
 * {@code GrantDecisionService#listAllowedMenuIdsInternal} 见到 {@code menu_id == null} 就跳过，
 * 于是这个权限点在授权树上<b>没有可勾的位置</b>，而它的 {@code default_effect} 是 DENY ——
 * 结果是非超管<b>静默失去</b>导出能力（超管看不出来，因为对超管直接放行）。
 * 等 I29-e 把「字段管理」与各台账的按钮菜单建齐，再把 {@code :export} 作为独立权限点加回来。
 *
 * @author 走进新时代
 */
@Component
public class QlzgExtColumnExporter {

    /**
     * 一次导出的行数上限，与 {@code UserController#MAX_EXPORT_ROWS} 同值
     *
     * <p>🔴 超限<b>不静默截断</b>：文件名里标「(前 N 条)」、响应头带
     * {@code X-Export-Truncated} / {@code X-Export-Max-Rows} / {@code X-Export-Total}。
     * 静默截断的话用户以为导全了，少掉的那部分他永远不会去找 ——
     * 「看起来成功了其实不完整」比直接报错危险得多。
     */
    public static final int MAX_EXPORT_ROWS = 20000;

    /**
     * 「这一行当时<b>没有</b>这个字段」在单元格里的渲染
     *
     * <p>🔴 用「—」而不是空字符串，判据来自 §11.20.5：字段是后加的，历史行的
     * {@code ext_json} 里根本没有这个 key。空单元格会被读成「当时填了、填的是空」，
     * 而这两件事在一场纠纷里<b>完全不同</b>——一个是「这个字段那会儿还不存在」，
     * 一个是「评估师看过这一项并且留空」。
     *
     * <p>🔴 判定复用 {@link QlzgValueShapes#isAbsent}，与写入侧的必填判定同一份口径。
     * 另写一份的后果不是代码重复，是「保存时说这个字段没填、导出时那一格却是空的而不是—」。
     */
    public static final String ABSENT_CELL = "—";

    /**
     * 文件名里的导出时刻格式。🔴 精确到分钟，不到秒：
     * 同一份导出连点两次得到两个文件名是可接受的，而精确到秒会让人以为
     * 「文件名一样就是同一份数据」这件事有保证 —— 它没有
     */
    private static final DateTimeFormatter FILENAME_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    /**
     * 静态列上时刻值的单元格格式。🔴 与 {@link #FILENAME_TIME} 刻意<b>不是</b>同一个格式：
     * 文件名要能排序且不含空格（有些下载器会把空格转成 {@code %20} 或直接截断），
     * 单元格则要给人看 —— {@code 2026-10-30 15:04} 与 {@code 20261030-1504} 在同一个文件里
     * 并存，各自都是对的地方
     */
    private static final DateTimeFormatter CELL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /**
     * 多选值（{@code checkbox} / 多选下拉）在单元格里的分隔符
     *
     * <p>🔴 用「、」不用逗号：选项文本里本来就常带逗号（「住宅、商铺混合」），
     * 用逗号分隔之后这一格在 Excel 里就<b>再也拆不回来</b>，而拆不回来这件事不会报错。
     * ⚠️ 注意这只影响<b>展示</b>；存储侧一律是原生 JSON 数组、绝不拼接（I29-b 的纪律）。
     */
    private static final String MULTI_VALUE_SEPARATOR = "、";

    @Resource
    private QlzgFieldDefService fieldDefService;

    /**
     * 一个静态导出列：列头文字 + 从一行 RespVO 上取值
     *
     * <p>🔴 取值函数返回 {@code Object} 而不是 {@code String}：数字要<b>原样</b>交给 fastexcel
     * 写成数值单元格，转成字符串之后 Excel 里的「按金额排序」就变成了按字典序排
     * （{@code "9000" > "18000"}），而所长导出就是为了排序和筛选。
     */
    public record Column<T>(String label, Function<T, Object> value) {
    }

    public static <T> Column<T> column(String label, Function<T, Object> value) {
        return new Column<>(label, value);
    }

    /**
     * 取出这个宿主实体的<b>扩展字段导出列</b>
     *
     * <p>🔴 三条口径，每条都对应一个已经想清楚的失败场景：
     * <ul>
     *   <li><b>含停用行</b>。§11.20.5：停用之后详情页仍显示历史值、导出<b>仍然带</b>。
     *       漏了这条的表现是「机构停用一个字段，导出来的表里那一列连同历史值一起消失」——
     *       而 30 年后调档案的人会理解成数据丢了。</li>
     *   <li><b>排除 {@code exportable = false}</b>。这是字段管理页上那个开关的<b>唯一</b>作用点；
     *       不在这里生效，那个开关就是一个点了没反应的勾选框。</li>
     *   <li><b>按 {@code sort} 排</b>（由 {@code getVisibleFieldDefList} 保证）。
     *       §11.20.5：机构把「客户分级」调到第一位，导出来的 Excel 就该第一位是它。
     *       测试 #39⑥ 钉的就是这一条。</li>
     * </ul>
     *
     * <p>🔴 <b>不看 {@code scene}</b>。{@code FORM} / {@code DETAIL} 描述的是「在哪个页面渲染」，
     * 导出是第三个出口，而 §11.20.7 只给了 {@code exportable} 这一个开关。
     * 拿 {@code scene} 过滤导出的后果是：一个配成 {@code DETAIL}（只在详情页显示）的字段
     * 从此<b>没有任何批量出口</b>，而它的 {@code exportable} 还勾着。
     */
    public List<QlzgFieldDefDO> resolveExportColumns(String entityType) {
        List<QlzgFieldDefDO> visible = fieldDefService.getVisibleFieldDefList(entityType, null);
        List<QlzgFieldDefDO> result = new ArrayList<>(visible.size());
        for (QlzgFieldDefDO def : visible) {
            if (Boolean.TRUE.equals(def.getExportable())) {
                result.add(def);
            }
        }
        return result;
    }

    /**
     * 静态列上的布尔渲染：「是」/「否」，{@code null} 原样留空。
     *
     * <p>🔴 {@code null} <b>不</b>渲染成 {@link #ABSENT_CELL}：「—」的意思专指
     * 「这个扩展字段那会儿还不存在」。静态列一直在，它的空值就是「没填」，
     * 共用一个记号会把两件事混成一件 —— 而 {@code isStatutory} 为 null 与为 false
     * 在 R02 / G-02 那条线上是<b>不同</b>的（null 是「立项时没问」，false 是「问过、不是」）。
     */
    public static Object yesNo(Boolean value) {
        return value == null ? null : (value ? "是" : "否");
    }

    /**
     * 静态列上的日期渲染：ISO 文本（{@code 2026-10-30}），{@code null} 留空。
     *
     * <p>🔴 刻意写成<b>文本</b>而不是让 fastexcel 去转 {@code LocalDate}：
     * 动态表头那一支拿不到 {@code @ExcelProperty} 上的 {@code converter} 与 {@code format}，
     * 于是「这一格到底是日期型还是文本型」取决于 fastexcel 内置转换器的注册情况 ——
     * 而它换了版本就可能变。ISO 文本的行为是确定的，且<b>字典序即时间序</b>，
     * 在 Excel 里排序照样对。
     */
    public static String date(LocalDate value) {
        return value == null ? null : value.toString();
    }

    /**
     * 静态列上的时刻渲染：{@code 2026-10-30 15:04}，{@code null} 留空。
     * 理由同 {@link #date(LocalDate)}。🔴 不到秒：导出时刻的秒数对读表的人没有信息量，
     * 只会让列宽被撑开。
     */
    public static String dateTime(LocalDateTime value) {
        return value == null ? null : value.format(CELL_TIME);
    }

    /**
     * 把分页入参改成「导出用的那一份」
     *
     * <p>🔴 四个宿主各写一遍这 8 行是会漂的，而漂的方向很具体：
     * 某一处忘了在 {@code currentPage = false} 时把 {@code pageNo} 复位成 1，
     * 于是用户在第 7 页上点「导出全部」，拿到的是<b>第 7 页往后</b>的数据 ——
     * 文件名里没有页码（因为他说的是「全部」）、行数也没超上限（所以不报截断），
     * 三处提示都说这份表是全的。
     *
     * <p>🔴 「当前页」那一支也要把页大小收在上限内：有人把每页条数设成 5000 时，
     * 「当前页」与「全部」就没有区别了，而上限是为了保住堆内存与响应超时。
     *
     * <p>⚠️ 这个方法<b>原地改入参</b>。改的是 Controller 刚刚绑定出来的那个 VO，
     * 不会被 {@code @Valid} 重新校验（校验发生在参数绑定那一刻，早于方法体）——
     * 这正是 {@code UserController#exportUserList} 的做法。
     */
    public static void applyExportPaging(PageParam reqVO, boolean currentPage) {
        if (currentPage) {
            int pageSize = reqVO.getPageSize() != null && reqVO.getPageSize() > 0
                    ? reqVO.getPageSize() : 10;
            reqVO.setPageSize(Math.min(pageSize, MAX_EXPORT_ROWS));
        } else {
            reqVO.setPageNo(1);
            reqVO.setPageSize(MAX_EXPORT_ROWS);
        }
    }

    /**
     * 写出一份带扩展字段动态列的 Excel
     *
     * @param ledgerName  台账中文名，同时用作文件名前缀与 sheet 名（「项目台账」「委托方台账」…）
     * @param entityType  宿主实体类型，决定追加哪些扩展字段列
     * @param staticColumns 调用方声明的静态列，扩展字段列<b>追加在它们之后</b>
     * @param rows        已装配好的 RespVO 列表（与列表页同一份装配代码出来的）
     * @param total       命中总行数，用来判断有没有被上限截断；{@code null} 按 0 处理
     * @param currentPage true = 导的是用户正看着的那一页，文件名标页码；false = 导全部
     * @param pageNo      当前页码，只在 {@code currentPage = true} 时进文件名
     * @param extOf       从一行上取 {@code ext} 的函数；返回 {@code null} 按「一个字段都没有」处理
     */
    public <T> void write(HttpServletResponse response, String ledgerName, String entityType,
                          List<Column<T>> staticColumns, List<T> rows,
                          Long total, boolean currentPage, Integer pageNo,
                          Function<T, Map<String, Object>> extOf) throws IOException {
        List<QlzgFieldDefDO> extColumns = resolveExportColumns(entityType);

        boolean truncated = !currentPage && total != null && total > MAX_EXPORT_ROWS;
        if (truncated) {
            // 🔴 响应头必须在 ExcelUtils.write 【之前】设：write 会往输出流里写字节，
            //    一旦写了响应就提交了，之后再 setHeader 一声不响地失效
            response.setHeader("X-Export-Truncated", "true");
            response.setHeader("X-Export-Max-Rows", String.valueOf(MAX_EXPORT_ROWS));
            response.setHeader("X-Export-Total", String.valueOf(total));
        }

        List<List<String>> head = buildHead(staticColumns, extColumns);
        List<List<Object>> data = buildData(rows, staticColumns, extColumns, extOf);
        ExcelUtils.write(response,
                buildFilename(ledgerName, currentPage, pageNo, truncated),
                ledgerName, head, data);
    }

    /**
     * 文件名：{@code <台账名>_t<租户id>_<yyyyMMdd-HHmm>[(第N页)|(前N条)].xlsx}
     *
     * <p>🔴 带机构与导出时间是 §11.20.9 的明文要求：A 机构 12 列、B 机构 18 列，
     * 同一份 Excel 模板对不上，所以<b>文件名必须能说明这是谁在什么时候导的</b>。
     *
     * <p>⚠️ 这里给的是<b>租户 id 而不是机构名</b>，是一处对方案的偏离，理由要写清楚：
     * 跨模块的租户 API（{@code TenantCommonApi}）只有 {@code getTenantIdList} 与
     * {@code validateTenant} 两个方法，<b>没有按 id 取名字</b>的那一个；
     * 而直接注入 {@code system} 模块的 {@code TenantService} 会绕开 api 边界
     * （全仓目前没有任何一个模块这么做）。为一个文件名去改框架接口不值得，
     * 于是先用 id —— 机构管理员在后台任何一页都能看到自己的租户 id。
     * 真要换成名字，正确做法是给 {@code TenantCommonApi} 加一个 {@code getTenantName}。
     */
    public static String buildFilename(String ledgerName, boolean currentPage, Integer pageNo,
                                       boolean truncated) {
        Long tenantId = TenantContextHolder.getTenantId();
        StringBuilder sb = new StringBuilder(ledgerName);
        sb.append("_t").append(tenantId != null ? tenantId : 0);
        sb.append('_').append(LocalDateTime.now().format(FILENAME_TIME));
        if (currentPage) {
            sb.append("(第").append(pageNo != null ? pageNo : 1).append("页)");
        }
        if (truncated) {
            sb.append("(前").append(MAX_EXPORT_ROWS).append("条)");
        }
        return sb.append(".xlsx").toString();
    }

    /**
     * 表头。fastexcel 的动态表头是「每列一个 {@code List<String>}」，
     * 那个内层 List 表达的是<b>多级表头</b>（同一个上级标题横跨几列）；
     * 这里只用单级，所以每列都是长度为 1 的 List。
     *
     * <p>🔴 扩展字段的列头文字<b>就是</b> {@code field_label}，一个字都不加。
     * 曾经想在停用字段的列头后面缀一个「（已停用）」，与详情页的标注保持一致 ——
     * 放弃了，因为那会让<b>同一个字段的列头随启用状态变化</b>：
     * 机构按列头名字写的 Excel 公式 / 数据透视 / 宏会在停用那天静默错位，
     * 而错位不报错。详情页那一句标注是给人看的、每次现渲染，没有这个问题。
     * 「这一列的历史值来自一个已停用的字段」这件事，去详情页看。
     */
    private <T> List<List<String>> buildHead(List<Column<T>> staticColumns,
                                             List<QlzgFieldDefDO> extColumns) {
        List<List<String>> head = new ArrayList<>(staticColumns.size() + extColumns.size());
        for (Column<T> column : staticColumns) {
            head.add(List.of(column.label()));
        }
        for (QlzgFieldDefDO def : extColumns) {
            head.add(List.of(def.getFieldLabel()));
        }
        return head;
    }

    private <T> List<List<Object>> buildData(List<T> rows, List<Column<T>> staticColumns,
                                             List<QlzgFieldDefDO> extColumns,
                                             Function<T, Map<String, Object>> extOf) {
        // 🔴 「码 → 标签」每个字段只解析一次，提到行循环之外。
        //    放进循环的话 20000 行 × 5 个扩展字段就是 10 万次 JSON 解析，
        //    而这份表对同一个字段是恒定的
        List<Map<String, String>> labels = new ArrayList<>(extColumns.size());
        for (QlzgFieldDefDO def : extColumns) {
            labels.add(QlzgFieldOptions.tableOf(def).labels());
        }

        List<List<Object>> data = new ArrayList<>(rows.size());
        for (T row : rows) {
            List<Object> cells = new ArrayList<>(staticColumns.size() + extColumns.size());
            for (Column<T> column : staticColumns) {
                cells.add(column.value().apply(row));
            }
            Map<String, Object> ext = extOf.apply(row);
            for (int i = 0; i < extColumns.size(); i++) {
                QlzgFieldDefDO def = extColumns.get(i);
                cells.add(renderCell(labels.get(i), ext != null ? ext.get(def.getFieldKey()) : null));
            }
            data.add(cells);
        }
        return data;
    }

    /**
     * 把一个扩展字段的值渲染成单元格内容
     *
     * <p>🔴 四条口径：
     * <ul>
     *   <li>「没填」→ {@link #ABSENT_CELL}，不是空串。见那个常量的注释。</li>
     *   <li>{@code Boolean} → 「是」/「否」。写 {@code true}/{@code false} 的话，
     *       所长在 Excel 里筛「是否走政府采购」要筛英文单词，而这份表其余每一列都是中文。</li>
     *   <li>🔴 选项类控件存的是<b>码</b>，这里按 {@code labels} 翻成<b>标签</b>。
     *       不翻的话同一份数据有两个出口而它们不一致：详情页渲染的是标签（「高」），
     *       Excel 里是码（{@code HIGH}）—— 而同一张表里的<b>静态列</b>用的全是中文描述
     *       （{@code statusDescription} 那一类），于是扩展字段那一列会显得像坏掉了。
     *       翻不出来的码<b>原样写码</b>，不留空：留空会被读成「没填」，
     *       而「填了一个已经不在清单里的码」与「没填」是两件事。</li>
     *   <li>🔴 {@code Number} 在<b>没命中任何声明过的选项码</b>时原样返回，不转字符串。
     *       转了之后这一列在 Excel 里是文本，排序按字典序、求和得 0，而导出就是为了排序和求和。
     *       <p>⚠️ 命中的话照样翻标签，<b>不给数字开后门</b>：{@code labels} 非空就意味着
     *       这是个选项类控件（{@code inputNumber} / {@code slider} / {@code rate} 都没有
     *       {@code options_json}），它的值域恰好就是声明过的那几个码，
     *       于是「满意度 = 1」翻成「满意」是对的。曾经这里有一条
     *       {@code if (value instanceof Number) return value;} 的提前返回，
     *       后果是<b>单值</b>的数字码原样落进 Excel、而同一个码在<b>多选数组</b>里被翻成了标签
     *       —— 同一个字段两种行为，取决于机构把它配成了单选还是多选。</li>
     * </ul>
     *
     * <p>⚠️ {@code Map} 落成 JSON 原文。这是唯一一处「难看但正确」的取舍：
     * 一个对象值（例如地理位置控件的 {@code {lng, lat, address}}）摊平成几列会让
     * <b>列数随字段类型变化</b>，而列数一变，同一份表头就对不上了。
     * 拼成 {@code lng=…, lat=…} 则会丢结构、且没法再拆回来。
     *
     * @param labels 这个字段的「码 → 标签」，由 {@link QlzgFieldOptions#tableOf} 解析；
     *               没有静态选项的控件传空表即可
     * @param value  {@code ext_json} 里的原始值
     */
    static Object renderCell(Map<String, String> labels, Object value) {
        if (QlzgValueShapes.isAbsent(value)) {
            return ABSENT_CELL;
        }
        if (value instanceof Boolean bool) {
            return bool ? "是" : "否";
        }
        if (value instanceof Map) {
            return JsonUtils.toJsonString(value);
        }
        if (value instanceof Iterable<?> iterable) {
            StringBuilder sb = new StringBuilder();
            for (Object item : iterable) {
                if (sb.length() > 0) {
                    sb.append(MULTI_VALUE_SEPARATOR);
                }
                // 🔴 数组里的 null 元素渲染成空串而不是「—」：
                //    「—」的意思是「这个字段当时不存在」，而数组里有一个 null 元素
                //    是「这个字段存在、其中一项是空的」，两件事不能共用一个记号
                sb.append(item == null ? "" : renderScalar(labels, item));
            }
            return sb.toString();
        }
        return renderScalar(labels, value);
    }

    /** 单值：布尔翻「是/否」，码翻标签，其余原样 */
    private static Object renderScalar(Map<String, String> labels, Object value) {
        if (value instanceof Boolean bool) {
            return bool ? "是" : "否";
        }
        if (!labels.isEmpty()) {
            String label = labels.get(String.valueOf(value));
            if (label != null) {
                return label;
            }
        }
        return value;
    }

}
