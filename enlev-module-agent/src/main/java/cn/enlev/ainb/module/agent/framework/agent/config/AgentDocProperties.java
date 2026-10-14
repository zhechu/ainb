package cn.enlev.ainb.module.agent.framework.agent.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * AI 助手的文档语料配置
 *
 * <p>⚠️ 语料在<b>前端仓库</b>里（`enlev-ui-admin-vue3/docs/`），而两个仓库是独立的、
 * 没有共享产物。后端要找到它，只能靠路径推断。
 *
 * <p>🔴 <b>不能写死相对层数</b>：工作目录随启动方式变 ——
 * `mvn -pl enlev-server spring-boot:run` 下是 `ruoyi-vue-pro/enlev-server`，
 * IDE 里常是 `ruoyi-vue-pro`，打成 jar 部署又是另一回事。
 * 实测第一版写 `../enlev-ui-admin-vue3/docs` 就解析到了
 * `ruoyi-vue-pro/enlev-ui-admin-vue3/docs`（不存在）。
 * 所以默认走<b>向上查找</b>，找不到再回落到配置值。
 *
 * @author 走进新时代
 */
@ConfigurationProperties(prefix = "enlev.agent.doc")
@Validated
@Data
public class AgentDocProperties {

    /**
     * 文档根目录
     *
     * 留空时自动向上查找（推荐）。显式配置则直接使用，支持绝对路径 ——
     * 部署环境里语料多半不跟代码放一起，那时就得显式配。
     */
    private String rootPath;

    /**
     * 自动查找时的相对标记
     *
     * 从工作目录开始逐级向上，找到第一个存在 {@code <dir>/前端仓库名/docs} 的层级。
     */
    private String autoDetectMarker = "enlev-ui-admin-vue3/docs";

    /**
     * 向上查找的最大层数，防止一路找到磁盘根
     */
    private int autoDetectMaxDepth = 5;

    /**
     * 要同步的子目录
     *
     * 只收这两套手册：它们是写给<b>使用者</b>看的，质量高、含「常见坑」与「能力覆盖矩阵」。
     * 不收 `docs/` 下的设计方案与执行记录 —— 那些是写给开发者的，
     * 灌进去只会让 AI 回答问题时引用一堆内部决策过程，对用户没有意义。
     */
    private List<String> directories = List.of("form-design-guide", "permission-guide");

    /**
     * 内置知识库的名称，作为幂等键 —— 重复同步不会建出一堆同名知识库
     */
    private String knowledgeName = "平台产品手册（AI 助手内置）";

    /**
     * 召回数量
     *
     * 手册类语料给 5 条：太少答不全（一个问题的线索常散在两三篇里），
     * 太多会把不相干的段落塞进 prompt 稀释注意力。
     */
    private Integer topK = 5;

    /**
     * 相似度阈值
     *
     * 给得低一点。中文技术文档的向量相似度普遍不高，阈值卡太严会出现
     * 「文档里明明写了却召回不到」—— 那比多召回几条噪声糟糕得多。
     */
    private Double similarityThreshold = 0.2;

    /**
     * 切分策略
     *
     * 这批文档本身就是问答式结构，按 markdown 标题切分能让每段自成语义。
     */
    private String splitStrategy = "markdown_qa";

}
