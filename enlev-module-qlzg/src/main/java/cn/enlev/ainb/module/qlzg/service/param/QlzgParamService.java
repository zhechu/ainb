package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamConfirmPreviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;

import java.time.LocalDate;

/**
 * 评估参数库 Service
 *
 * <h3>🔴 本接口<b>没有</b>「新建平台级参数」这一项，也不会有</h3>
 * {@code qlzg_param.tenant_id} 可空，NULL = 平台级（政府发布的基准地价、准则给定的系数）。
 * 而 {@code QlzgParamMapper} 的写方法<b>不</b>关租户拦截，
 * 所以正常写路径落下来的 {@code tenant_id} 一律是当前租户 ——
 * <b>没有任何一条写路径能造出平台级参数</b>，它们只能由增量脚本或 DBA 灌。
 *
 * <p>这是刻意的，理由写在 {@code QlzgParamMapper} 的类注释里，一句话版本是：
 * 一行 {@code tenant_id IS NULL} 的参数会被<b>所有</b>机构的测算读到，
 * 而 R36 会判它「有依据」。让任何一个机构的评估师能造出这种行，
 * 等于让一份政府发布文件的权威性可以由私人录入产生。
 *
 * <p>⚠️ 于是「本机构要一套自己的口径」的正确做法是<b>新建一条机构内部参数</b>
 * （{@code source_type=ORG_INTERNAL}）：它在四维回退里以更高的<b>具体度</b>
 * 压过平台级那一条（{@code QlzgParamLookup#specificity}），不需要动平台行。
 * 这也是 {@code PARAM_PLATFORM_ROW_IMMUTABLE} 那句错误信息的正文。
 *
 * <h3>🔴 CRUD 的校验<b>不能</b>指望代码生成器</h3>
 * V5 §13.2① 写明生成器只有 {@code nullable} 这一档校验。
 * 本表要拦的六件事全是<b>跨字段</b>或<b>跨表</b>的，
 * 每一件拦不住的后果都是「存得进去、查不出来」的死行，
 * 而死行不报错：生效期倒挂、辖区码留空、辖区码不是 6 位国标码、
 * 三个值列全空、数值超出品类 schema 声明的范围、参数键没在任何品类的 schema 里声明过。
 * 逐条的处置与错误码见实现类。
 *
 * @author 走进新时代
 */
public interface QlzgParamService {

    /**
     * 四维回退查参（§11.3.1）：辖区 × 行业 × 时点 × 版本
     *
     * <h3>🔴 查不到<b>不抛异常</b>，返回一个 {@code param == null} 的结果</h3>
     * 「无参数」是一个<b>正常</b>的返回值，不是异常：
     * 引擎会为一个品类查十几个 key，其中某些是可选的
     * （{@code param_schema} 的 {@code required=false}），
     * 在这里抛的话调用方无法区分「这个 key 可选、没有就算了」与「这个 key 必须有、缺了就停」。
     * 🔴 判据在 {@code QlzgParamSchemaItem#mustBePresent()}，由调用方来判。
     *
     * <p>🔴 必查而查不到时，调用方落 {@code PARAM_NOT_FOUND_ANY_LEVEL}，
     * 并把 {@link QlzgParamLookup.Result#fallbackPath()} 原样作为它的第二个参数 ——
     * 那段文本说清了「试过哪些组合」，是评估师判断
     * 「参数库没录」还是「项目的辖区码填错了」的唯一线索。
     *
     * <h3>🔴 <b>绝不</b>给默认值</h3>
     * 「查不到就取 0 / 取 1.0 / 取上一个项目的值」这三种做法都会一路算进结果，
     * 而 {@code qlzg_calculation.output_snapshot} 里看不出它是补的 ——
     * 三年后翻档案，那个数的依据栏写着一条<b>不存在的</b>参数。
     * 这条纪律是 {@code PARAM_NOT_FOUND_ANY_LEVEL} 那句
     * 「系统不会给静默默认值」的正文。
     *
     * @param paramKey     参数键，<b>必填</b>。🔴 必须已在品类的 {@code param_schema}
     *                     （{@code scope=PARAM}）里声明过，否则抛
     *                     {@code PARAM_KEY_NOT_DECLARED} —— 它是一本开放字典，
     *                     拼错一个字母得到的是空集而不是报错
     * @param categoryCode 品类码，<b>必填</b>。🔴 必填的理由不是「查参一定要品类」，
     *                     而是<b>没有品类就没有 {@code param_schema} 可以校验 key</b>，
     *                     于是「key 打错了」会退化成「查不到参数」。
     *                     品类本身由 {@code QlzgCategoryService} 校验存在与启用
     * @param regionCode   辖区码（国标 6 位），可空 —— 空或非法时只查全国那一级，
     *                     而这件事会写在 {@code fallbackPath} 里
     * @param industryCode 行业码，可空（空 = 只查全行业那一半）
     * @param baseDate     报告基准日，可空。🔴 空表示<b>时点维度不参与</b>
     *                     （项目还没定基准日），<b>不是</b>「查不到」——
     *                     结果里的 {@code baseDateApplied} 与 {@code fallbackPath}
     *                     都会说出来，界面上必须与「参数库没录」分开显示
     */
    QlzgParamLookup.Result lookupParam(String paramKey, String categoryCode, String regionCode,
                                       String industryCode, LocalDate baseDate);

    /**
     * 新建一条<b>机构内部</b>参数
     *
     * <p>🔴 {@code tenant_id} 由租户拦截器自动填，VO 上<b>没有</b>这个字段 ——
     * 收到就说明有人在伪造平台级参数（见类注释）。
     *
     * @return 编号
     */
    Long createParam(QlzgParamSaveReqVO reqVO);

    /**
     * 修改一条参数
     *
     * <p>🔴 平台级参数（{@code tenant_id IS NULL}）一律拒，落
     * {@code PARAM_PLATFORM_ROW_IMMUTABLE}。
     * 拒绝的依据来自 {@code QlzgParamMapper#selectVisibleById}：
     * 走 {@code updateById} 的话拦截器拼的 {@code tenant_id = 当前租户}
     * 会让它<b>静默影响 0 行</b> —— 接口返回成功、界面上的值没变，
     * 而评估师会以为自己改过了，接着用旧值出稿。
     *
     * <p>⚠️ 改一条已被口径快照引用的参数是<b>允许</b>的（与删除不同）：
     * 快照冻的是值，不跟着活表变，这正是 §11.3.2 要的
     * 「之后 {@code qlzg_param} 怎么改都不影响已出稿的报告」。
     */
    void updateParam(QlzgParamSaveReqVO reqVO);

    /**
     * 删除一条参数
     *
     * <p>🔴 两道闸：平台级不可删（{@code PARAM_PLATFORM_ROW_IMMUTABLE}），
     * 被口径快照引用过不可删（{@code PARAM_REFERENCED_BY_SNAPSHOT}）。
     * 后者是因为 {@code qlzg_param_snapshot.param_id} 指着它，
     * 删掉之后那份档案就追不回取值来源 ——
     * 而「要停用请把状态改成停用」是<b>保留行、退出回退</b>，两者效果对测算是一样的，
     * 对档案完全不一样。
     */
    void deleteParam(Long id);

    /**
     * 取一条参数，平台级也<b>看得见</b>
     *
     * <p>🔴 走 {@code selectVisibleById}，不是 {@code selectById}：
     * 详情页对一条政府发布的基准地价返回 {@code PARAM_NOT_EXISTS}、
     * 而台账里那一行明明在，是本表最容易报成「数据不一致」的一种表现。
     */
    QlzgParamDO getParam(Long id);

    /**
     * 校验参数存在且本租户可见，返回那一行
     *
     * <p>🔴 与 {@link #getParam} 分开是本仓的惯例：{@code getXxx} 是给控制器读的，
     * {@code validateXxxExists} 是给别的 Service 做前置校验的，
     * 后者抛的错误码指「你传的这个编号不对」，前者指「查不到这一行」。
     */
    QlzgParamDO validateParamExists(Long id);

    /**
     * 参数台账分页
     *
     * <p>🔴 必须走 {@code QlzgParamMapper#selectVisiblePage}：
     * 直接用 {@code selectPage} 的话平台级参数<b>一条也看不见</b>，
     * 而它们在四维回退里是参与命中的 —— 表现是
     * 「测算用了一个参数，参数库里搜不到它」，最容易被报成「数据丢了」。
     */
    PageResult<QlzgParamDO> getParamPage(QlzgParamPageReqVO reqVO);

    /**
     * 参数确认闸（§11.3.3，HITL 第 ① 闸）的<b>预览</b>：本次测算要用哪些参数、
     * 各命中了什么值、依据是什么、走了哪条回退路径
     *
     * <h3>🔴 这是<b>只读</b>的，它不冻任何东西</h3>
     * 冻结发生在<b>创建测算</b>的那个事务里（{@code QlzgParamSnapshotService#freeze}），
     * 而测算引擎是 I3-c 的交付物。所以 I3-b 期本页能打开、能看、
     * 但「确认并测算」那个按钮的后端还不存在 ——
     * 🔴 这是<b>如实记录的缺口</b>，不是漏做：
     * {@code qlzg_calculation} 的 {@code output_snapshot} 与 {@code engine_version}
     * 两列都是 NOT NULL，没有引擎就写不出一行合法的测算。
     *
     * <p>⚠️ 也<b>不要</b>为了让按钮能用而开一个「只确认、不测算」的写接口：
     * 那会造出 {@code calculation_id IS NULL} 的快照行，
     * 而它是一次<b>没人负责的确认</b>（理由写在 {@code QlzgParamSnapshotService} 的类注释里）。
     *
     * @param subjectId 标的编号，<b>必填</b>：品类与基准日取自它所属的项目，
     *                  辖区码取自它的 {@code attrs.district_code}
     */
    QlzgParamConfirmPreviewRespVO previewConfirmation(Long subjectId);

}
