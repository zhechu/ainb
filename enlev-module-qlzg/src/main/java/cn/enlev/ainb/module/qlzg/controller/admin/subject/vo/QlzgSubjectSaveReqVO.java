package cn.enlev.ainb.module.qlzg.controller.admin.subject.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 评估标的 创建/修改 Request VO
 *
 * <h3>🔴 没有 {@code subjectType}：它由项目的品类决定，不接受前端传入</h3>
 * {@code qlzg_category.subject_type} 是 {@code NOT NULL}，列注释写的就是
 * 「对应 {@code qlzg_subject.subject_type} 枚举值」—— DDL 自己声明了这两列是同一个事实。
 * 而项目立项时品类已经定死了，所以一个项目下所有标的的类型是<b>推出来的</b>，不是填出来的。
 *
 * <p>让它可填的后果不是「填错了报错」，是<b>两套静默的错位</b>：
 * <ol>
 *   <li>{@code attrs} 的校验用的是<b>项目品类</b>的 {@code param_schema}，
 *       与 {@code subjectType} 无关。所以「按住宅品类立项、却建一个 DEVICE 标的」
 *       会把设备的 {@code model} / {@code manufacturer} 全判成
 *       「品类 schema 里没有这个属性」—— 用户看到的是一堆看不懂的属性名报错，
 *       而真正的问题是标的类型选错了，报错里一个字都没提。</li>
 *   <li>投影行带的是<b>项目品类</b>的 {@code category_code}，
 *       于是「本机构所有设备类标的」这个批量筛查（{@code selectListByAttrKey} 按品类过滤）
 *       会漏掉它 —— 而 {@code idx_type(subject_type)} 上那一行明明白白写着 DEVICE。
 *       两个索引给出两个答案，谁也不报错。</li>
 * </ol>
 * 服务端从品类取，这两种错位在结构上都不可能发生。代价是前端拿不到这个下拉框 ——
 * 而它本来就不该有这个下拉框。
 *
 * <h3>🔴 {@code attrs} 传 {@code null} 与传 {@code {}} 是两件不同的事</h3>
 * {@code null} = 不改（沿用库里已有的属性），{@code {}} = 清空成「一个属性都没填」。
 * 这个区分是<b>必需的</b>，不是 MP 字段策略的巧合：
 * 「只改标的名称、不动属性」是列表页行内编辑的常态，
 * 若把 {@code null} 也当成清空，改个名字就把建筑面积、土地面积、权属性质全抹了 ——
 * 而抹掉之后 R01 会判「面积缺失」，用户看到的是「我只改了个名字，怎么冒出来一堆复核问题」。
 *
 * <p>⚠️ 但由此推出：{@code updateById} 的 {@code NOT_NULL} 字段策略让本 VO
 * <b>无法把任何一列改成 SQL NULL</b>。清空属性走的是「写一个 {@code {}} 进去」，
 * 不是「写 NULL」，所以这条限制在这里不构成问题；
 * 真要写 NULL 得用 {@code LambdaUpdateWrapper.set(field, null)}，
 * 样板见 {@code QlzgClientServiceImpl#updateClient} 的清空分支。
 *
 * <h3>🔴 {@code ownershipFileIds} 会逐个校验「存在且本机构可见」</h3>
 * 它是弱引用（无外键、无级联），所以只能在 Service 里拦：
 * {@code QlzgSubjectServiceImpl#validateOwnershipFileIds} 走 {@code FileApi#getFileList}，
 * 对不上的编号<b>一次性全部</b>报成 {@code MATERIAL_FILE_NOT_VISIBLE}。
 * 不拦的表现是 R25「权属依据齐备」判过（列表非空），点开却 404 ——
 * 而 R25 对应的正是《资产评估法》第 25 条要评估师对其真实性负责的那一项。
 *
 * <p>🔴 与 {@code qlzg_material.file_id} <b>共用同一个方法与同一条错误码</b>，
 * 不另发一个：两处判据完全相同，分成两个码的结果是同一条规则有两个入口，
 * 将来放宽一边就会漂移 —— 而漂移的表现是「标的的权属附件填个假 id 能存、
 * 资料的 fileId 填个假 id 不能」。
 *
 * <p>⚠️ {@code null} 元素<b>不被静默过滤</b>，它会一起被报成「不存在」。
 * 过滤掉的话 {@code [null]} 就是一个非空的权属附件列表：R25 判过，而一份附件都没有。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估标的创建/修改 Request VO")
@Data
public class QlzgSubjectSaveReqVO {

    @Schema(description = "编号，创建时不传", example = "1")
    private Long id;

    @Schema(description = "所属项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "所属项目不能为空")
    private Long projectId;

    @Schema(description = "标的名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "XX市XX区XX路1号1幢101室")
    @NotBlank(message = "标的名称不能为空")
    @Size(max = 255, message = "标的名称不能超过 255 个字符")
    private String subjectName;

    @Schema(description = "多态属性，key 集合由品类的 param_schema（scope=SUBJECT_ATTR）决定。"
            + "传 null = 不改，传 {} = 清空")
    private Map<String, Object> attrs;

    @Schema(description = "权属证明文件 ID 列表 → R25", example = "[1,2]")
    private List<Long> ownershipFileIds;

    @Schema(description = "账面价值。资产基础法要用，与评估值差异较大时须在报告中说明", example = "1250000.00")
    @Digits(integer = 16, fraction = 2, message = "账面价值最多 16 位整数、2 位小数")
    private BigDecimal bookValue;

    @Schema(description = "一项目多标的时的顺序，留空按 0（同序时按编号升序）", example = "1")
    private Integer sort;

    @Schema(description = "机构自定义扩展字段，key 集合由 qlzg_field_def（entity_type=QLZG_SUBJECT）决定。"
            + "🔴 传 null = 本次不动这一块（更新时旧值保留）；传 {} = 全部清空。"
            + "与 attrs 是两回事：attrs 由平台品类 schema 定义、会进投影、被规则读到；"
            + "本字段由机构定义、永远不进投影、永远不被规则读",
            example = "{\"survey_weather\":\"晴\"}")
    private Map<String, Object> ext;

}
