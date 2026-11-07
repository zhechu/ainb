package cn.enlev.ainb.module.infra.dal.mysql.file;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FilePageReqVO;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.StorageAmount;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 文件操作 Mapper
 *
 * @author 芋道源码
 */
@Mapper
public interface FileMapper extends BaseMapperX<FileDO> {

    /**
     * 文件分页。
     *
     * <p>🔴 这里的租户条件是<b>手写的</b>，不是插件加的：{@code FileDO} 带 {@code @TenantIgnore}，
     * 租户插件整张表都跳过。不手写，文件管理页就是一个跨租户的全局列表 ——
     * 而 {@code infra:file:query} 是随租户套餐下发的，每个租户管理员都点得进来。
     *
     * <p>{@code eqIfPresent} 的语义正好：没有租户上下文（租户功能关闭、平台级任务）时不加条件，
     * 行为与加列之前一致；有上下文时只看自己租户的。
     * {@code isIgnore()} 一并放过，与本仓其它手写租户条件的地方一个口径
     * （{@code DynamicSqlExecutor}、{@code FormDesignSqlBuilder}）：定时任务与 MQ 消费
     * 是显式声明「我要跨租户跑」的，不该被这里拦回去。
     * ⚠️ 副作用是 {@code tenant_id} 为 NULL 的存量行对任何租户都不可见 ——
     * 那是「无主行」，本来也不该被算成某个租户的。
     */
    default PageResult<FileDO> selectPage(FilePageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<FileDO>()
                .eqIfPresent(FileDO::getTenantId,
                        TenantContextHolder.isIgnore() ? null : TenantContextHolder.getTenantId())
                .likeIfPresent(FileDO::getPath, reqVO.getPath())
                .likeIfPresent(FileDO::getType, reqVO.getType())
                .betweenIfPresent(FileDO::getCreateTime, reqVO.getCreateTime())
                .orderByDesc(FileDO::getId));
    }

    /**
     * 按访问地址批量查询
     *
     * 给表单设计的上传值补元信息用：一次提交里可能有多个文件字段、每个字段多个文件，
     * 逐个查会把一次保存变成 N 次查询，所以做成批量的。
     *
     * ⚠️ url 上没有索引。这里能接受是因为调用点在【提交】路径上（低频）、
     * 且一次只查这次提交涉及的那几个地址；不要把它挪到列表或详情那种读路径上去。
     *
     * @param urls 访问地址，调用方保证非空且已去重
     * @return 文件清单。查不到的地址不会出现在结果里
     */
    default List<FileDO> selectListByUrls(Collection<String> urls) {
        return selectList(new LambdaQueryWrapperX<FileDO>().in(FileDO::getUrl, urls));
    }

    default FileDO selectLatestByConfigIdAndPath(Long configId, String path) {
        return selectLastOne(new LambdaQueryWrapperX<FileDO>()
                .eq(FileDO::getConfigId, configId)
                .eq(FileDO::getPath, path)
                .orderByAsc(FileDO::getId));
    }

    /**
     * 按访问地址取最新一条。
     *
     * <p>presign-get 签发前的租户比对用（方案 §1.9 B2）。url 允许重复 ——
     * 同一个文件被上传多次会留下多行，比对租户只需要「其中任意一行的归属」，
     * 所以取 id 最大的那条，与 {@link #selectLatestByConfigIdAndPath} 一个口径。
     *
     * @param url 访问地址，🔴 调用方必须先用 {@code HttpUtils.removeUrlQuery} 去掉签名参数：
     *            入库时去过了，带参数进来必然查不到，而查不到的表现是「不比对、直接放行」
     */
    default FileDO selectLatestByUrl(String url) {
        return selectLastOne(new LambdaQueryWrapperX<FileDO>()
                .eq(FileDO::getUrl, url)
                .orderByAsc(FileDO::getId));
    }

    /**
     * 按对象存储 key 批量查询 —— 对账 Job 给孤儿日志行补租户归因用
     *
     * <p>{@code infra_file_usage_orphan} 里的行是「用不是我们签发的 URL 访问了桶」，
     * 而它手上只有 {@code object_key}。要答出「打的是<b>哪个客户</b>的文件」，
     * 就只能拿 key 反查本表（S3 客户端下 {@code path} 就是 object key）。
     *
     * <p>⚠️ {@code path} 上<b>没有索引</b>，这一条是全表扫。可以接受的理由是调用点在
     * <b>凌晨的定时任务</b>里、且一次只查当天要落库的那批孤儿（{@code FileUsageReconcileServiceImpl}
     * 给了每天 1000 行的上界、分批 500），不是任何读路径。
     * 🔴 别把它挪到接口上；真要挪，先在 {@code path} 上加索引（{@code varchar(512)} 在
     * MySQL 8 的 3072 字节上界内，能建整列索引）。
     *
     * <p>{@code path} 允许重复（同一个文件被上传多次会留下多行），所以返回的是<b>清单</b>
     * 而不是一行一条：归因只需要「其中任意一行的归属」，由调用方按 id 最大者取，
     * 与 {@link #selectLatestByConfigIdAndPath} 一个口径。
     *
     * @param paths 对象存储 key，🔴 调用方保证非空且已去重（空集合会让 MP 生成 {@code IN ()}）
     * @return 文件清单。查不到的 key 不会出现在结果里
     */
    default List<FileDO> selectListByPaths(Collection<String> paths) {
        return selectList(new LambdaQueryWrapperX<FileDO>().in(FileDO::getPath, paths));
    }

    // ==========================================================================================
    // 存储量聚合（StorageSnapshotJob 用，启凌智估方案 §1.9 第二步 / §11.14.1）
    //
    // 🔴 下面每一条手写 SQL 都带 `deleted = 0`，这不是照抄习惯，是必须的：
    //    MyBatis-Plus 的逻辑删除只在它自己生成的语句里拼 `AND deleted = 0`，
    //    @Select 注解里的 SQL 是原样发出去的。少写这一个条件的后果是
    //    「已经删掉的文件继续算进客户的存储账单」—— 字节早已从对象存储里删了，
    //    钱还在收，而且没有任何一处会报错。
    //
    // 🔴 租户条件同样是手写的：FileDO 带 @TenantIgnore，租户插件整张表跳过（与 selectPage 同因）。
    //    所以这里必须显式传 tenantId，不能指望 TenantUtils.execute 的上下文帮你拼。
    //
    // ⚠️ GROUP BY 会扫该租户的全部文件行。每天一次、且有 idx_tenant_id，量级可接受；
    //    不要把它挪到任何请求路径上。
    // ==========================================================================================

    /**
     * 某个租户当前占用的字节数
     */
    @Select("SELECT COALESCE(SUM(size), 0) FROM infra_file WHERE deleted = 0 AND tenant_id = #{tenantId}")
    Long selectSumSizeByTenant(@Param("tenantId") Long tenantId);

    /**
     * 某个租户当前的文件数
     *
     * 与 {@link #selectSumSizeByTenant} 分成两条而不是一条返回两列：
     * 两者都走同一个索引、都要扫同一批行，但合成一条就得为一个数字造一个 resultType，
     * 而这两个值在快照表里是两列、各自独立展示。
     */
    @Select("SELECT COUNT(*) FROM infra_file WHERE deleted = 0 AND tenant_id = #{tenantId}")
    Long selectCountByTenant(@Param("tenantId") Long tenantId);

    /**
     * 按业务归因分组的字节数，落 {@code infra_storage_snapshot.by_biz_type}
     *
     * 🔴 判据列 {@code biz_type} 是本次随 {@code infra_file} 一起加的（方案 §10.3 漏写、
     *    但 §14.4 / §1.9 B1 / §1.9 第二步三处都在用它），默认值 {@code INFRA_COMMON} 而不是 NULL。
     *    正因为有默认值，这里不需要 {@code COALESCE(biz_type, ...)} —— 而 NULL 会让
     *    「未归类的文件」在 JSON 里变成一个 {@code "null"} 键，前端读不出来也不报错。
     */
    @Select("SELECT biz_type AS name, COALESCE(SUM(size), 0) AS bytes FROM infra_file "
            + "WHERE deleted = 0 AND tenant_id = #{tenantId} GROUP BY biz_type")
    List<StorageAmount> selectSumSizeGroupByBizType(@Param("tenantId") Long tenantId);

    /**
     * 按存储介质分组的字节数，落 {@code infra_storage_snapshot.by_storage_kind}
     *
     * <p>介质不在 {@code infra_file} 上，要 join {@code infra_file_config.storage}。
     * 两张表都是 infra 的、都带 {@code @TenantIgnore}，所以这个 join 不会被租户插件二次拼接。
     *
     * <p>🔴 用 LEFT JOIN 而不是 INNER JOIN：{@code config_id} 允许为 NULL，
     *    配置行也可能已经不在。INNER JOIN 会把这些文件<b>静默丢掉</b> ——
     *    {@code by_storage_kind} 各项加起来小于 {@code total_bytes}，
     *    私有化客户按介质核价时就会发现少了一块，而我们这边没有任何日志。
     *    归到 {@code name = "-1"}（调用方翻译成 UNKNOWN）比丢掉诚实。
     *
     * <p>⚠️ 刻意不加 {@code c.deleted = 0}：配置被停用/删除不代表文件字节消失了，
     *    存储量要按「字节实际在哪」算，不是按「配置还在不在」算。
     */
    @Select("SELECT COALESCE(c.storage, -1) AS name, COALESCE(SUM(f.size), 0) AS bytes "
            + "FROM infra_file f LEFT JOIN infra_file_config c ON c.id = f.config_id "
            + "WHERE f.deleted = 0 AND f.tenant_id = #{tenantId} GROUP BY c.storage")
    List<StorageAmount> selectSumSizeGroupByStorageKind(@Param("tenantId") Long tenantId);

    /**
     * 无主文件（{@code tenant_id IS NULL}）的数量
     *
     * <p>🔴 存在的原因：{@code tenant_id} 是本次才加到 {@code infra_file} 上的可空列，
     *    存量行全是 NULL（方案 §1.9 B2 明确要求「侵入最小、兼容存量」）。
     *    这些行对<b>每一个</b>租户的存储账单都不可见 —— 字节真实占着，钱一分不收。
     *
     * <p>这个缺口不能悄悄存在。Job 每次跑都把总数打成一条 WARN，
     *    让运维在出账前看得见「有多少存量文件还没归租户」，而不是等客户对账时才发现。
     *    🔴 反过来，也不能因此把它们随便摊给某个租户 —— 那是凭空造账。
     */
    @Select("SELECT COUNT(*) FROM infra_file WHERE deleted = 0 AND tenant_id IS NULL")
    Long selectOrphanCount();

    /**
     * 无主文件占用的字节数，与 {@link #selectOrphanCount} 配对使用
     */
    @Select("SELECT COALESCE(SUM(size), 0) FROM infra_file WHERE deleted = 0 AND tenant_id IS NULL")
    Long selectOrphanSumSize();

    // ==========================================================================================
    // 延迟物理删除（FilePhysicalDeleteJob 用，启凌智估方案 §5.2 B9 第 ② 步 / §11.12 G-09）
    //
    // 🔴 下面两条是这张表上仅有的、**故意**要碰 deleted = 1 的手写 SQL。
    //    逻辑删除插件会把 MP 自己生成的每一句都拼上 AND deleted = 0，
    //    所以「找出已经逻辑删掉的行」在 MP 的 API 里**没有写法** —— 只能手写。
    //    ⚠️ 这也意味着上面 MeteringAppendOnlyGuardTest 那条守卫（手写 SQL 必须带 deleted）
    //    在这里是**过的但方向相反**：它只检查「写了 deleted 这个条件」，
    //    分不清 = 0 还是 = 1。所以这两条的正确性没有任何机器守卫，改之前先读完这段注释。
    // ==========================================================================================

    /**
     * 找出「已经逻辑删除、且删除时刻早于 {@code deadline}、字节还等着回收」的行
     *
     * <p>🔴 判「删除时刻」用的是 {@code update_time}：逻辑删除在 MP 里是一次
     * {@code UPDATE ... SET deleted = 1}，而 {@code DefaultDBFieldHandler} 会同时刷新
     * {@code update_time}，所以它<b>就是</b>删除时刻。之所以敢这么用：
     * 一行 {@code deleted = 1} 之后不会再被 {@code updateById} 碰到
     * （MP 给每一句都拼了 {@code AND deleted = 0}），全仓也没有别的手写 UPDATE 打这张表。
     * ⚠️ 哪天有人加了「改已删行」的语句，这个判据就悄悄失效了 ——
     *    表现是「刚删的文件立刻被物删」，延迟窗口形同不存在，而且不报错。
     *
     * <p>{@code LIMIT} 是必须的：一次全捞会在「历史积压 + 对象存储连不上」时把内存吃满，
     * 而 Job 本来就会在下一轮接着捞。
     *
     * <p>⚠️ 刻意不排序 tenant_id：这个 Job 跨租户跑（{@code FileDO} 带 {@code @TenantIgnore}），
     * 按 {@code update_time} 升序恰好是「等得最久的先删」。
     */
    @Select("SELECT id, config_id, path, name, size, tenant_id, update_time FROM infra_file "
            + "WHERE deleted = 1 AND update_time <= #{deadline} ORDER BY update_time LIMIT #{limit}")
    List<FileDO> selectPendingPhysicalDelete(@Param("deadline") LocalDateTime deadline,
                                             @Param("limit") int limit);

    /**
     * 真删掉一行已经逻辑删除的记录（字节由调用方在这之前删）
     *
     * <p>🔴 {@code AND deleted = 1} 不是冗余：这是全仓唯一一句会真 DELETE 这张表的 SQL，
     * 少写它就是「一句手写 SQL 能把任何在册文件从库里抹掉」。而抹掉一行
     * {@code deleted = 0} 的记录等于把一份还活着的档案从索引里去掉 ——
     * 字节还在占着存储、账单还算着钱，却再也找不到 path 去删它。
     *
     * <p>顺序纪律（调用方必须遵守）：<b>先删字节、后删行</b>。
     * 反过来的失败态是「行没了、字节永远留在桶里」，那是一笔再也无法定位的存储泄漏
     * —— 连 {@code selectOrphanCount} 都数不到它，因为它压根不在库里了。
     * 现在这个顺序的失败态是「字节删了、行还在」，下一轮 Job 会重试删字节
     * （对不存在的对象是幂等的），然后把行删掉。
     *
     * @return 真删掉的行数。0 表示这一行已经被别人删了（并发跑同一个 Job），不是错误
     */
    @Delete("DELETE FROM infra_file WHERE id = #{id} AND deleted = 1")
    int deletePhysicallyById(@Param("id") Long id);

}
