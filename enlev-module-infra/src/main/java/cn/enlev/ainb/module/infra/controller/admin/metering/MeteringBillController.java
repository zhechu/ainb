package cn.enlev.ainb.module.infra.controller.admin.metering;

import cn.enlev.ainb.framework.apilog.core.annotation.ApiAccessLog;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.excel.core.util.ExcelUtils;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.MeteringBillRespVO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.service.metering.MeteringBillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.framework.apilog.core.enums.OperateTypeEnum.EXPORT;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.infra.service.metering.MeteringBillService.MAX_DIFF_ROWS;

/**
 * 计量对账（三合一账单）Controller —— §1.9 第五步那张页面
 *
 * <h3>🔴 只有两个端点，都不写数据</h3>
 * 一个查账单，一个导差异明细。没有任何「生成账单」「确认账单」「调整金额」的接口 ——
 * 账单是每次按流水与快照<b>重算</b>出来的（见 {@code MeteringBillService} 的类注释），
 * 存一份就有两个真相，而允许「调整」等于允许任何人改一份收费依据。
 * 真要改，改的是配额表里的单价，且只影响<b>之后</b>写下的流水。
 *
 * <h3>⚠️ 权限点是新造的 {@code infra:metering:query}</h3>
 * 账单页需要它才能出现在导航里：一个不持任何权限点的页面菜单对非超管<b>等于不存在</b>
 * （连路由都不会注册，敲 URL 落到 404，而本仓 404 的 HTTP 状态码是 200）。
 * 所以建菜单时必须<b>先建页面菜单、后建按钮</b>，且一律走
 * {@code POST /admin-api/system/menu/create} 或 Web「Web菜单」页 ——
 * 手写 INSERT {@code system_menu} 不会触发 {@code syncFromMenu}，
 * 承载行拿不到 {@code menu_id}，于是它被挡在导航集合外，授权照授、页面照样打不开。
 *
 * <p>🔴 导出<b>刻意不限流</b>，与四个宿主以及 {@code UserController} 的导出一致：
 * 限流器的 JSON 错误体会在前端正收 {@code blob} 的时候到达，
 * 用户拿到的是「一个扩展名为 xlsx、打开是乱码的文件」，比一个清楚的报错更难排查。
 * 它的上界是 {@link #MAX_DIFF_ROWS}，且超了会在文件名与响应头上标出来。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 计量对账")
@RestController
@RequestMapping("/infra/metering")
@Validated
public class MeteringBillController {

    @Resource
    private MeteringBillService meteringBillService;

    @GetMapping("/bill")
    @Operation(summary = "获得某个账期的三合一账单",
            description = "🔴 六行固定返回（存储量 / 下行流量 / 上行流量 / 格式转换 / 文字识别 / AI Token），"
                    + "没有用量的行也在，值为 0 —— 一个消失的行读起来像「这项没统计」。"
                    + "AI Token 那一行的数值不在本模块（依赖方向是 agent → infra），"
                    + "由前端另调 /agent/usage/summary 补齐，并把 totalComplete=false 显示出来。"
                    + "⚠️ amount 为 null 与为 0 是两件事：null = 未定价，0 = 明确定价为免费")
    @Parameter(name = "period", description = "账期，形如 2026-11", required = true, example = "2026-11")
    @PreAuthorize("@ss.hasPermission('infra:metering:query')")
    public CommonResult<MeteringBillRespVO> getBill(@RequestParam("period") String period) {
        return success(meteringBillService.getBill(period));
    }

    @GetMapping("/export-diff")
    @Operation(summary = "导出对账差异明细",
            description = "🔴 行集与账单上「下行流量」那一行【完全相同】，只是不聚合，"
                    + "所以导出的明细加起来必然等于页面显示的数 —— 对不上的话这一页就没有自证能力了。"
                    + "逐条给出 presign_id：谁签发的、签发给了谁、对象存储日志回填了多少字节、哪几条还是暂估。"
                    + "最多 " + MAX_DIFF_ROWS + " 条，超了在文件名与三个响应头上明确标出来")
    @Parameter(name = "period", description = "账期，形如 2026-11", required = true, example = "2026-11")
    @PreAuthorize("@ss.hasPermission('infra:metering:query')")
    @ApiAccessLog(operateType = EXPORT)
    public void exportDiff(@RequestParam("period") String period,
                           HttpServletResponse response) throws IOException {
        MeteringBillService.BillDiff diff = meteringBillService.getBillDiff(period);
        if (diff.truncated()) {
            // 🔴 响应头必须在 ExcelUtils.write【之前】设：write 会往输出流里写字节，
            //    一旦写了响应就提交了，之后再 setHeader 一声不响地失效
            response.setHeader("X-Export-Truncated", "true");
            response.setHeader("X-Export-Max-Rows", String.valueOf(MAX_DIFF_ROWS));
            response.setHeader("X-Export-Total", String.valueOf(diff.total()));
        }

        List<List<String>> head = new ArrayList<>(DIFF_COLUMNS.size());
        for (String column : DIFF_COLUMNS) {
            head.add(List.of(column));
        }
        List<List<Object>> data = new ArrayList<>(diff.rows().size());
        for (FileUsageLogDO row : diff.rows()) {
            data.add(toCells(row));
        }
        ExcelUtils.write(response, buildFilename(period, diff.truncated()), "对账差异明细", head, data);
    }

    /**
     * 差异明细的列清单
     *
     * <p>🔴 与 {@link #toCells} 的顺序<b>逐位对应</b>，两处一起改。
     * 抽成常量是为了让「表头有几列」与「一行有几格」在源码里挨着 ——
     * 对不上的表现是整份 Excel 每一列都错位一格，而 Excel 不会报错。
     *
     * <p>⚠️ 刻意<b>不含</b>单价与金额：这一份回答的是「这些字节是哪来的」，
     * 定价那一层由账单行的 {@code priceSnapshots} 回答（D10 ③ 的手工核算在那一层做）。
     * 两个问题混在一份表里，客户就得自己判断哪一列是权威的。
     */
    private static final List<String> DIFF_COLUMNS = List.of(
            "流水编号", "发生时间", "签发号", "计量方式", "动作",
            "签发人", "客户端", "用户编号", "业务类型", "业务编号", "文件编号",
            "意图字节", "对账字节", "出账字节", "请求编号");

    /**
     * 一行的格子。🔴 顺序必须与 {@link #DIFF_COLUMNS} 一致
     */
    private static List<Object> toCells(FileUsageLogDO row) {
        List<Object> cells = new ArrayList<>(DIFF_COLUMNS.size());
        cells.add(row.getId());
        cells.add(row.getCreateTime());
        cells.add(row.getPresignId());
        cells.add(meterKindName(row.getMeterKind()));
        cells.add(actionName(row.getAction()));
        cells.add(row.getCreator());
        cells.add(row.getClientType());
        cells.add(row.getUserId());
        cells.add(row.getBizType());
        cells.add(row.getBizId());
        cells.add(row.getFileId());
        cells.add(row.getBytes());
        cells.add(row.getActualBytes());
        // 🔴 出账字节 = 已对账的行读 actual_bytes，其余读 bytes。
        //    与 MeteringBillServiceImpl#rawBilledOf 同一个判据；抄第二份的理由是
        //    那个方法吃的是聚合分组（UsageBillGroup），这里吃的是单行，形状对不上。
        //    判据漂移由 MeteringBillServiceImplTest 与 FileUsageLogMapperBillTest 一起钉
        boolean reconciled = FileUsageMeterKindEnum.RECONCILED.getMeterKind().equals(row.getMeterKind());
        cells.add(reconciled && row.getActualBytes() != null ? row.getActualBytes() : row.getBytes());
        cells.add(row.getRequestId());
        return cells;
    }

    /**
     * 🔴 认不出来时原样回显，不兜底成某个合法取值：
     * 兜底会把一个脏值伪装成一个合法语义，而这一列正是客户判断
     * 「这笔是估算的还是确认的」的依据
     */
    private static String meterKindName(String meterKind) {
        FileUsageMeterKindEnum item = FileUsageMeterKindEnum.of(meterKind);
        return item != null ? item.getDescription() : meterKind;
    }

    private static String actionName(String action) {
        FileUsageActionEnum item = FileUsageActionEnum.of(action);
        return item != null ? item.getDescription() : action;
    }

    /**
     * 文件名。🔴 截断时把「前 N 条」写进<b>文件名本身</b>，不只是响应头
     *
     * <p>响应头是给程序的，文件名是给人的：客户把这份 Excel 转发给财务之后，
     * 财务看不到任何响应头，只会看到一份加起来对不上账单的明细 ——
     * 而「少半截」与「你们算错了」在纸面上是同一件事。
     */
    private static String buildFilename(String period, boolean truncated) {
        return truncated
                ? "对账差异明细_" + period + "_仅前" + MAX_DIFF_ROWS + "条.xlsx"
                : "对账差异明细_" + period + ".xlsx";
    }

}
