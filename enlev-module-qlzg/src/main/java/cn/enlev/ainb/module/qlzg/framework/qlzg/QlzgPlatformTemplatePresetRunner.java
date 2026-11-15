package cn.enlev.ainb.module.qlzg.framework.qlzg;

import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateDO;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启动时补齐 §11.17.4 来源 ① 的那 <b>2 份</b>平台公共模板（住宅抵押的技术报告 / 结果报告）
 *
 * <h3>🔴 为什么是启动时补，而不是一个运维端点、也不是一条增量脚本</h3>
 * <ul>
 * <li><b>不能是脚本</b>：产物是 docx <b>字节</b>，而字节要进 {@code infra_file}
 *     与对象存储。SQL 里塞一段 base64 的话，它就成了「这个品类有哪些章节、哪些字段」的
 *     <b>第四份</b>拷贝（前三份是 {@code param_schema}、{@code section_schema} 与
 *     {@code QlzgPlatformTemplateFactory}），品类改字段清单它不跟着变，
 *     而它<b>不报错</b> —— 表现是新机构复制公共模板、发布时闸 B 报一串
 *     {@code MISSING_REQUIRED_FIELD}，排查方向会跑到闸 B 上去；</li>
 * <li><b>不该是端点</b>：那意味着「新机构能不能出第一份报告」取决于
 *     有没有人记得去点一个按钮。而 §11.17.4 来源 ③ 被 V5 标成
 *     🔴「这条路径要做得最顺 —— 大部分机构的真实需求是在你们模板上改个抬头」，
 *     这条路径的第一步就是有一份<b>能复制的</b>公共模板。</li>
 * </ul>
 *
 * <h3>🔴 幂等，所以每次启动都跑是安全的</h3>
 * {@code generatePlatformPresets} 见到某个（品类, 交付物类型）下已经有平台公共模板就<b>跳过</b>，
 * 不覆盖、不升版 —— 理由与「增量脚本只能往前走」同源：
 * 已经有机构在用的那份字节被换掉的话，他们下一份报告的版式会在
 * <b>没有任何人操作</b>的情况下变化。所以本 Runner 在稳态下的全部开销是
 * 「一次品类查询 + 每个品类两次存在性查询」。
 *
 * <p>⚠️ 有<b>一个</b>例外，见 {@code republishPresetWhenItLagsBehindTheCategory}：
 * 已存在的那一份<b>落后于今天的品类定义</b>时，会按当前工厂重出字节、发布成<b>新的一版</b>。
 * 判据是两条：① 闸 B ② 第二半（只有 {@code MISSING_RULE_DEMANDED_SECTION} 这一种）；
 * ② 行上的 {@code section_schema_version} 与品类当前那份不等 ——
 * 🔴 第 ② 条才是「章节树升了版本」这一类真正的出口，而<b>幂等键不含版本号</b>，
 * 少了它的话升级之后平台模板会永久冻在旧树上（无异常、无日志、前端只看到旧版）。
 * 那不是「换版式」，是修一个平台自己造的死角：
 * 平台模板对所有人只读，闸 B 每加一道判定、章节树每升一次版，
 * 旧的那一版就永久性地发不出来了，而复制它的机构会拿到一串指着自己 Word 的阻断项。
 * 这一步<b>不读对象存储</b>（判据的输入全是已装载的品类事实 + 模板行上的两个列），
 * 所以稳态开销没变。已发布的旧版本行一个字不动，钉着它的报告继续用旧版。
 * 🔴 重发会把当前版本号写回行上，所以第 ② 条<b>只命中一次</b>；
 * 稳态下两条都为假，本 Runner 仍然只是「查两次、跳过」。
 *
 * <h3>🔴 一个品类失败<b>不影响</b>其它品类，也<b>不影响</b>启动</h3>
 * 与 {@code StorageSnapshotJob#oneTenantFailureDoesNotStopTheOthers} 是同一条纪律。
 * 生成失败通常意味着品类的章节树不可用（{@code TEMPLATE_PLATFORM_GENERATE_FAILED}），
 * 那是<b>一个品类</b>的定义缺陷；让整个应用起不来的话，
 * 表现是「因为住宅品类配错了，所有机构连登录都登录不上」，
 * 而排查方向会整个跑到启动流程上去。
 *
 * <h3>⚠️ 🔴 生成的这两份<b>没有</b>经过 §17.4 要求的「顾问审版式」，而且<b>当前没有补上的路</b></h3>
 * {@code QlzgPlatformTemplateFactory} 出的是<b>最小可用</b>版式
 * （宋体正文 / 黑体标题 / 章节按 {@code section_schema} 排 / 页眉页脚带页码域），
 * 它能过平台自己的闸 B，但不是执业顾问审定过的排版。
 *
 * <p>🔴 别以为「顾问审完上传成一版」就行 —— <b>那条路不存在</b>：
 * {@code /parse}、{@code /save-mapping}、{@code /publish}、{@code /rollback}、{@code /update}、
 * {@code /delete} 六个入口全部先过 {@code validateEditable}，
 * 而它对 {@code tenant_id = 0} 的行一律抛 {@code TEMPLATE_PLATFORM_NOT_EDITABLE}
 * （这是刻意的：机构不能改平台模板，否则「公共模板」就不再是公共的）。
 * 所以今天要把审定稿落到平台名下，只能<b>改工厂</b> ——
 * 而工厂的输出是品类字段清单的一份派生，改它的排版等于让那个派生再漂一次。
 * 🔴 正确的补法是给平台侧开一条<b>带平台管理员权限判定</b>的上传入口
 * （不是放开 {@code validateEditable}），这条欠账如实记在这里，不声称已交付。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
public class QlzgPlatformTemplatePresetRunner implements ApplicationRunner {

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private QlzgTemplateDesignService templateDesignService;

    @Override
    public void run(ApplicationArguments args) {
        List<QlzgCategoryDO> categories;
        try {
            // 🔴 平台品类是 tenant_id = 0 的行，而 Runner 跑在【没有租户上下文】的时候
            //    （与 QlzgStartupAssertion 同一条处境）。不包一层的话
            //    categoryService 里的 getRequiredTenantId() 直接抛，应用起不来
            categories = TenantUtils.execute(QlzgTemplateDO.TENANT_ID_PLATFORM,
                    () -> categoryService.getVisibleCategoryList(true));
        } catch (Exception e) {
            log.error("[run][读平台品类清单失败，本次启动不生成公共模板。"
                    + "已存在的模板不受影响；修好之后重启一次即可补齐]", e);
            return;
        }
        for (QlzgCategoryDO category : categories) {
            String code = category.getCategoryCode();
            try {
                List<Long> created = templateDesignService.generatePlatformPresets(code);
                if (!created.isEmpty()) {
                    log.info("[run][品类({}) 生成了 {} 份平台公共模板：{}。"
                                    + "注意：§17.4 要求的「顾问审版式」还没有做，"
                                    + "这两份是最小可用版式]",
                            code, created.size(), created);
                }
            } catch (Exception e) {
                // 🔴 不重抛：一个品类的章节树配错不该让整个应用起不来，见类注释
                log.error("[run][品类({}) 的平台公共模板生成失败，跳过它继续下一个品类]", code, e);
            }
        }
    }

}
