package cn.enlev.ainb.module.qlzg.framework.excel;

import cn.enlev.ainb.module.infra.framework.formdesign.core.imports.ImportCellReader;
import cn.enlev.ainb.module.infra.framework.formdesign.core.imports.ImportHeaderMapper;
import cn.enlev.ainb.module.infra.framework.formdesign.core.imports.ImportSheetReader;
import cn.enlev.ainb.module.infra.framework.formdesign.core.imports.ImportWidget;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSaveReqVO;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseImportColumn;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.idev.excel.ExcelReader;
import cn.idev.excel.FastExcelFactory;
import cn.idev.excel.enums.ReadDefaultReturnEnum;
import cn.idev.excel.read.metadata.ReadSheet;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_EMPTY;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_FILE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_HEADER_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_TOO_MANY_ROWS;

/**
 * 案例 Excel → {@link QlzgCaseSaveReqVO} 的<b>解析层</b>（§11.2.3）
 *
 * <h3>🔴 这一层只管「单元格 → 值」，不管「值对不对」</h3>
 * 校验分三层，各在自己的位置上做一次，谁都不重做谁的：
 * <ol>
 *   <li><b>本层</b>：单元格文本能不能变成一个值（{@code 3,805,123} → {@code BigDecimal}、
 *       {@code 2026年3月15日} → {@code LocalDate}）。这里知道<b>确切的列</b>，
 *       所以报错能指到「第 7 行 F 列：必须是数字」；</li>
 *   <li>{@code jakarta.validation.Validator} 跑装配好的 VO：长度、必填、大于 0 ——
 *       {@code propertyPath} 就是字段名，而 {@link QlzgCaseImportColumn#getField()}
 *       刻意取成同一个名字，所以两层报出来的错能落到同一个单元格上；</li>
 *   <li>{@code QlzgCaseService#buildImportRow}：与手动录入<b>完全相同</b>的那一份业务校验
 *       （单价一致性、还原理由同生同灭、经纬度范围）。</li>
 * </ol>
 *
 * <p>🔴 本层<b>刻意不</b>做第 2、3 层的事：在这里再判一次长度，
 * 就有了两份长度上限，而它们漂的方向是「导入说 128 个字够、手动录入说不够」——
 * 同一列数据两条通道两种口径，没有任何一处会报这个矛盾。
 *
 * <h3>🔴 复用 infra 的 {@link ImportSheetReader} 与 {@link ImportCellReader}，不写第三份</h3>
 * 这两个类里装的是<b>踩过的坑</b>，不是样板代码：
 * <ul>
 *   <li>表头走 {@code invokeHead} 而不是 {@code invoke}（在 invoke 里按 rowIndex == 0 判表头，
 *       那一行根本不会进 invoke，表现是「一列都没识别」）；</li>
 *   <li>截断用 {@code hasNext} 停，<b>不用</b> {@code context.interrupt()}
 *       （后者抛的 {@code ExcelAnalysisException} 不是 FastExcel 捕获的那个
 *       {@code ExcelAnalysisStopException} 的子类，会一路穿出 {@code read()}，
 *       于是「文件太大」表现成一次读取失败而不是带警告的成功读取）；</li>
 *   <li>xlsx 里日期就是<b>带日期格式的数字</b>，判据是数字格式而不是值类型
 *       （不判的话 {@code 2026-03-15} 读到的是 {@code 45915}，
 *       而那是个合法的数字，会被当成真值存进去）；</li>
 *   <li>{@code BigDecimal} 用 {@code toPlainString}，不用 {@code toString}
 *       （科学计数法会把 19 位账号变成不可逆的 {@code 1.23E18}）。</li>
 * </ul>
 *
 * <p>⚠️ 代价是 qlzg 依赖 infra 的一个 {@code framework.formdesign.core.imports} 内部包。
 * 这个依赖<b>已经有了</b>（{@code FormValidationGuard} / {@code WidgetContractRegistry}
 * 都在用），而另写一份的代价是上面四条坑各踩一遍 —— 且踩的时候不会报错，
 * 只会出现「日期列整片报格式不对」这类看起来像用户文件有问题的现象。
 *
 * <h3>🔴 解析失败<b>不抛异常</b>，一律落成行级错误</h3>
 * §11.2.3：「200 条里错 3 条，其余 197 条照常入库」。抛异常的话第一条错误就把整批打断，
 * 用户得改一处、导一次，来回几十轮 —— 这是导入功能最容易被骂的地方。
 * 只有三件事抛：文件读不出来、表头缺必需列、一条数据行都没有。
 * 这三种情况下「其余行照常入库」这句话<b>没有对象</b>。
 *
 * <h3>🔴 {@link CellError} 与 {@code QlzgCaseImportIssueVO} 是两个类型，转换由 Service 做</h3>
 * 本层的 {@code CellError} <b>刻意没有</b> {@code phase} 那一位，也没有 {@code SKIPPED} 级别 ——
 * 它压根不知道「查重」与「入库」这两件事存在，它只认单元格。
 * Service 把 {@code CellError} 转成 {@code QlzgCaseImportIssueVO} 时补上
 * {@code phase = PARSE}，另外四层（{@code BEAN_VALIDATE} / {@code BUSINESS} /
 * {@code DEDUPE} / {@code INSERT}）各自补自己的。
 *
 * <p>⚠️ 反过来（让本层直接产出 VO）看着省一次转换，代价是 qlzg 的
 * {@code framework.excel} 包要依赖 {@code controller.admin.*.vo} ——
 * 一个基础设施包反向依赖 Web 层的出参类型。而这两个类型<b>字段几乎一样</b>，
 * 所以「合并成一个」的诱惑会一直在；不合的理由是它们的<b>生命周期不同</b>：
 * VO 的字段名会被序列化进 {@code qlzg_task.result_json}，改名要配 {@code @JsonAlias}
 * 兼容已经存下的任务行，而 {@code CellError} 是个只在一次调用内活着的 record，随便改。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseImportParser {

    /**
     * 一次导入的单元格解析器。
     *
     * <p>🔴 {@link ImportWidget} 按列<b>预先造好并缓存</b>，不在行循环里造：
     * 20000 行 × 21 列 = 42 万个对象，而这份映射对同一个列是恒定的。
     * {@link EnumMap} 而不是 {@code HashMap}：键是枚举，数组寻址、无哈希冲突。
     */
    private static final Map<QlzgCaseImportColumn, ImportWidget> WIDGETS = buildWidgets();

    /**
     * {@link QlzgCaseImportColumn#getDataType()} → {@link ImportCellReader} 认的控件类型
     *
     * <p>🔴 这四个映射是<b>借</b>表单设计器的控件词表来驱动一个通用的单元格解析器，
     * 不是「案例导入真的用了表单设计器」。借的理由是那一套 switch 已经把
     * 千分位、货币符号、全角、九种日期写法、Excel 序列号还原全处理过了；
     * 自己再写一份的话，漏掉的那一种写法会以「用户填的日期识别不了」的形式回来。
     */
    private static final String WIDGET_TYPE_TEXT = "input";
    private static final String WIDGET_TYPE_NUMBER = "inputNumber";
    private static final String WIDGET_TYPE_DATE = "datePicker";

    /**
     * 金额与面积列的小数位上限，与 DDL 的 {@code decimal(18,2)} / {@code decimal(12,2)} 一致
     *
     * <p>🔴 在这里拦而不是让 MySQL 截：MySQL 对超精度的 decimal 是<b>静默四舍五入</b>的
     * （严格模式下才报 warning，而 warning 不会回到应用层）。
     * 用户填 {@code 3805123.456}、库里存 {@code 3805123.46}，
     * 差额对不上账时没人会想到是导入时被舍掉的。
     *
     * <p>⚠️ 经纬度<b>刻意不设</b>精度：它们落在 {@code json} 列里，没有列定义会截它，
     * 而多几位小数对空间召回是有益的（{@code ST_Distance_Sphere} 按米算）。
     */
    private static final int MONEY_SCALE = 2;

    /**
     * xlsx 的容器头（ZIP 本地文件头 {@code PK\x03\x04}）
     */
    private static final byte[] ZIP_MAGIC = {0x50, 0x4B, 0x03, 0x04};

    /**
     * .xls 的容器头（OLE2 复合文档 {@code D0 CF 11 E0 A1 B1 1A E1}）
     *
     * <p>🔴 前端的选择框写的是 {@code accept=".xlsx,.xls"}（{@code CaseImportForm.vue}），
     * 所以 .xls 是<b>被邀请</b>的格式，不能在闸上把它拒掉 ——
     * 拒掉的话用户按提示把文件另存成 xlsx，而系统自己刚刚才告诉他 .xls 可以选。
     * 真读不动它的话，下面那段 {@code catch (RuntimeException)} 会把它落成同一个错误码。
     */
    private static final byte[] OLE2_MAGIC = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

    /**
     * 嗅探多少个字节。取 {@link #OLE2_MAGIC} 的长度（8）—— 两种容器头里较长的那一个
     */
    private static final int MAGIC_LENGTH = 8;

    @Resource
    private ImportCellReader cellReader;

    /**
     * 一个单元格 / 一行上的问题
     *
     * @param rowNo        Excel 里的行号，<b>从 1 开始且含表头</b>。
     *                     🔴 用它而不是数组下标：用户是拿 Excel 行号去找那一行的，
     *                     报下标他得自己换算，而换算错了就会改错行
     * @param columnLetter 列字母（{@code A} / {@code F} / {@code AA}）；整行级的问题为 {@code null}
     * @param field        字段名，与 {@link QlzgCaseImportColumn#getField()} 同一份口径；
     *                     整行级的问题为 {@code null}
     * @param fieldLabel   列头文字。报给用户看的是这个，不是 {@code field}
     * @param message      原因。🔴 写的是<b>后果</b>与<b>怎么改</b>，不是「格式不正确」
     * @param rawValue     单元格里原来的文本，便于用户对照；没有则 {@code null}
     * @param level        {@link #LEVEL_ERROR} / {@link #LEVEL_WARNING}。
     *                     🔴 <b>没有</b> {@code SKIPPED}，也<b>没有</b> {@code phase}：
     *                     前者是查重那一层的判定、后者是 Service 转换时补的，
     *                     本层两样都不知道。理由见类注释
     */
    public record CellError(int rowNo, String columnLetter, String field, String fieldLabel,
                            String message, String rawValue, String level) {

        /** 这一行进不去 */
        public static final String LEVEL_ERROR = "ERROR";

        /**
         * 这一行照样入库，但有一件用户<b>猜不到</b>的后果
         *
         * <p>🔴 警告不是「不那么严重的错误」，是「合法但有代价」：
         * 留空城市码是合法的（一条确实不知道城市的案例仍可被人工选用，§1.4），
         * 代价是它<b>永远召回不到</b>，而这件事没有任何一处会报错。
         * 把它报成错误等于替评估师做了一个他有权做的判断；
         * 不报则等于让他自己发现——而发现的时间点是「为什么召回不到案例」。
         */
        public static final String LEVEL_WARNING = "WARNING";

        public static CellError error(int rowNo, String columnLetter, String field,
                                      String fieldLabel, String message, String rawValue) {
            return new CellError(rowNo, columnLetter, field, fieldLabel, message, rawValue,
                    LEVEL_ERROR);
        }

        public static CellError warning(int rowNo, String columnLetter, String field,
                                        String fieldLabel, String message, String rawValue) {
            return new CellError(rowNo, columnLetter, field, fieldLabel, message, rawValue,
                    LEVEL_WARNING);
        }
    }

    /**
     * 解析出来的一行
     *
     * @param rowNo         Excel 行号
     * @param reqVO         只含<b>文件里那几列</b>的入参；批次共用的四样
     *                      （{@code caseKind} / {@code sourceId} / {@code evidenceFileId} /
     *                      {@code evidenceKind}）由调用方在批次层面填
     * @param rawTexts      列 → 单元格原文。🔴 错误报告 Excel 要把出错的单元格标红并加批注，
     *                      所以原文必须留着。⚠️ <b>只含非空的格子</b>
     * @param columnLetters 列（{@link QlzgCaseImportColumn#getField()}）→ 列字母。
     *                      🔴 与 {@code rawTexts} 不同，它<b>含空格子</b>：
     *                      后两层（注解校验、业务校验）报出来的错误里，最常见的正是
     *                      「@NotNull 的成交日期没填」，而那一格是空的 ——
     *                      只按 {@code rawTexts} 找字母的话，最需要指位置的错误恰恰指不了位置，
     *                      用户拿到的错误报告上那一行没有标红，他得自己数到第几列
     * @param errors        这一行的错误。非空即「这一行进不去」
     * @param warnings      这一行的警告。不影响入库
     */
    public record Row(int rowNo, QlzgCaseSaveReqVO reqVO, Map<String, String> rawTexts,
                      Map<String, String> columnLetters,
                      List<CellError> errors, List<CellError> warnings) {

        public boolean isValid() {
            return errors.isEmpty();
        }

        /**
         * 这一列在 Excel 里的列字母
         *
         * @return 文件里没有这一列（或它没被认出来）时返回 {@code null}
         */
        public String letterOf(String field) {
            return field == null ? null : columnLetters.get(field);
        }
    }

    /**
     * 一份文件的解析结果
     *
     * @param rows               数据行（<b>不含</b>被跳过的示例行与空行）
     * @param warnings           文件级警告（表头层面的），{@code rowNo} 恒为 1
     * @param truncated          文件里<b>确实还有</b>没读到的数据行。
     *                           🔴 {@link #parse} 在这一位为 {@code true} 时<b>直接抛</b>
     *                           {@code CASE_IMPORT_TOO_MANY_ROWS}，所以走 {@code parse}
     *                           拿到的结果里它恒为 {@code false}；
     *                           {@link #probe} 不抛，靠这一位告诉调用方「后面还有」
     * @param skippedExampleRows 跳过了几行模板示例行
     * @param headerCount        认出来的列数。🔴 报给用户看：
     *                           「认出来 0 列」与「认出来 18 列、缺 3 列」是两种完全不同的处境
     */
    public record Parsed(List<Row> rows, List<CellError> warnings, boolean truncated,
                         int skippedExampleRows, int headerCount) {
    }

    /**
     * 解析一份 Excel（同步路径：HTTP 请求线程里直接读 {@code MultipartFile}）
     *
     * @param file    上传的文件。大小上限由调用方判（那是 HTTP 层的事）
     * @param maxRows 最多读多少行数据
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 文件级失败：
     *         读不出来 / 表头缺必需列 / 一条数据行都没有 / 行数超上限
     */
    public Parsed parse(MultipartFile file, int maxRows) {
        try (InputStream input = file.getInputStream()) {
            return parse(input, maxRows);
        } catch (IOException e) {
            // 🔴 走不到 CASE_IMPORT_FILE_INVALID 之外的分支：连流都打不开的文件
            //    与「打开之后发现不是 xlsx」对用户来说是同一件事 —— 换一份文件
            throw exception(CASE_IMPORT_FILE_INVALID, describe(e));
        }
    }

    /**
     * 解析一份 Excel（异步路径：worker 手里是<b>字节</b>，不是 {@code MultipartFile}）
     *
     * <p>🔴 为什么异步路径拿的是字节：{@code MultipartFile} 在<b>请求结束后就失效了</b>。
     * Spring 的 {@code StandardMultipartFile} 只是 {@code jakarta.servlet.http.Part} 的一层壳，
     * 容器在请求完成时就把临时文件删了。异步线程再去读它拿到的是
     * {@code FileNotFoundException} —— 而<b>此刻 200 已经返回给用户了</b>，
     * 于是用户看到的是一个卡在 {@code RUNNING} 的任务，日志里是一个与他刚才那次点击
     * 毫无关系的文件名。所以字节必须在<b>请求线程里</b>就 {@code getBytes()} 拷出来。
     *
     * <p>🔴 拷字节而不是拷「解析好的行」：20000 行 × 每行 2–6 KB = 40–120 MB 堆，
     * 而源文件 ≤ 10 MB。差 12 倍，且那 12 倍是<b>按队列容量乘的</b>
     * （{@code qlzgImportExecutor} 队列 10 ⟹ 最坏 1.2 GB）。
     * 队列里排的是 10 MB 的东西还是 120 MB 的东西，是「内存预算」与「吞吐旋钮」的区别 ——
     * 后者看起来只是改个数字，改完的表现是「导了几份大文件之后整个 JVM 开始 Full GC」，
     * 而没人会把它和导入联系起来。
     *
     * <p>⚠️ 代价是这份文件被<b>解析两次</b>（请求线程里 {@link #probe} 一次、worker 里
     * {@code parse} 一次）。而 {@code probe} 只读 51 行，所以那一次的代价是常数级的。
     * 另一条路（把解析好的行序列化成 JSON 再交给 worker）字节数确实也降下来了，
     * 但它多出一层<b>转换</b>要保真：{@code BigDecimal} 的标度、{@code LocalDate}、
     * {@code location} 那个 Map —— 而重新解析<b>不需要</b>保真，
     * 因为它走的就是同步分支那同一段代码，没有第二份口径可漂。
     *
     * @param bytes   文件字节，由请求线程从 {@code MultipartFile#getBytes()} 拷出
     * @param maxRows 最多读多少行数据
     */
    public Parsed parse(byte[] bytes, int maxRows) {
        return parse(new ByteArrayInputStream(bytes), maxRows);
    }

    /**
     * 解析一份 Excel（真正的实现，另外两个重载都汇到这里）
     *
     * <p>🔴 收 {@code InputStream} 而不是收文件路径：本方法的调用方有两个，
     * 一个手里是上传流、一个手里是内存字节，两者的<b>共同祖先</b>就是流。
     * 收路径的话异步那一支得先把 10 MB 写回磁盘再读 —— 那是为了迁就签名而做的一次无谓 I/O。
     *
     * <p>⚠️ <b>不关闭</b>传进来的流：谁打开谁关。{@link #parse(MultipartFile, int)}
     * 用 try-with-resources 关自己打开的那个；{@link #parse(byte[], int)} 那个
     * {@code ByteArrayInputStream} 的 {@code close()} 是空操作，关不关都一样。
     *
     * @param input 文件流
     * @param maxRows 最多读多少行数据
     */
    public Parsed parse(InputStream input, int maxRows) {
        return assemble(read(input, maxRows), maxRows, true);
    }

    /**
     * 🔴 只读到「够判同步还是异步」就停，<b>不读完整份文件</b>
     *
     * <h3>为什么需要它</h3>
     * {@code ASYNC_THRESHOLD = 50} 判的是<b>行数</b>，不是字节数 —— 一份 500 KB 的文件
     * 可能有 20000 行（每行只有几个短单元格），一份 8 MB 的文件可能只有 200 行
     * （备注列写满了）。所以「走不走异步」这件事<b>只能靠读文件</b>知道，
     * 而且<b>不能</b>让前端替我们判：它报上来的行数是它自己上一次预览的结果，
     * 而用户完全可能在预览之后换一份文件再点「开始导入」—— 那时判的是 A、导的是 B。
     *
     * <p>但「读文件」不等于「解析全部 20000 行」。异步路径上解析结果是要<b>整个扔掉</b>的
     * （worker 会用同一份字节重新解析），所以在请求线程里完整解析一遍的代价是：
     * ① 用户点「开始导入」之后要等 2–5 秒才拿到「任务已创建」，而这几秒什么也没换来；
     * ② 那 20000 个 {@code Row} 对象（≈ 40 MB）在请求线程上活了一整趟，
     * 与 {@link #parse(byte[], int)} 注释里省下来的那 1.2 GB 是同一笔账，只是小一号。
     *
     * <h3>🔴 {@code probeLimit} 要传 {@code ASYNC_THRESHOLD + 1}，调用方的判据是
     * {@code truncated || rows.size() > ASYNC_THRESHOLD}</h3>
     * 两个条件<b>都不能少</b>，因为 {@code ImportSheetReader} 的 {@code stopped}
     * 只在「收满之后<b>又</b>读到一行有内容的」时才置位 ——
     * 恰好 51 行的文件 {@code stopped} 是 {@code false}、{@code rows.size()} 是 51。
     * 只判 {@code truncated} 会把这份文件当同步导，只判 {@code rows.size()}
     * 则会在「51 行里有 1 行是示例行」时把一份 52 行的文件当同步导 ——
     * 后者是<b>静默丢数据</b>：第 52 行从来没被读过，结果里也不会提到它。
     *
     * <h3>⚠️ 探测阶段仍然会抛文件级错误</h3>
     * 表头缺必需列、一条数据行都没有、文件读不出来 —— 这三样在探测阶段就能判出来，
     * 也<b>应该</b>在这里判出来：它们是「用户选错了文件」，
     * 要立刻在 HTTP 响应里告诉他，而不是让他轮询一个 {@code FAILED} 的任务再去读
     * {@code errorMsg}。唯一推迟到 worker 里才判的是<b>行数超 20000</b> ——
     * 那种文件本来就该走异步，而它的错误会落在任务的 {@code errorMsg} 上。
     *
     * @param bytes      文件字节
     * @param probeLimit 读到这么多行<b>原始数据行</b>（含示例行、不含空行）就停
     * @return {@link Parsed#truncated()} 为 {@code true} 表示后面还有没读到的行
     */
    public Parsed probe(byte[] bytes, int probeLimit) {
        ImportSheetReader reader = read(new ByteArrayInputStream(bytes), probeLimit);
        return assemble(reader, probeLimit, false);
    }

    /**
     * 表头映射 + 逐行解析，{@link #parse(InputStream, int)} 与 {@link #probe(byte[], int)}
     * 的<b>共同</b>下半段
     *
     * <p>🔴 抽出来是为了让两者只在「读满上限怎么办」这一件事上不同。
     * 各写一份的话，漂的方向是「探测认表头的口径与正式解析不同」——
     * 于是探测说这份文件没问题、worker 里正式解析却抛 {@code CASE_IMPORT_HEADER_MISSING}，
     * 而用户看到的是一份<b>已经创建成功</b>的任务变成了 FAILED，
     * 错误原因是一句他刚才在预览里没见过的话。
     *
     * @param throwOnOverflow 读满 {@code limit} 之后还有数据行时，抛还是置 {@code truncated}
     */
    private Parsed assemble(ImportSheetReader reader, int limit, boolean throwOnOverflow) {
        List<String> headers = reader.getHeaders();
        if (headers.isEmpty() || headers.stream().allMatch(h -> h == null || h.isBlank())) {
            // 🔴 归到「文件读不出来」而不是「表头缺列」：缺列的文案会让人去比对列名，
            //    而这里根本没有列名可比 —— 常见原因是把说明写在第一个 sheet、
            //    数据放在第二个 sheet，或者这是一份 .xls / .csv 改了扩展名
            throw exception(CASE_IMPORT_FILE_INVALID, "没有读到表头行");
        }
        if (reader.isStopped() && throwOnOverflow) {
            int lastRowNo = reader.getLines().isEmpty()
                    ? limit + 1 : reader.getLines().get(reader.getLines().size() - 1).rowNo;
            throw exception(CASE_IMPORT_TOO_MANY_ROWS, limit, lastRowNo);
        }

        HeaderMapping mapping = mapHeaders(headers);
        List<CellError> warnings = new ArrayList<>(mapping.warnings());

        List<Row> rows = new ArrayList<>(reader.getLines().size());
        int skippedExampleRows = 0;
        for (ImportSheetReader.RawLine line : reader.getLines()) {
            if (isExampleRow(line, mapping)) {
                // 🔴 跳过示例行但<b>要计数并告诉用户</b>：悄悄跳过的话，
                //    用户拿一份没删示例行的模板去导，结果是「成功 1 条」而他填了 1 条真数据，
                //    两处对不上，而他会怀疑自己的数据没进去
                skippedExampleRows++;
                continue;
            }
            rows.add(parseLine(line, mapping));
        }
        if (rows.isEmpty()) {
            // 🔴 两种「没有数据行」，处置文案不一样：
            //    只找到示例行的那份是<b>没删示例行的模板</b>，用户要被告知「那一行会被跳过」，
            //    否则他会以为示例行就是数据、进而以为自己已经导进去了一条
            throw exception(CASE_IMPORT_EMPTY, skippedExampleRows > 0
                    ? "（只找到 " + skippedExampleRows + " 行模板示例行，它按约定会被跳过 —— "
                    + "请在它下面填写真实数据，或把它删掉）"
                    : "（表头下面全是空行）");
        }
        return new Parsed(rows, warnings, reader.isStopped(), skippedExampleRows,
                mapping.columnOfIndex().size());
    }

    // ==================== 读文件 ====================

    private ImportSheetReader read(InputStream input, int maxRows) {
        // 🔴 嗅探容器头必须包一层 BufferedInputStream：mark/reset 要它才可靠，
        //    而 MultipartFile 交上来的那个流不保证支持
        BufferedInputStream buffered = new BufferedInputStream(input);
        requireSpreadsheetContainer(buffered);
        ImportSheetReader reader = new ImportSheetReader(maxRows);
        // 🔴 readDefaultReturn(READ_CELL_DATA) 不能省：不加的话 FastExcel 把每个单元格
        //    都当成 String 交出来，监听器里声明的 Map<Integer, ReadCellData<?>> 在运行期
        //    是一堆 String，第一次取值就 ClassCastException —— 而泛型擦除之后
        //    编译期完全看不出来。更要紧的是 String 形态<b>丢掉了单元格的原始类型</b>：
        //    日期变成一串本地化过的文本、长数字变成科学计数法
        try (ExcelReader excelReader = FastExcelFactory.read(buffered, reader)
                .readDefaultReturn(ReadDefaultReturnEnum.READ_CELL_DATA)
                .build()) {
            // 🔴 只读第一个 sheet，不猜用户想导哪个。多 sheet 的「主表 + 明细」形态不在 MVP 里
            ReadSheet sheet = FastExcelFactory.readSheet(0).build();
            excelReader.read(sheet);
        } catch (RuntimeException e) {
            // 🔴 FastExcel 读不动一份坏掉的容器时抛的是运行时异常，原文是一句英文
            //    （"Unknown file extension" / OLE2 _MAGIC 之类）。
            //    直接抛给用户的话他看不出该做什么，所以统一落 CASE_IMPORT_FILE_INVALID，
            //    并把原文带上供运维定位 —— 文案里那三条处置（扩展名 / sheet / 格式）
            //    覆盖了实际遇到的绝大多数情况
            //
            // ⚠️ 这一段<b>接不住「不是 Excel」</b>：FastExcel 对纯文本不抛异常，
            //    而是【静默按 CSV 解析】（实测 2026-11-06：一段中文字节被当成一行一列的
            //    CSV 读出来，表头成了那段文字本身，最后落到 CASE_IMPORT_HEADER_MISSING）。
            //    所以那道闸是上面那句 requireSpreadsheetContainer，不是这里
            //
            // 🔴 但必须留一条 WARN 带堆栈：这一段 catch 的是 RuntimeException，
            //    它<b>也会</b>接住我自己代码里的 NPE / ClassCastException。
            //    不留日志的话「解析器有 bug」与「用户传了个坏文件」在界面上是同一句话，
            //    而前者会让<b>每一个</b>用户都导不进来 —— 那种故障最需要的正是堆栈
            log.warn("[read][案例导入解析失败，已归为文件级错误]", e);
            throw exception(CASE_IMPORT_FILE_INVALID, describe(e));
        }
        return reader;
    }

    /**
     * 🔴 嗅容器头，把「不是 Excel 文件」从 {@code CASE_IMPORT_HEADER_MISSING} 里摘出来
     *
     * <h3>为什么必须自己嗅，不能指望 FastExcel 抛</h3>
     *
     * 它<b>不抛</b>。实测（2026-11-06）把一段纯中文字节交给 {@code FastExcelFactory.read}，
     * 它一声不响地按 <b>CSV</b> 解析：整段文字成了唯一的一行唯一的一列，
     * {@code invokeHead} 拿到的表头就是那段文字本身。于是一份 CSV（或任何文本文件）
     * 改了扩展名传上来，用户拿到的是
     * 「表头缺少必需列：城市码、用途、权利性质、成交日期、成交价（元）、建筑面积（㎡）。
     * 请用「下载导入模板」拿到的那份表头」——
     * 而他要改的是<b>文件格式</b>，不是表头。
     *
     * <p>这条误诊在中文 Windows 上格外常见：Excel 的「另存为 CSV」默认写 <b>GBK</b>，
     * 按 UTF-8 读出来是一串 mojibake，于是那句提示里的列名与用户屏幕上的表头
     * <b>一个都对不上</b>，他会去改表头、另存一次、再导一次，永远走不到真正的原因上。
     *
     * <p>🔴 顺带把 {@code CASE_IMPORT_FILE_INVALID} 文案里那句承诺变成真的：
     * 它一直写着「请确认它是 .xlsx（不是 .csv 改的扩展名）」，
     * 而在加这道闸之前那句话<b>不生效</b> —— CSV 照样被读，读得通就照样入库。
     * 一句写了却不生效的说明比没写更坏：用户按它理解，系统按另一套做。
     *
     * <h3>⚠️ 只拒「两种容器头都不是」的，不拒 .xls</h3>
     *
     * 前端的选择框是 {@code accept=".xlsx,.xls"}，.xls 是被邀请的格式。
     * 真读不动它的话下面那段 {@code catch} 会把它落成同一个错误码，
     * 不需要在这里提前拒 —— 提前拒只会让一个本来能读的文件读不了。
     *
     * <p>🔴 判据是<b>字节</b>不是扩展名：这里拿到的早就只是一个流了，
     * 而扩展名是用户改的，正是这道闸要防的那件事。
     */
    private static void requireSpreadsheetContainer(BufferedInputStream input) {
        byte[] head = new byte[MAGIC_LENGTH];
        int read;
        try {
            // marklimit 给到 64 而不是 MAGIC_LENGTH：读满 8 个字节之后 reset 要还原的
            // 正是这 8 个，而 BufferedInputStream 的缓冲默认就有 8192，放宽一点更稳
            input.mark(64);
            read = input.readNBytes(head, 0, MAGIC_LENGTH);
            input.reset();
        } catch (IOException e) {
            throw exception(CASE_IMPORT_FILE_INVALID, describe(e));
        }
        if (read <= 0) {
            throw exception(CASE_IMPORT_FILE_INVALID, "文件是空的");
        }
        if (startsWith(head, read, ZIP_MAGIC) || startsWith(head, read, OLE2_MAGIC)) {
            return;
        }
        throw exception(CASE_IMPORT_FILE_INVALID,
                "它不是 Excel 文件 —— 开头 " + read + " 个字节既不是 xlsx 的 ZIP 容器头，"
                        + "也不是 .xls 的 OLE2 容器头");
    }

    private static boolean startsWith(byte[] head, int length, byte[] magic) {
        if (length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (head[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private static String describe(Exception e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            return e.getClass().getSimpleName();
        }
        // 🔴 截断：FastExcel 的异常原文可能带上整段堆栈式的上下文，
        //    而它要进一段给用户看的文案里
        return message.length() > 200 ? message.substring(0, 200) + "…" : message;
    }

    // ==================== 表头 ====================

    /**
     * 表头 → 列的映射结果
     *
     * @param columnOfIndex 列序号（0 基）→ 认出来的列。<b>只含可写列</b>
     * @param indexOfColumn 列 → 列序号，给「跳过示例行」按小区名取值用
     * @param warnings      表头层面的警告
     */
    private record HeaderMapping(Map<Integer, QlzgCaseImportColumn> columnOfIndex,
                                 Map<QlzgCaseImportColumn, Integer> indexOfColumn,
                                 List<CellError> warnings) {
    }

    /**
     * 认表头
     *
     * <p>🔴 三种认不出来的情形，处置各不相同：
     * <ul>
     *   <li><b>缺必需列</b> → 抛。整份文件的行都会缺那一列的数据，
     *       报成 20000 条行级错误是把一件事说了 20000 遍；</li>
     *   <li><b>认不出的列</b> → 警告。它多半是用户自己加的备注列，
     *       拦掉的话他就得先删列才能导 —— 而他加那一列没有恶意；</li>
     *   <li><b>只读列</b>（编号 / 来源类型 / 是否已核实 / 录入人 / 录入时间 / 归属）→ 警告并说明为什么忽略。
     *       🔴 必须<b>认识</b>它们：台账导出的文件里就有这六列，
     *       而「导出 → 改两行 → 导回来」是最常见的用法。不认识的话用户拿到的是一份
     *       <b>本系统自己生成的</b>文件，上面写着六条「无法识别的列」。</li>
     * </ul>
     */
    private HeaderMapping mapHeaders(List<String> headers) {
        Map<Integer, QlzgCaseImportColumn> columnOfIndex = new LinkedHashMap<>();
        Map<QlzgCaseImportColumn, Integer> indexOfColumn = new EnumMap<>(QlzgCaseImportColumn.class);
        List<CellError> warnings = new ArrayList<>();
        for (int i = 0; i < headers.size(); i++) {
            String header = headers.get(i);
            if (header == null || header.isBlank()) {
                continue;
            }
            QlzgCaseImportColumn column = QlzgCaseImportColumn.ofHeader(header);
            if (column == null) {
                warnings.add(CellError.warning(1, ImportHeaderMapper.columnLetter(i), null,
                        header.trim(),
                        "这一列不认识，里面的值会被忽略。可用的列名请以「下载导入模板」拿到的那一份为准 —— "
                                + "列名是识别的依据，「成交价」与「成交价（元）」在系统看来是两列不同的东西",
                        header.trim()));
                continue;
            }
            if (!column.isWritable()) {
                warnings.add(CellError.warning(1, ImportHeaderMapper.columnLetter(i),
                        column.getField(), column.getHeader(), column.getNote(), null));
                continue;
            }
            if (indexOfColumn.containsKey(column)) {
                // 🔴 先出现的那一列赢，后一列被忽略，并且<b>说清楚是哪一列被忽略</b>：
                //    两列同名时静默丢掉一列，用户看不出自己的数据少了一半
                warnings.add(CellError.warning(1, ImportHeaderMapper.columnLetter(i),
                        column.getField(), column.getHeader(),
                        String.format("「%s」这一列在 %s 列已经出现过，本列（%s 列）的值会被忽略",
                                column.getHeader(),
                                ImportHeaderMapper.columnLetter(indexOfColumn.get(column)),
                                ImportHeaderMapper.columnLetter(i)),
                        header.trim()));
                continue;
            }
            columnOfIndex.put(i, column);
            indexOfColumn.put(column, i);
        }

        List<String> missing = new ArrayList<>();
        for (QlzgCaseImportColumn column : QlzgCaseImportColumn.values()) {
            if (column.isRequiredColumn() && !indexOfColumn.containsKey(column)) {
                missing.add(column.getHeader());
            }
        }
        if (!missing.isEmpty()) {
            throw exception(CASE_IMPORT_HEADER_MISSING, String.join("、", missing));
        }
        return new HeaderMapping(columnOfIndex, indexOfColumn, warnings);
    }

    /**
     * 这一行是不是模板里那一条示例行
     *
     * <p>🔴 按<b>小区名</b>判，不按「第一行就是示例」判：用户会删掉示例行、
     * 会在它下面插几行、也可能留着它当参照。按位置判的话「删掉示例行」
     * 会让第一条真数据被当成示例跳过 —— 而它是<b>静默</b>的：
     * 结果说「成功 199 条」，用户数了数文件里是 200 条，然后开始怀疑自己数不清。
     */
    private boolean isExampleRow(ImportSheetReader.RawLine line, HeaderMapping mapping) {
        Integer index = mapping.indexOfColumn().get(QlzgCaseImportColumn.COMMUNITY_NAME);
        if (index == null) {
            return false;
        }
        String text = line.texts.get(index);
        return text != null
                && QlzgCaseImportColumn.EXAMPLE_COMMUNITY_NAME.equals(text.trim());
    }

    // ==================== 逐行解析 ====================

    /**
     * 解析一行
     *
     * <p>⚠️ 一个单元格解析失败<b>不中断这一行</b>：继续把其它单元格解析完，
     * 这样用户一次能看到这一行的全部问题，而不是改一个、导一次、再发现一个。
     */
    private Row parseLine(ImportSheetReader.RawLine line, HeaderMapping mapping) {
        QlzgCaseSaveReqVO reqVO = new QlzgCaseSaveReqVO();
        Map<String, String> rawTexts = new LinkedHashMap<>();
        Map<String, String> columnLetters = new LinkedHashMap<>();
        List<CellError> errors = new ArrayList<>();
        List<CellError> warnings = new ArrayList<>();
        BigDecimal lng = null;
        BigDecimal lat = null;

        for (Map.Entry<Integer, QlzgCaseImportColumn> entry : mapping.columnOfIndex().entrySet()) {
            int index = entry.getKey();
            QlzgCaseImportColumn column = entry.getValue();
            String columnLetter = ImportHeaderMapper.columnLetter(index);
            // 🔴 空的单元格也要记下列字母：注解校验那一层报出来的多半正是
            //    「@NotNull 的成交日期没填」，而错误报告 Excel 要把那一格标红 ——
            //    只给非空的格子记字母的话，最需要指位置的那些错误恰恰指不了
            columnLetters.put(column.getField(), columnLetter);
            String rawText = line.texts.get(index);
            if (rawText == null) {
                // 空单元格不进 line.texts（ImportSheetReader 已经跳掉了），
                // 一律按「没填」处理，交给第 2、3 层去判必填
                continue;
            }
            rawTexts.put(column.getField(), rawText);

            ImportCellReader.Outcome outcome = cellReader.read(line.cells.get(index),
                    WIDGETS.get(column));
            if (outcome.isError()) {
                errors.add(CellError.error(line.rowNo, columnLetter, column.getField(),
                        column.getHeader(), outcome.getError(), rawText));
                continue;
            }
            Object value = coerce(column, outcome.getValue(), line.rowNo, columnLetter, rawText,
                    errors);
            if (column == QlzgCaseImportColumn.LNG) {
                lng = (BigDecimal) value;
            } else if (column == QlzgCaseImportColumn.LAT) {
                lat = (BigDecimal) value;
            } else {
                apply(reqVO, column, value);
            }
        }

        // 🔴 经纬度<b>两列一起</b>判：只填一列的话，报错要指向<b>缺的那一列</b>。
        //    交给 normalizeLocation 判的话它抛 CASE_LOCATION_INVALID，
        //    那条错误没有列信息，用户得自己猜是哪一列没填
        if (lng != null && lat != null) {
            Map<String, Object> location = new LinkedHashMap<>(2);
            location.put("lng", lng);
            location.put("lat", lat);
            reqVO.setLocation(location);
        } else if (lng != null || lat != null) {
            QlzgCaseImportColumn missing = lng != null ? QlzgCaseImportColumn.LAT
                    : QlzgCaseImportColumn.LNG;
            Integer missingIndex = mapping.indexOfColumn().get(missing);
            errors.add(CellError.error(line.rowNo,
                    missingIndex != null ? ImportHeaderMapper.columnLetter(missingIndex) : null,
                    missing.getField(), missing.getHeader(),
                    "经度与纬度要么同时填、要么同时留空：只填一个的话这一格坐标无法用于空间召回，"
                            + "而留着半个坐标比留空更坏 —— 读它的人会以为这条案例有位置",
                    null));
        }

        warnOnSilentConsequences(line, mapping, reqVO, warnings);
        return new Row(line.rowNo, reqVO, rawTexts, columnLetters, errors, warnings);
    }

    /**
     * 把 {@link ImportCellReader} 给出的值按列的类型收成最终形态
     *
     * <p>🔴 认不出来一律<b>报错</b>，绝不放过：
     * {@code readNumber} 交回来的是一段已经归一化过的十进制文本，
     * 而 {@code Integer} 那一条仍可能溢出（有人把建筑面积粘进了建成年份）。
     * 溢出时 {@code intValue()} 会静默变成一个负数或另一个数，
     * 于是「建成年份 = -1929496729」会一路存进库，而它是一个合法的 int。
     *
     * @return 认不出来返回 {@code null}，同时往 {@code errors} 里加一条
     */
    private Object coerce(QlzgCaseImportColumn column, Object value, int rowNo,
                          String columnLetter, String rawText, List<CellError> errors) {
        if (value == null) {
            return null;
        }
        return switch (column.getDataType()) {
            case STRING -> value instanceof String text ? text : String.valueOf(value);
            case DATE -> value instanceof String text ? parseDate(column, text, rowNo,
                    columnLetter, rawText, errors) : null;
            case DECIMAL -> parseDecimal(column, value, rowNo, columnLetter, rawText, errors);
            case INTEGER -> parseInteger(column, value, rowNo, columnLetter, rawText, errors);
        };
    }

    private LocalDate parseDate(QlzgCaseImportColumn column, String text, int rowNo,
                                String columnLetter, String rawText, List<CellError> errors) {
        try {
            return LocalDate.parse(text);
        } catch (RuntimeException e) {
            errors.add(CellError.error(rowNo, columnLetter, column.getField(), column.getHeader(),
                    "日期「" + rawText + "」解析不出来（可用 2026-03-15）", rawText));
            return null;
        }
    }

    /**
     * 小数列。⚠️ 正常情况下<b>到不了</b> catch 里：{@code readNumber} 交回来的
     * 已经是一段归一化过的十进制文本。留着是为了「交回来的不是文本」这条分支 ——
     * 那时报出来的错仍然要指着确切的列，而不是一条 {@code field = null} 的孤儿错误
     */
    private BigDecimal parseDecimal(QlzgCaseImportColumn column, Object value, int rowNo,
                                    String columnLetter, String rawText, List<CellError> errors) {
        try {
            return new BigDecimal(String.valueOf(value));
        } catch (NumberFormatException e) {
            errors.add(CellError.error(rowNo, columnLetter, column.getField(), column.getHeader(),
                    "「" + rawText + "」不是一个数字", rawText));
            return null;
        }
    }

    /**
     * 整数列。🔴 建成年份额外判「四位」，因为列注册表上那条批注<b>承诺</b>了这件事
     * （「四位年份」）—— 一句写了却不生效的说明，比没写更坏：
     * 用户按它理解，系统按另一套判，而对不上的那一次不会报错，
     * 只会留下一行 {@code built_year = 89}（把建筑面积粘进来了）
     */
    private Integer parseInteger(QlzgCaseImportColumn column, Object value, int rowNo,
                                 String columnLetter, String rawText, List<CellError> errors) {
        BigDecimal decimal;
        try {
            decimal = new BigDecimal(String.valueOf(value));
        } catch (NumberFormatException e) {
            errors.add(CellError.error(rowNo, columnLetter, column.getField(), column.getHeader(),
                    "「" + rawText + "」不是一个整数", rawText));
            return null;
        }
        int result;
        try {
            result = decimal.intValueExact();
        } catch (ArithmeticException e) {
            errors.add(CellError.error(rowNo, columnLetter, column.getField(), column.getHeader(),
                    "「" + rawText + "」超出了整数的范围（是不是把别的列的值粘到这一列了？）", rawText));
            return null;
        }
        if (column == QlzgCaseImportColumn.BUILT_YEAR && (result < 1000 || result > 9999)) {
            errors.add(CellError.error(rowNo, columnLetter, column.getField(), column.getHeader(),
                    "建成年份要填四位数字（如 2015），收到的是「" + rawText + "」—— "
                            + "这一列填错不会报错也不会被别的地方拦住，它只是让「建成年代」"
                            + "那一项修正因子按一个不存在的年代去归段", rawText));
            return null;
        }
        return result;
    }

    /**
     * 把值落到 VO 上
     *
     * <p>🔴 手写一个 switch，不用反射按 {@code field} 名赋值：
     * 反射的话「哪个列能写进 VO」这件事在代码里就数不出来了，
     * 而 {@code QlzgCaseServiceImpl#buildRow} 的注释里写着同一条纪律
     * （「逐列赋值让『哪些列能写』这件事在代码里是数得出来的」）。
     *
     * <p>⚠️ {@link QlzgCaseImportColumn#LNG} / {@link QlzgCaseImportColumn#LAT} 不在这里 ——
     * 它们合成 {@code location} 一个 Map，由 {@link #parseLine} 处理。
     * 这是本枚举里唯一一处 {@code field} 与 VO 属性名不对应的地方。
     */
    private static void apply(QlzgCaseSaveReqVO reqVO, QlzgCaseImportColumn column, Object value) {
        switch (column) {
            case CITY_CODE -> reqVO.setCityCode((String) value);
            case DISTRICT_CODE -> reqVO.setDistrictCode((String) value);
            case COMMUNITY_NAME -> reqVO.setCommunityName((String) value);
            case ADDRESS -> reqVO.setAddress((String) value);
            case PURPOSE -> reqVO.setPurpose((String) value);
            case RIGHT_TYPE -> reqVO.setRightType((String) value);
            case TRANSACTION_DATE -> reqVO.setTransactionDate((LocalDate) value);
            case TRANSACTION_PRICE -> reqVO.setTransactionPrice((BigDecimal) value);
            case BUILDING_AREA -> reqVO.setBuildingArea((BigDecimal) value);
            case UNIT_PRICE -> reqVO.setUnitPrice((BigDecimal) value);
            case REAL_PRICE_RESTORED -> reqVO.setRealPriceRestored((BigDecimal) value);
            case RESTORE_REASON -> reqVO.setRestoreReason((String) value);
            case FLOOR_INFO -> reqVO.setFloorInfo((String) value);
            case ORIENTATION -> reqVO.setOrientation((String) value);
            case DECORATION -> reqVO.setDecoration((String) value);
            case BUILT_YEAR -> reqVO.setBuiltYear((Integer) value);
            case STRUCTURE -> reqVO.setStructure((String) value);
            case ORIGIN_URL -> reqVO.setOriginUrl((String) value);
            case REMARK -> reqVO.setRemark((String) value);
            // 🔴 这两列不走这里，见方法注释。列在 case 里是为了「加了一列却忘了接线」
            //    能在这个 switch 上被看见（switch on enum 缺分支时 IDE 会提示）
            case LNG, LAT -> throw new IllegalStateException("经纬度由 parseLine 合成 location");
            // 只读列压根进不到这里：mapHeaders 已经把它们挡在 columnOfIndex 之外
            case ID, SOURCE_TYPE, IS_VERIFIED, ENTERED_BY, ENTERED_AT, TENANT_SCOPE ->
                    throw new IllegalStateException("只读列不参与解析：" + column);
        }
    }

    /**
     * 两类<b>猜不到</b>的后果，落成行级警告
     *
     * <ol>
     *   <li>硬过滤列留空 → 这一行照样入库、台账里照样看得见，
     *       而<b>任何项目都召回不到它</b>，且没有一处会报错；</li>
     *   <li>小区名与坐落都留空 → {@code QlzgCaseFingerprint.of} 返回 {@code null}，
     *       于是这一行<b>永久免查重</b>：同一份文件导两次就是两份，
     *       而 R03「地名 / 小区名写错」也没有比对基准。</li>
     * </ol>
     *
     * <p>🔴 都是<b>警告</b>不是错误：留空在这两处都是合法的
     * （§1.4「未核实的手动案例不参与 AI 排序，但可被人工选用」），
     * 拦掉它等于替评估师做了一个他有权做的判断。
     */
    private static void warnOnSilentConsequences(ImportSheetReader.RawLine line,
                                                 HeaderMapping mapping, QlzgCaseSaveReqVO reqVO,
                                                 List<CellError> warnings) {
        for (QlzgCaseImportColumn column : QlzgCaseImportColumn.HARD_RECALL_FILTERS) {
            if (isBlank(reqVO, column)) {
                Integer index = mapping.indexOfColumn().get(column);
                warnings.add(CellError.warning(line.rowNo,
                        index != null ? ImportHeaderMapper.columnLetter(index) : null,
                        column.getField(), column.getHeader(),
                        "这一格留空了，本行照样入库，但它是召回的硬过滤条件之一 —— "
                                + "缺了它，任何项目都召回不到这一行，而台账里看不出区别",
                        null));
            }
        }
        boolean noCommunity = !StringUtils.hasText(reqVO.getCommunityName());
        boolean noAddress = !StringUtils.hasText(reqVO.getAddress());
        if (noCommunity && noAddress) {
            warnings.add(CellError.warning(line.rowNo, null, null, "小区名 / 坐落",
                    "小区名与坐落都留空了，本行照样入库，但算不出去重指纹 —— "
                            + "于是它永久免查重（同一份文件导两次就是两份），"
                            + "R03「地名 / 小区名写错」也没有比对基准",
                    null));
        }
    }

    private static boolean isBlank(QlzgCaseSaveReqVO reqVO, QlzgCaseImportColumn column) {
        return switch (column) {
            case CITY_CODE -> !StringUtils.hasText(reqVO.getCityCode());
            case PURPOSE -> !StringUtils.hasText(reqVO.getPurpose());
            case RIGHT_TYPE -> !StringUtils.hasText(reqVO.getRightType());
            default -> true;
        };
    }

    // ==================== 控件映射 ====================

    private static Map<QlzgCaseImportColumn, ImportWidget> buildWidgets() {
        Map<QlzgCaseImportColumn, ImportWidget> result =
                new EnumMap<>(QlzgCaseImportColumn.class);
        for (QlzgCaseImportColumn column : QlzgCaseImportColumn.writable()) {
            ImportWidget widget = new ImportWidget();
            widget.setField(column.getField());
            // 🔴 title 用列头文字：ImportCellReader 的报错文案里带的是这一列的展示名，
            //    填 field（{@code transactionPrice}）的话用户看到的是一个英文属性名
            widget.setTitle(column.getHeader());
            widget.setRequired(column.isRequiredColumn());
            switch (column.getDataType()) {
                case STRING -> widget.setType(WIDGET_TYPE_TEXT);
                case DATE -> {
                    widget.setType(WIDGET_TYPE_DATE);
                    widget.setDateType("date");
                }
                case DECIMAL -> {
                    widget.setType(WIDGET_TYPE_NUMBER);
                    widget.setPrecision(switch (column) {
                        case TRANSACTION_PRICE, BUILDING_AREA, UNIT_PRICE, REAL_PRICE_RESTORED ->
                                MONEY_SCALE;
                        // 🔴 经纬度不设精度，理由见 MONEY_SCALE 的注释
                        default -> null;
                    });
                }
                case INTEGER -> {
                    widget.setType(WIDGET_TYPE_NUMBER);
                    widget.setPrecision(0);
                }
            }
            result.put(column, widget);
        }
        return Map.copyOf(result);
    }

}
