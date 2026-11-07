package cn.enlev.ainb.module.qlzg.service.param;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 评估师在<b>参数确认闸</b>（HITL 第 ① 闸，§11.3.3）上对一条参数的处置
 *
 * <h3>🔴 刻意没有 {@code modified} 这个字段：改没改由服务端比出来，不由调用方声明</h3>
 * 「这一条我改过」是一个<b>有法律后果</b>的声明（改了就必须写理由，
 * 而理由是这次偏离在档案里唯一的留痕）。让前端自己声明的话，
 * 传一个 {@code modified=false} 加上一个改过的值，就能让一次偏离<b>无声无息</b>地进入口径 ——
 * 而它与「没改」在库里的形状完全一样，事后没有任何办法把它挑出来。
 * 所以这里只收值，改没改由服务端拿参数库里那一行比出来（见
 * {@code QlzgParamSnapshotServiceImpl#freezeOne}）。
 *
 * <h3>🔴 三个值字段是「本次要冻结的最终值」，不是「改动量」</h3>
 * 传全量而不是传 diff，理由是 diff 的形状取决于类型
 * （数值能减、字符串不能、复合值更没法减），
 * 而全量的形状对三种类型是同一个：就是那三个列本身。
 *
 * <p>⚠️ 由此推出一条实现纪律：<b>未改动时必须冻结参数库里的那一份值，不是调用方传上来的那一份</b>。
 * 两者在数值上可能相等而在<b>标度</b>上不等（{@code 0.06} 与 {@code 0.0600}，
 * {@code BigDecimal#equals} 判不等、{@code compareTo} 判相等）。
 * 冻结的是调用方那一份的话，同一个参数在两次测算里可能落成两个不同的 JSON 字面量 ——
 * 而 D5 的验收是「比对 {@code calc_result} 的 JSON 序列化哈希」，
 * 一个标度差就能让它红。所以比较用 {@code compareTo}，落库取库里的那一份，
 * 让「冻结值」有<b>唯一</b>的规范来源。
 *
 * @param paramKey    参数键。🔴 必须在本标的项目品类的 {@code param_schema}（{@code scope=PARAM}）里，
 *                    否则落 {@code PARAM_CONFIRM_ITEM_UNKNOWN} —— 通常是确认页开着的时候
 *                    品类或标的属性被改过了
 * @param paramId     命中的参数行编号。🔴 <b>不可空</b>：未命中的参数不能靠确认闸「现场填一个值」，
 *                    必须先去参数库建一条（{@code source_type=ORG_INTERNAL}）再回来确认。
 *                    理由写在 {@code QlzgParamSnapshotServiceImpl} 的类注释里
 * @param confirmed   评估师是否逐项确认过。{@code false} 的条目不会被冻结，
 *                    而只要它落在调用方声明的必需清单里就会挡住测算
 *                    （{@code PARAM_CONFIRM_REQUIRED}）
 * @param valueNum    本次要冻结的数值
 * @param valueStr    本次要冻结的文本值
 * @param valueJson   本次要冻结的复合值
 * @param modifyReason 改动理由。🔴 只在服务端比出「确实改了」时才要求，
 *                    而要求时落 {@code PARAM_CONFIRM_MODIFY_REASON_REQUIRED}。
 *                    这句话会被追加进快照的 {@code basis}（依据）列 ——
 *                    那是 R25「取价依据」读的地方，也是这次偏离唯一能被查到的地方
 * @param fallbackPath 四级回退的路径文本（「按辖区回退：330106 → 330100 命中」），
 *                    由确认页<b>原样回传</b>预览接口给的那一句，
 *                    最终落进 {@code qlzg_provenance.locator}（§11.3.1 明文要求）。
 *                    🔴 它<b>只能</b>由客户端带上来，而这是权衡后的结果：
 *                    回退路径是<b>预览那一刻</b>的查询属性，冻结时并不重跑查参
 *                    （重跑会读到已经改过的参数库，于是冻进去的路径与评估师看到的那句不是同一句，
 *                    而 §11.3.1 要的是「评估师看到的那一句」）。
 *                    ⚠️ 所以它是<b>描述性</b>的：能被伪造，但伪造它不改变任何数值。
 *                    真正载重的是 {@code paramId} —— 那个由服务端拿
 *                    {@code selectVisibleById} 验过存在性与可见性。
 *                    为空时 locator 退化成「参数库行的自我描述」，仍然可用，只是少了回退那一句
 */
public record QlzgParamConfirmItem(String paramKey,
                                   Long paramId,
                                   boolean confirmed,
                                   BigDecimal valueNum,
                                   String valueStr,
                                   Map<String, Object> valueJson,
                                   String modifyReason,
                                   String fallbackPath) {

    /**
     * 三个值是否全空
     *
     * <p>用于「未命中且调用方什么也没给」这一类条目：它们不该被冻结成一行的值全 NULL ——
     * 那样口径快照里会有一条「键存在、值不存在」的行，
     * 而它读起来与「这个参数被确认为空」无法区分。
     */
    public boolean hasNoValue() {
        return valueNum == null && valueStr == null
                && (valueJson == null || valueJson.isEmpty());
    }

}
