package cn.enlev.ainb.module.qlzg.controller.admin.subject.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 评估标的 Response VO
 *
 * <h3>🔴 {@code attrs} 与 {@code attrViews} 两份都返回，不是冗余</h3>
 * 它们的消费方不同，而<b>只给一份的话另一份会在前端被重新实现一遍</b>：
 * <ul>
 *   <li>{@link #attrs} 给<b>编辑表单</b>：表单要能原样回传，所以必须是<b>未渲染的原始值</b>
 *       （{@code usable_area_ratio} 是 {@code 0.075} 不是 {@code 7.5}，
 *       {@code land_expiry_date} 是 {@code "2076-10-30"} 不是 {@code 2076年10月30日}）。
 *       拿渲染后的文本回填表单，再提交一次就把文本当成属性值存进去了。</li>
 *   <li>{@link #attrViews} 给<b>详情展示与导出</b>：要 label、单位、以及按类型渲染好的文本。</li>
 * </ul>
 *
 * <p>🔴 {@code attrViews} 由服务端渲染，最关键的一条理由是<b>百分数的换算只能有一个实现</b>。
 * 脚本 06 里四个 {@code unit='%'} 的属性存的都是<b>分数</b>（{@code 0.075} 表示 7.5%），
 * 展示要 {@code ×100}。这件事交给前端的话，Web 端与移动端各写一遍，
 * 而漏写的那一端显示成「0.075 %」—— 值是对的、单位是错的，
 * <b>不报错</b>，直到评估师把 0.075 抄进报告、被同事看出来。
 * 与 {@code statusDescription} 不由前端字典渲染是同一条纪律。
 *
 * <h3>🔴 {@code attrViews} 会包含 schema 已经不认的键，排在最后</h3>
 * 品类的 {@code param_schema} 是会变的（脚本重跑、机构调整）。
 * 若只渲染「schema 里有的键」，一个被删掉的属性就在详情页<b>消失</b>了 ——
 * 而它的值还在 {@code attrs} 里、还在参与已经出过的报告。
 * 「界面上看不到、但数据在」是最坏的一种不一致，所以装配走两趟：
 * 第一趟按 <b>schema 顺序</b>渲染 attrs 里有的键，第二趟把剩下的孤儿键追加到末尾，
 * {@code label} 退回 key 本身、{@code type} 为 null
 * （前端据此显示成一个「品类已不再定义此属性」的标记）。
 *
 * <p>🔴 顺序必须由 schema 决定，<b>不能</b>沿用 {@code attrs} 的迭代顺序：
 * MySQL 的 {@code json} 列在存储时会规范化并<b>重排</b>对象键（先按键长、再按字节序），
 * 所以「落库前的顺序」在读回来时已经不存在了。沿用它的表现是
 * 「建筑面积」排在「土地面积」前面，而且顺序取决于键名长度 —— 改一个 key 名就重排一次。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估标的 Response VO")
@Data
public class QlzgSubjectRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "所属项目编号", example = "1024")
    private Long projectId;

    @Schema(description = "所属项目编号（展示用）", example = "QLZG-2026-0001")
    private String projectNo;

    @Schema(description = "所属项目名称（展示用）", example = "XX银行住宅抵押评估")
    private String projectName;

    @Schema(description = "标的名称", example = "XX市XX区XX路1号1幢101室")
    private String subjectName;

    @Schema(description = "标的类型，见 QlzgSubjectTypeEnum", example = "REAL_ESTATE")
    private String subjectType;

    @Schema(description = "标的类型中文名", example = "房地产")
    private String subjectTypeDescription;

    @Schema(description = "🔴 多态属性原始值，供编辑表单回填，不要直接展示")
    private Map<String, Object> attrs;

    @Schema(description = "🔴 属性展示视图，顺序按品类 schema 排（不是 attrs 的存储顺序，"
            + "MySQL 的 json 列会重排键），schema 里已不存在的键排在最后")
    private List<AttrView> attrViews;

    @Schema(description = "权属证明文件 ID 列表 → R25。🔴 给编辑表单回填用，展示请用 ownershipFiles",
            example = "[1,2]")
    private List<Long> ownershipFileIds;

    @Schema(description = "🔴 权属证明文件的展示视图。顺序跟着 ownershipFileIds 走，"
            + "已经取不到的文件【仍然占一个位置】（missing = true），不跳过")
    private List<OwnershipFile> ownershipFiles;

    @Schema(description = "账面价值", example = "1250000.00")
    private BigDecimal bookValue;

    @Schema(description = "一项目多标的时的顺序", example = "1")
    private Integer sort;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "机构自定义扩展字段的<b>原始值</b>。🔴 与 attrs 是两回事：attrs 有 attrViews "
            + "给出渲染好的展示文本（因为它要进报告正文），ext 没有 —— 它的显示名与可选值"
            + "从 GET /qlzg/field-def/list 取，渲染顺序也按那份清单的 sort 排"
            + "（ext_json 是 MySQL 的 json 列，存储时会重排键序）。库里没有值时是 {}，不是 null",
            example = "{\"survey_weather\":\"晴\"}")
    private Map<String, Object> ext;

    /**
     * 一份权属证明文件的展示视图
     *
     * <p>🔴 {@code missing = true} 的行<b>必须渲染出来</b>，不能过滤掉：
     * 保存时会校验 {@code fileId} 存在且本机构可见，但那是<b>保存那一刻</b>的事实 ——
     * 文件之后可能被删掉（{@code infra_file} 是逻辑删除，而这里读到的是「查不到」）。
     * 跳过的话界面上显示「权属附件 2 份」，而列表里其实存着 3 个 id，
     * 少的那一份正是 R25「权属依据齐备」要核的那一份 —— 而 R25 判的是 id 列表非空，
     * 所以它照样判过。<b>「取不到」这件事只有前端能告诉用户，服务端已经不报错了。</b>
     *
     * <p>🔴 与 {@code QlzgProjectRespVO.Appraiser} 是同一条约定（查不到也占位、不跳过），
     * 理由也一样：跳过会让「第二份附件没了」表现成「附件整体上移一位」。
     */
    @Schema(description = "权属证明文件的展示视图")
    @Data
    public static class OwnershipFile {

        @Schema(description = "文件编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "8192")
        private Long fileId;

        @Schema(description = "文件名。🔴 missing = true 时为 null", example = "不动产权证.pdf")
        private String fileName;

        @Schema(description = "字节数。🔴 missing = true 时为 null", example = "1048576")
        private Long fileSize;

        @Schema(description = "🔴 true = 这个编号在 infra_file 里查不到（已删除，或不属于本机构）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
        private Boolean missing;

    }

    /**
     * 一个属性的展示视图
     *
     * <p>🔴 只有 {@code valueText}，<b>没有</b> {@code value}：
     * 展示层拿到两个值就一定会用错那个（原始值是分数、是 ISO 日期、是 {@code{lng,lat}}），
     * 而「用错」的表现是不报错。原始值在 {@link QlzgSubjectRespVO#attrs} 里，
     * 那一份是给表单的，两个消费方各拿各的。
     */
    @Schema(description = "标的属性的展示视图")
    @Data
    public static class AttrView {

        @Schema(description = "属性 key", example = "usable_area_ratio")
        private String key;

        @Schema(description = "显示名。🔴 品类 schema 里已经没有这一项时退回 key 本身", example = "得房率")
        private String label;

        @Schema(description = "值类型，见 QlzgParamTypeEnum。🔴 schema 里已无此项时为 null", example = "DECIMAL")
        private String type;

        @Schema(description = "单位。🔴 与 valueText 分开给：renderNumber 对 unit='%' 的属性"
                + "只出数字（0.075 → \"7.5\"），带上单位会变成 \"7.5%%\"。"
                + "所以拼接是展示层的事，Web 端与导出各自拼一次", example = "%")
        private String unit;

        @Schema(description = "渲染好的展示文本。🔴 不含单位，见 unit 的说明；"
                + "0.075 这样的分数已按 unit='%' 换算成 7.5", example = "7.5")
        private String valueText;

    }

}
