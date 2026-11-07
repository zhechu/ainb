package cn.enlev.ainb.module.qlzg.enums;

import java.util.Objects;

/**
 * 复核档位 —— ENFORCE 强制 / ADVISORY 提示 / OFF 关闭
 *
 * <h3>🔴 本枚举是「三档」的<b>唯一</b>权威，两个宿主共用</h3>
 * {@code qlzg_project.review_mode}（项目级，可空 = 继承机构级）与
 * {@code qlzg_report.review_mode} / {@code review_mode_effective}（报告级）
 * 用的是同一组取值。I1 把项目那一列按 {@code String} 存了，
 * 而 I4 起报告侧要<b>解析三级配置</b>并据此派生 {@code gate_c_bypassed} ——
 * 派生一旦落在 {@code String} 上，就会变成
 * {@code "OFF".equals(x) || "off".equals(x) || ...} 这种手写比较，
 * 而少写一个分支的后果是<b>静默地多拦一道闸</b>（评估师按机构制度降级了，
 * 报告却仍要求 BLOCK 清零），报错信息还指着复核规则。
 *
 * <h3>🔴 {@code review_mode_effective} 是「解析结果」，不是「配置项」</h3>
 * §11.9.2.3 的三级配置是 机构 → 项目 → 报告，报告创建时解析一次、
 * <b>之后永不随配置变更而变</b>。
 * 理由是执业留痕：报告交出去之后机构把档位从 ENFORCE 改成 ADVISORY，
 * 那份已交的报告<b>仍然</b>是按 ENFORCE 过的闸 —— 反过来才是事故：
 * 质询现场问「这份报告过没过机器复核」，答案会随机构今天的配置漂移。
 *
 * <h3>🔴 ADVISORY 与 OFF 都把 {@code gate_c_bypassed} 置 1，两者<b>不</b>合并</h3>
 * {@code ADVISORY} = 规则照跑、BLOCK 照报，但<b>不拦</b>出稿（评估师看着清单自己决定）；
 * {@code OFF} = 规则<b>不跑</b>。
 * 差别在「有没有留下机器复核的记录」，而 {@code gate_c_bypassed} 回答的是另一个问题
 * （「这份报告是不是走了非强制通道」），所以两档在它上面同为真。
 * 🔴 合并这两档的后果：ADVISORY 的报告在归档里看起来与 OFF 的一样「没有复核记录」，
 * 而它其实有 —— 那是一批<b>被浪费掉</b>的复核结果，也是 I26 调档位时的唯一依据。
 *
 * <h3>🔴 OFF 必须配 {@code review_waiver_id}，否则抛 {@code REVIEW_OFF_UNTRACED}</h3>
 * 那是 {@code reviewWaiverService.requireTraced()} 的断言依据（I5 交付）。
 * I4 只负责把 {@code reviewModeEffective} 与 {@code reviewWaiverId} 两列一起写下来，
 * 断言本身在 I5 —— 但<b>列必须在 I4 就写</b>：
 * 等 I5 再补，已经产出的那批 OFF 报告就永久缺了留痕，而缺留痕不报错。
 *
 * @author 走进新时代
 */
public enum QlzgReviewModeEnum {

    /**
     * 强制复核：BLOCK 未清零不允许定稿（闸 C 真正拦人的一档）
     */
    ENFORCE("ENFORCE", "强制复核"),

    /**
     * 提示复核：规则照跑、BLOCK 照报，但不拦出稿
     */
    ADVISORY("ADVISORY", "提示复核"),

    /**
     * 关闭复核：规则不跑。🔴 必须留痕（{@code review_waiver_id}）
     */
    OFF("OFF", "关闭复核");

    /**
     * 🔴 三级配置<b>全都没给</b>时的答案：{@link #ADVISORY}
     *
     * <p>🔴 与 {@code qlzg_org_review_config.review_mode} 的
     * {@code NOT NULL DEFAULT 'ADVISORY'} 是同一个事实的两份拷贝，必须同改。
     * 单独留一个常量而不是在 {@link #of} 里写字面量，是为了让
     * 「平台默认档位」这件事在代码里<b>只有一个名字</b> ——
     * 它是 §11.9.2 里最容易被误改成 ENFORCE 的一处（直觉上「法定报告当然要强复核」），
     * 而改错的后果见 {@link #of} 的注释。
     */
    public static final QlzgReviewModeEnum PLATFORM_DEFAULT = ADVISORY;

    private final String mode;

    /**
     * 中文名。🔴 与 {@code QlzgLawDomainEnum} / {@code QlzgRuleSeverityEnum} 同一条分工：
     * 档位取值由后端下发、中文名也由后端下发，前端<b>不再自己映射一份</b> ——
     * 两份映射漂开的表现是「配置页写着『提示复核』、报告页那条黄条写着『仅提示』」，
     * 而用户会以为是两档不同的东西
     */
    private final String description;

    QlzgReviewModeEnum(String mode, String description) {
        this.mode = mode;
        this.description = description;
    }

    public String getMode() {
        return mode;
    }

    public String getDescription() {
        return description;
    }

    /**
     * 是否走「非强制通道」→ {@code qlzg_report.gate_c_bypassed}
     *
     * <p>🔴 只有 {@link #ENFORCE} 是强制通道，其余两档都置 1。
     * 写成 {@code this != ENFORCE} 而不是 {@code this == ADVISORY || this == OFF}：
     * 前者在<b>新增第四档</b>时会把新档默认归到「非强制」，那是对的
     * （新档位不该悄悄获得拦人的权力）；后者会让新档<b>默认强制</b>，
     * 于是机构配了一个新档位之后报告突然定不了稿，而没有任何人改过闸 C。
     */
    public boolean bypassesGateC() {
        return this != ENFORCE;
    }

    /**
     * 是否仍然产出复核记录（规则跑不跑）
     *
     * <p>🔴 与 {@link #bypassesGateC()} <b>不是</b>同一件事的两种说法：
     * ADVISORY 跑规则但不拦，OFF 既不跑也不拦。
     * 消费者不同：前者决定 {@code gate_c_bypassed}，
     * 后者决定 I5 要不要真的调求值器。
     */
    public boolean runsRules() {
        return this != OFF;
    }

    /**
     * 按取值取枚举
     *
     * <p>🔴🔴 <b>两种「取不到」的答案刻意不同</b>，这不是含糊，是两种不同的情况：
     * <ul>
     * <li>{@code null} 或空白 = <b>没有配置</b> → 回落 {@link #PLATFORM_DEFAULT}（ADVISORY）；</li>
     * <li>非空但不认识（错字、旧版本残留） = <b>配置坏了</b> → 回落 {@link #ENFORCE}。</li>
     * </ul>
     *
     * <p>🔴 「没有配置」必须回落 ADVISORY，这是 §11.9.2 定死的：
     * {@code qlzg_org_review_config.review_mode} 的默认值就是 {@code ADVISORY}，
     * 而脚本 05 的表头注释明写「V5 平台默认 ADVISORY（<b>不是</b> ENFORCE）」。
     * 回落 ENFORCE 的后果是<b>实的</b>：一个从没配过 {@code qlzg_org_review_config}
     * 的新机构，它每一份报告都被闸 C 按最严档拦住，
     * 而报错指着「BLOCK 项未清零」—— 排查方向会整个跑到复核规则上去，
     * 没人会想到是<b>缺了一行配置</b>。
     *
     * <p>🔴 「配置坏了」回落 ENFORCE 而不是 ADVISORY：
     * 回落 ADVISORY 等于「配置里有个错字 → 这份报告不拦人」，全程 200 无异常；
     * 回落最严的一档顶多是多拦一次，而那一次会被看见。
     *
     * <p>⚠️ 继承链的解析（机构 → 项目 → 报告）在 Service 里做，
     * 本方法只负责「一个串 → 一个档位」这一步。
     * 把继承也塞进来的话，「这三级里哪一级给了这个值」就查不出来了，
     * 而 {@code review_mode_effective} 存在的理由恰恰是要能回答那个问题。
     * 🔴 Service 侧的写法因此是「取三级里第一个非空白的串（可能一个都没有，那就是
     * {@code null}），交给本方法」—— <b>不要</b>在 Service 里自己写
     * {@code != null ? of(x) : ADVISORY}，那会把 {@link #PLATFORM_DEFAULT}
     * 变成第二份拷贝。
     */
    public static QlzgReviewModeEnum of(String mode) {
        if (mode == null || mode.isBlank()) {
            return PLATFORM_DEFAULT;
        }
        for (QlzgReviewModeEnum value : values()) {
            if (Objects.equals(value.mode, mode)) {
                return value;
            }
        }
        return ENFORCE;
    }

}
