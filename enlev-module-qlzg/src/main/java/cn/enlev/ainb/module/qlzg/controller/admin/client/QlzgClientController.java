package cn.enlev.ainb.module.qlzg.controller.admin.client;

import cn.enlev.ainb.framework.apilog.core.annotation.ApiAccessLog;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.desensitize.core.base.util.DesensitizeUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.client.QlzgClientDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgClientTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.Column;
import cn.enlev.ainb.module.qlzg.service.client.QlzgClientService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.apilog.core.enums.OperateTypeEnum.EXPORT;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CLIENT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.MAX_EXPORT_ROWS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.applyExportPaging;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.column;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.dateTime;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.yesNo;

/**
 * 委托方 Controller
 *
 * <h3>🔴 没有「查看明文身份证号 / 手机号」的接口</h3>
 * 一个只有 {@code @PreAuthorize} 的明文接口回答的是「谁能看」，
 * 而《个人信息保护法》第五十一条要的是「谁能看」<b>加上</b>「谁在什么时候、为哪个项目看过」。
 * 后者需要一条独立的访问审计，那是另一件事，不该顺手塞进 CRUD ——
 * 塞进来的结果通常是一个没人看的日志表，而「有审计」这个说法会一直挂着。
 * 所以 MVP 期这两列<b>只有脱敏形态</b>：列表与详情都是
 * {@code 110101********12} / {@code 138****5678}。
 *
 * <p>🔴 由此推出 {@link QlzgClientSaveReqVO} 的三态约定：
 * 编辑表单拿不到明文，所以「框是空的」必须能区分「本来就没有」和「有但不给你看」。
 *
 * <h3>🔴 没有 simple-list</h3>
 * 委托方是会上万行的主数据，一次性拉全量给下拉框是不行的。
 * 立项表单里的委托方选择器走 {@code /page} + {@code clientName} 模糊搜索，
 * 这与 {@code infra_bill_template} 那种只有几十行的配置数据不是一个量级。
 *
 * <h3>🔴 导出必须<b>显式</b>调一次脱敏，序列化那一道挡不住它</h3>
 * {@code @IdCardDesensitize} / {@code @MobileDesensitize} 里嵌的是
 * {@code @JsonSerialize(using = StringDesensitizeSerializer.class)}，
 * 所以脱敏发生在 <b>Jackson 写响应体的那一刻</b>。而 Excel 导出<b>不经过 Jackson</b> ——
 * fastexcel 直接反射读字段值，读到的是 {@code EncryptTypeHandler} 解密后的<b>明文</b>。
 * 于是「界面上是 {@code 330106**********34}、导出来的表里是完整身份证号」，
 * 而且比抓包严重得多：抓包要一次一个请求、还得有权限，导出是点一下拿到全库。
 *
 * <p>所以 {@link #exportClientList} 在写 Excel 之前调
 * {@link DesensitizeUtils#desensitizeAll}，它<b>读的就是 RespVO 上那两个注解</b> ——
 * 「哪些字段敏感、按什么规则打码」这件事只有一份定义。
 * 换成一份字段名清单的话，那是第二份拷贝，而它漂移时<b>没有任何测试会红</b>。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 委托方")
@RestController
@RequestMapping("/qlzg/client")
@Validated
public class QlzgClientController {

    @Resource
    private QlzgClientService clientService;

    @Resource
    private QlzgExtColumnExporter extColumnExporter;

    /**
     * 委托方台账的<b>静态列</b>，扩展字段列由导出器追加在其后。
     *
     * <p>🔴 {@code idCardNo} 与 {@code contactMobile} 这两列<b>能</b>出现在这里，
     * 前提是写 Excel 之前调过 {@link DesensitizeUtils#desensitizeAll}。
     * 顺序反了（先导后脱敏、或者忘了脱敏）编译期与运行期都不会报错，
     * 表现只是一份 Excel 里躺着全库的明文身份证号 —— 见类注释那一段。
     */
    private static final List<Column<QlzgClientRespVO>> EXPORT_COLUMNS = List.of(
            column("委托方名称", QlzgClientRespVO::getClientName),
            column("委托方类型", QlzgClientRespVO::getClientTypeDescription),
            column("统一社会信用代码", QlzgClientRespVO::getUnifiedSocialCreditCode),
            column("身份证号", QlzgClientRespVO::getIdCardNo),
            column("联系人", QlzgClientRespVO::getContactName),
            column("联系电话", QlzgClientRespVO::getContactMobile),
            column("联系地址", QlzgClientRespVO::getAddress),
            column("是否报告使用人", vo -> yesNo(vo.getIsReportUser())),
            column("备注", QlzgClientRespVO::getRemark),
            column("创建时间", vo -> dateTime(vo.getCreateTime()))
    );

    @PostMapping("/create")
    @Operation(summary = "创建委托方")
    @PreAuthorize("@ss.hasPermission('qlzg:client:create')")
    public CommonResult<Long> createClient(@Valid @RequestBody QlzgClientSaveReqVO reqVO) {
        return success(clientService.createClient(reqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新委托方",
            description = "身份证号与联系电话走三态：不传该键 = 不改，传空串 = 清空，传值 = 覆盖")
    @PreAuthorize("@ss.hasPermission('qlzg:client:update')")
    public CommonResult<Boolean> updateClient(@Valid @RequestBody QlzgClientSaveReqVO reqVO) {
        clientService.updateClient(reqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除委托方", description = "名下还有评估项目（含已作废）时不允许删除")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('qlzg:client:delete')")
    public CommonResult<Boolean> deleteClient(@RequestParam("id") Long id) {
        clientService.deleteClient(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得委托方", description = "身份证号与联系电话是脱敏形态")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('qlzg:client:query')")
    public CommonResult<QlzgClientRespVO> getClient(@RequestParam("id") Long id) {
        QlzgClientDO client = clientService.getClient(id);
        if (client == null) {
            throw exception(CLIENT_NOT_EXISTS);
        }
        return success(toRespVOList(List.of(client)).get(0));
    }

    @GetMapping("/page")
    @Operation(summary = "获得委托方分页",
            description = "🔴 不支持按身份证号 / 手机号筛选：这两列是列级加密的，密文之间没有前缀关系，"
                    + "模糊匹配永远查不到，返回的会是一个空列表而不是一个报错")
    @PreAuthorize("@ss.hasPermission('qlzg:client:query')")
    public CommonResult<PageResult<QlzgClientRespVO>> getClientPage(@Valid QlzgClientPageReqVO reqVO) {
        PageResult<QlzgClientDO> pageResult = clientService.getClientPage(reqVO);
        return success(new PageResult<>(toRespVOList(pageResult.getList()), pageResult.getTotal()));
    }

    @GetMapping("/export-excel")
    @Operation(summary = "导出委托方台账",
            description = "🔴 身份证号与联系电话是【脱敏形态】：导出不经过 Jackson，"
                    + "所以这里显式调一次 DesensitizeUtils，读的仍是 RespVO 上那两个注解。"
                    + "支持导当前页或全部；全部最多 " + MAX_EXPORT_ROWS + " 条，"
                    + "超了会在文件名与响应头上明确标出来，而不是静默截断")
    @PreAuthorize("@ss.hasPermission('qlzg:client:query')")
    @ApiAccessLog(operateType = EXPORT)
    public void exportClientList(@Valid QlzgClientPageReqVO reqVO,
                                 @RequestParam(value = "currentPage", defaultValue = "false")
                                 boolean currentPage,
                                 HttpServletResponse response) throws IOException {
        applyExportPaging(reqVO, currentPage);
        PageResult<QlzgClientDO> pageResult = clientService.getClientPage(reqVO);
        List<QlzgClientRespVO> rows = toRespVOList(pageResult.getList());
        // 🔴 这一句的位置就是「导出会不会泄明文」的全部差别，见类注释。
        //    刻意放在装配【之后】、write【之前】：装配造的是一批新对象，
        //    在它之前脱敏等于脱敏了一份随后被丢掉的东西
        DesensitizeUtils.desensitizeAll(rows);
        extColumnExporter.write(response, "委托方台账",
                QlzgEntityTypeEnum.CLIENT.getType(), EXPORT_COLUMNS, rows,
                pageResult.getTotal(), currentPage, reqVO.getPageNo(), QlzgClientRespVO::getExt);
    }

    // ==================== 装配 ====================

    /**
     * 🔴 详情、分页与<b>导出</b>共用这一个装配方法，理由与 {@code QlzgProjectController#toRespVOList}
     * 相同：两份装配一定会漂，而漂移<b>不报错</b>
     *
     * <p>本 VO 没有任何需要额外查询的展示字段（委托方名称就在行上，脱敏由 Jackson
     * 在序列化那一步做，见 {@link QlzgClientRespVO} 的类注释），
     * 所以这个循环只做两件不需要查库的事：把 {@code extJson} 搬到 {@code ext}，
     * 以及把 {@code clientType} 翻成中文描述。
     *
     * <p>🔴 {@code extJson → ext} 这一步<b>不能</b>靠 {@code BeanUtils.toBean} 的整体转换完成：
     * 两个字段刻意不同名（理由见 {@code QlzgClientDO#extJson}），
     * 于是原先那句 {@code BeanUtils.toBean(pageResult, QlzgClientRespVO.class)}
     * 的整体转换搬不过去 —— 它会安静地少一个字段，
     * 表现是列表页的扩展字段区块<b>永远空白</b>，而详情页有值。
     */
    private List<QlzgClientRespVO> toRespVOList(List<QlzgClientDO> list) {
        if (list == null || list.isEmpty()) {
            return new ArrayList<>();
        }
        List<QlzgClientRespVO> result = new ArrayList<>(list.size());
        for (QlzgClientDO client : list) {
            QlzgClientRespVO respVO = BeanUtils.toBean(client, QlzgClientRespVO.class);
            QlzgClientTypeEnum typeEnum = QlzgClientTypeEnum.of(client.getClientType());
            respVO.setClientTypeDescription(
                    typeEnum != null ? typeEnum.getDescription() : client.getClientType());
            // 🔴 库里是 NULL 时补成 {}：前端按字段定义清单渲染扩展字段区块，
            //    拿到 null 要么整块不显示、要么每一处取值都得先判空 —— 两者都不报错
            respVO.setExt(client.getExtJson() != null ? client.getExtJson() : Map.of());
            result.add(respVO);
        }
        return result;
    }

}
