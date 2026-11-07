package cn.enlev.ainb.module.qlzg.dal.dataobject.subject;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 标的属性可索引投影 DO —— {@code qlzg_subject_index}（窄表）
 *
 * <h3>🔴 刻意不继承 {@code TenantBaseDO}，也不继承 {@code BaseDO}</h3>
 * 这张表<b>物理删除</b>：重投影的动作是 {@code DELETE FROM qlzg_subject_index WHERE subject_id = ?}
 * 再批量 insert。带上 {@code @TableLogic deleted} 会变成「软删旧行 + 插新行」，
 * 而唯一键 {@code uk_subject_attr(subject_id, attr_key)} <b>不含 deleted</b> ——
 * 第二次改属性就撞唯一键，报错信息还指向一个用户根本看不见的历史行。
 *
 * <p>不继承 {@code BaseDO} 的连带效果：{@code DefaultDBFieldHandler#insertFill} 只认
 * {@code BaseDO} 实例（{@code instanceof} 判断），所以本表的 {@code create_time} 走 MySQL 的
 * {@code DEFAULT CURRENT_TIMESTAMP}，不是 Java 侧填充。MP 默认的字段策略是
 * {@code NOT_NULL}，null 字段不进 INSERT 列表，DB 默认值才生效 —— 🔴 别在这里给
 * {@code createTime} 打 {@code @TableField(fill = INSERT)}，那会变成「填一个值进去，
 * 而填充器又不认它」，最后是 null 显式写入 NOT NULL 列。
 *
 * <h3>🔴 租户隔离：拦截器<b>会</b>保护这张表（脚本 03 第 324 行的注释把机制说反了）</h3>
 * {@code TenantDatabaseInterceptor#computeIgnoreTable} 的三个分支是：
 * <ol>
 *   <li>{@code TableInfoHelper.getTableInfo(tableName) == null} → <b>忽略</b>租户（不认识的表）；</li>
 *   <li>继承 {@code TenantBaseDO} → <b>不</b>忽略；</li>
 *   <li>其余 → 有 {@code @TenantIgnore} 才忽略，<b>没有就不忽略</b>。</li>
 * </ol>
 * 本表落在第 3 支的「没有 {@code @TenantIgnore}」，所以拦截器<b>照样</b>拼 {@code tenant_id = ?}。
 * 脚本 03 写的「不继承 TenantBaseDO ⇒ computeIgnoreTable 放行」是把第 1 支当成了第 3 支。
 *
 * <p>🔴 但「每条查询显式带 tenant_id」这条纪律<b>保留</b>，理由换了：它现在是<b>纵深防御</b>，
 * 不是唯一防线。真正会出事的路径是把这张表加进 {@code enlev.tenant.ignore-tables}
 * （{@code agent_model_price} 就是这么进去的）—— 那一刻所有隐式过滤同时消失，
 * 而唯一会暴露它的现象是「A 机构看见 B 机构的标的面积」。
 * 所以：{@link #tenantId} 显式建列、显式赋值、自定义 SQL 显式带条件，三件都做。
 *
 * @author 走进新时代
 */
@TableName("qlzg_subject_index")
@Data
public class QlzgSubjectIndexDO implements Serializable {

    /**
     * {@code attr_key varchar(64)} 的列宽
     *
     * <p>🔴 三个上限都声明在<b>本类</b>，不在消费方写字面量：它们是这张表的 DDL 的形状，
     * 而本类是那份 DDL 在 Java 侧唯一的镜像。写在 {@code QlzgCategoryServiceImpl} 里的话，
     * 下一个消费方（{@code QlzgSubjectAttrsProcessor}）还要再抄一遍，
     * 于是「改列宽」要在三个地方各改一次，漏一处的那一处的表现是<b>一条不带品类码、
     * 不带 key 名的 MySQL 报错</b>：{@code Data too long for column 'attr_key'}。
     * 那种报错的排查路径是从 SQL 往回翻，翻到的是一个 INSERT，不是那条超长的 key 是谁写进 schema 的。
     */
    public static final int ATTR_KEY_MAX_LENGTH = 64;

    /** {@code attr_value_str varchar(255)} 的列宽，理由见 {@link #ATTR_KEY_MAX_LENGTH} */
    public static final int ATTR_VALUE_STR_MAX_LENGTH = 255;

    /**
     * {@code attr_value_num decimal(24, 8)} 的小数位
     *
     * <p>🔴 这个 8 是<b>静默</b>的：DECIMAL 的小数截断在 MySQL 里只给 warning，
     * 严格模式下也不报错。品类 schema 声明 {@code scale=10} 的话，
     * {@code attrs} 里存一个数、投影里是四舍五入到 8 位的另一个数，而 R01–R48 <b>只读投影</b> ——
     * 表现是「界面上明明是这个值，规则判的是另一个」，与 R06 存在的意义
     * （防「算得对、抄错了」）是同一类事故。所以 {@code QlzgCategoryServiceImpl#parseParamSchema}
     * 的自检第 7 条在<b>读 schema 的时候</b>就拦下超标的 scale，不等它写进投影。
     */
    public static final int ATTR_VALUE_NUM_MAX_SCALE = 8;

    @TableId
    private Long id;

    /**
     * 标的编号，关联 {@code qlzg_subject.id}
     */
    private Long subjectId;

    /**
     * 🔴 冗余项目编号，避免每次 join {@code qlzg_subject}
     *
     * <p>批量筛查（「找出本机构所有面积超标的在办项目」）是技术负责人和监管闸口的日常动作，
     * 少一次 join 就是少一次全表扫。冗余的代价由重投影时一并写入来偿还。
     */
    private Long projectId;

    /**
     * 🔴 冗余品类码，理由同 {@link #projectId}
     */
    private String categoryCode;

    /**
     * 属性 key，取自 {@code qlzg_category.param_schema} 里 {@code indexed=true} 且
     * {@code scope=SUBJECT_ATTR} 的项
     */
    private String attrKey;

    /**
     * 字符串值。🔴 双列存值：一个 key 只填其中一列，另两列为 NULL
     */
    private String attrValueStr;

    /**
     * 数值值。🔴 scale 8 与 {@code param_schema} 声明的 scale 对齐，全程 {@link BigDecimal}，
     * 不用 double —— D5「同输入两次跑结果 bit 级一致」的前提
     */
    private BigDecimal attrValueNum;

    /**
     * 日期值
     */
    private LocalDate attrValueDate;

    /**
     * 🔴 租户编号，见类注释。本列<b>没有 DB 默认值</b>（与 {@code qlzg_material} 等表的
     * {@code DEFAULT 0} 不同）—— 这是刻意的：漏填应当直接插入失败，
     * 而不是静默写成 0 变成「所有租户都看得见的平台预置行」。
     */
    private Long tenantId;

    /**
     * 创建时间，由 MySQL {@code DEFAULT CURRENT_TIMESTAMP} 填
     */
    private LocalDateTime createTime;

}
