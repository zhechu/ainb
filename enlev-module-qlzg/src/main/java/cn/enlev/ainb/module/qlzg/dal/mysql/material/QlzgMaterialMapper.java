package cn.enlev.ainb.module.qlzg.dal.mysql.material;

import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPageReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 评估资料 Mapper
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgMaterialMapper extends BaseMapperX<QlzgMaterialDO> {

    /**
     * 🔴 BOOLEAN MODE 的运算符
     *
     * <p>{@code + - > < ( ) ~ * " @} 在 {@code AGAINST(... IN BOOLEAN MODE)} 里都是语法，
     * 不是字面字符。用户在搜索框里打一个 {@code -}（很常见，比如搜「2026-10-30」）
     * 会让它变成「排除词」，于是<b>搜索结果与关键字无关</b>，而接口照样返回 200。
     * 这类问题的表现是「搜索时好时坏」，几乎不可能被复现出来。
     *
     * <p>🔴 这是<b>语义清洗</b>，不是防注入：值是 {@code {0}} 占位符绑定的参数，
     * 永远以字符串形式到达 MySQL，SQL 注入在这里没有通路。
     */
    String BOOLEAN_MODE_OPERATORS = "[+\\-><()~*\"@]";

    default PageResult<QlzgMaterialDO> selectPage(QlzgMaterialPageReqVO reqVO) {
        LambdaQueryWrapperX<QlzgMaterialDO> wrapper = new LambdaQueryWrapperX<QlzgMaterialDO>()
                .eqIfPresent(QlzgMaterialDO::getProjectId, reqVO.getProjectId())
                .eqIfPresent(QlzgMaterialDO::getSubjectId, reqVO.getSubjectId())
                .eqIfPresent(QlzgMaterialDO::getCategory, reqVO.getCategory())
                .eqIfPresent(QlzgMaterialDO::getChecklistItemCode, reqVO.getChecklistItemCode())
                .eqIfPresent(QlzgMaterialDO::getUploadBatchNo, reqVO.getUploadBatchNo())
                .eqIfPresent(QlzgMaterialDO::getExtractStatus, reqVO.getExtractStatus())
                .eqIfPresent(QlzgMaterialDO::getClassifySource, reqVO.getClassifySource())
                .eqIfPresent(QlzgMaterialDO::getUploaderClientType, reqVO.getUploaderClientType())
                .likeIfPresent(QlzgMaterialDO::getFileName, reqVO.getFileName())
                .betweenIfPresent(QlzgMaterialDO::getCreateTime, reqVO.getCreateTime());
        // 🔴 全文检索走 MATCH ... AGAINST，见 QlzgMaterialPageReqVO#keyword 的注释。
        //    apply 返回的是父类型 LambdaQueryWrapper，所以不接返回值 —— 它是原地改 this 的
        String keyword = sanitizeKeyword(reqVO.getKeyword());
        wrapper.apply(keyword != null, "MATCH(text_content) AGAINST ({0} IN BOOLEAN MODE)", keyword);
        wrapper.orderByDesc(QlzgMaterialDO::getId);
        return selectPage(reqVO, wrapper);
    }

    private static String sanitizeKeyword(String keyword) {
        if (StrUtil.isBlank(keyword)) {
            return null;
        }
        String cleaned = keyword.replaceAll(BOOLEAN_MODE_OPERATORS, " ").trim();
        return StrUtil.isBlank(cleaned) ? null : cleaned;
    }

    /**
     * 项目下的全部资料，按批次 + 创建时间升序
     *
     * <p>🔴 不分页，理由同 {@code QlzgSubjectMapper#selectListByProjectId}：
     * 附件清单汇编与「定稿后补料」披露都要<b>全量</b>，
     * 少一份资料不会报错，只会在报告交出去之后被客户发现。
     *
     * <p>{@code text_content} 标了 {@code select = false}，所以这一趟不会拖全文。
     */
    default List<QlzgMaterialDO> selectListByProjectId(Long projectId) {
        return selectList(new LambdaQueryWrapperX<QlzgMaterialDO>()
                .eq(QlzgMaterialDO::getProjectId, projectId)
                .orderByAsc(QlzgMaterialDO::getUploadBatchNo)
                .orderByAsc(QlzgMaterialDO::getCreateTime)
                .orderByAsc(QlzgMaterialDO::getId));
    }

    /**
     * 秒传查重：同租户下有没有内容相同的资料
     *
     * <p>🔴 走 {@code idx_tenant_sha256(tenant_id, sha256)}，{@code tenant_id} 打头。
     * 跨租户命中会得到「记录在、下载 403」的悬空资料行 ——
     * {@code FileService#presignGetUrl} 会校验 {@code infra_file.tenant_id} 与当前租户，
     * 所以复用了别家的 fileId 之后，资料列表看得见、点下载报无权访问。
     *
     * <p>🔴 返回<b>列表</b>而不是单条：同一份文件在一个项目里传两次、或两个项目各传一次，
     * 都是正常的，库里就是会有多行同摘要。取哪一行的 {@code fileId} 由调用方决定。
     */
    default List<QlzgMaterialDO> selectListBySha256(String sha256) {
        return selectList(QlzgMaterialDO::getSha256, sha256);
    }

    /**
     * 🔴 已到清单项编码 → 份数 —— 缺件检测那个集合差的<b>右项</b>
     *
     * <p>缺件清单 = {@code qlzg_category.material_checklist} 里条件成立的 {@code item_code} 集合
     * <b>减去</b> 本方法返回的键集（§11.1.4）。
     *
     * <p>🔴 返回 {@code Map<项码, 份数>} 而不是 {@code Set<项码>}：
     * {@code min_count} 的存在说明「缺件」<b>不是</b>纯粹的集合差 ——
     * {@code SURVEY_PHOTO} 传了 2 张、而清单要求 4 张时，它<b>仍然是缺件</b>。
     * 集合差只回答「有没有」，回答不了「够不够」，
     * 而查勘照片少于 4 张在 GB/T 50291 下就是程序不到位。
     * 只要「有没有」的调用方取 {@code keySet()} 即可，🔴 不要为此再加一个
     * {@code selectPresentChecklistItemCodes} —— 两个近乎相同的方法一定会漂移。
     *
     * <p>🔴 <b>查询期计算，不落库</b>。V4 在资料行上放过一个 {@code missing_flag}，
     * 那是一个会过期的物化副本：删掉一份资料、或改了 {@code material_checklist}，
     * 它就与集合差的结果不一致，而没有任何机制会发现这种不一致 ——
     * 它不报错，它只是让 R17 判错。理由全文见 {@link QlzgMaterialDO} 的类注释。
     *
     * <p>🔴 走 {@code QueryWrapper} 而不是手写 {@code @Select}，因此 MP 的逻辑删除
     * （{@code deleted = 0}）与租户条件<b>都会生效</b> —— 这里要的正是这个：
     * 一份已被删掉的资料不该再算作「已到」。
     * 这与 {@link #selectMaxUploadBatchSeq} 恰好相反，那里手写 {@code @Select} 就是为了
     * 让 {@code deleted = 0} <b>不</b>生效（删掉一批之后那一批的号仍然被占用过）。
     *
     * <p>🔴 走 {@code idx_project_checklist(project_id, checklist_item_code)}，
     * 只聚合两列，不拉整行（整行带着 {@code file_name} / {@code survey_location} 等无用字段）。
     */
    default Map<String, Long> selectChecklistItemCountMap(Long projectId) {
        List<Map<String, Object>> rows = selectMaps(new QueryWrapper<QlzgMaterialDO>()
                .select("checklist_item_code", "COUNT(*) AS cnt")
                .eq("project_id", projectId)
                .isNotNull("checklist_item_code")
                .groupBy("checklist_item_code"));
        Map<String, Long> result = new HashMap<>(Math.max(16, rows.size() * 2));
        for (Map<String, Object> row : rows) {
            Object code = row.get("checklist_item_code");
            Object count = row.get("cnt");
            if (code != null && count != null) {
                result.put(code.toString(), ((Number) count).longValue());
            }
        }
        return result;
    }

    /**
     * 🔴 当天该项目<b>已落库</b>的最大批次序号
     *
     * <p>🔴 它<b>不是</b>发号器，是发号器的<b>地板</b>：真正的取号在
     * {@code QlzgMaterialUploadRedisDAO#reserveUploadBatchSeq}（Redis 原子 {@code INCR}）。
     * 本方法的返回值只用来在 Redis 计数器丢失（清库、换实例）之后把它抬回正确位置，
     * 使已落库的批次号不会被重发。
     *
     * <p>⚠️ 单靠本方法发号是<b>错的</b>，早先正是这么写的：资料行要到 confirm 才写，
     * 所以 prepare 这一刻读到的 MAX 看不见本次拖拽，两个并发 prepare 会发出同一个号。
     * 那时还配了一把 {@code qlzg_project} 的行锁，也没用 ——
     * 锁只把两个 prepare 排了个队，被数的状态不在锁内写入，排到第二个读出来的还是同一个 MAX。
     *
     * <h4>🔴 刻意<b>不加</b> {@code deleted = 0}</h4>
     * 手写 {@code @Select} 时 MP 的逻辑删除<b>不生效</b>（它只给 BaseMapper 的内置方法拼），
     * 这里正是<b>要</b>它不生效：删掉一批资料之后，那一批的号仍然被占用过。
     * 若只数存活行，下一次上传会重新拿到「第 2 批」，
     * 于是资料面板的时间线上出现<b>两个</b>「第 2 批」—— 而这一列存在的唯一理由，
     * 就是让「补了几次、每次是哪天」这件事不可抵赖。
     *
     * <p>{@code tenant_id} 显式写在 SQL 里：租户拦截器解析 {@code @Select} 时也会拼一次，
     * 两次条件同值，冗余但无害。写出来的理由见 {@code QlzgSubjectIndexMapper} 的类注释。
     *
     * <h4>🔴 为什么按「{@code prefix} 的长度 + 2」切，而不是按最后一个 {@code -} 切</h4>
     * 原先写的是 {@code SUBSTRING_INDEX(upload_batch_no, '-', -1)}，取最后一个横线之后的那段。
     * 换掉它有两个理由，第二个才是要紧的那个：
     * <ol>
     *   <li>{@code SUBSTRING_INDEX} 与 {@code CAST(... AS UNSIGNED)} 都是 MySQL 专有的，
     *       H2 一个都没有（实测 2.3.232：{@code Function "SUBSTRING_INDEX" not found}、
     *       {@code Unknown data type: "UNSIGNED"}）。于是<b>发号这一段在单元测试里跑不起来</b>，
     *       而它恰恰是测试 #38 断言 ② 要守的东西（批次号服务端生成、当天递增）。
     *       一段测不到的发号逻辑，改了格式之后 {@code LIKE} 匹配不上，
     *       表现是「当天每一批都叫第 1 批」—— 数据库不拦、日志不报，见
     *       {@code QlzgNoGenerator#uploadBatchPrefix} 的注释。</li>
     *   <li>🔴 「按最后一个横线切」在格式<b>往后加一段</b>时会静默给出错误的数。
     *       哪天批次号变成 {@code {projectId}-{yyyyMMdd}-{序号}-{分片}}，
     *       那一版取到的是<b>分片号</b>，于是 MAX 恒为分片数、地板被抬到一个毫无意义的值上 ——
     *       号还是能发出来、还是不重复、还是没人报错，只是「地板」这一层保护静默失效了。
     *       按 prefix 切则取到 {@code "序号-分片"}，{@code CAST} 当场失败 —— <b>响的</b>。</li>
     * </ol>
     * {@code SUBSTRING} / {@code CHAR_LENGTH} / {@code CAST(... AS SIGNED)} / {@code CONCAT}
     * 四个在 MySQL 与 H2 上语义一致。🔴 用 {@code CHAR_LENGTH} 不用 {@code LENGTH}：
     * 后者在 MySQL 里数的是<b>字节</b>、在 H2 里数的是<b>字符</b>，
     * prefix 目前是纯 ASCII 所以两边恰好相同，而「恰好相同」不是可以依赖的性质。
     *
     * @param prefix {@code {projectId}-{yyyyMMdd}}
     * @return 已用到的最大序号；一批都没有时返回 0
     */
    @Select("""
            SELECT COALESCE(MAX(CAST(SUBSTRING(upload_batch_no, CHAR_LENGTH(#{prefix}) + 2) AS SIGNED)), 0)
            FROM qlzg_material
            WHERE tenant_id = #{tenantId}
              AND project_id = #{projectId}
              AND upload_batch_no LIKE CONCAT(#{prefix}, '-%')
            """)
    Long selectMaxUploadBatchSeq(@Param("tenantId") Long tenantId,
                                 @Param("projectId") Long projectId,
                                 @Param("prefix") String prefix);

    /**
     * 只取正文
     *
     * <p>{@code text_content} 在 DO 上标了 {@code select = false}（理由见该字段注释），
     * 所以常规的 {@code selectById} 拿不到它。全文检索命中后要展示上下文、
     * 溯源要定位段落，都走这里。
     */
    default String selectTextContentById(Long id) {
        QlzgMaterialDO material = selectOne(new QueryWrapper<QlzgMaterialDO>()
                .select("id", "text_content")
                .eq("id", id));
        return material != null ? material.getTextContent() : null;
    }

    /**
     * 🔴 定稿后补入的资料 —— R28「特别事项说明」披露块的数据来源
     *
     * <p>判定基准是 {@code qlzg_material.create_time > qlzg_report.finalized_at}，
     * 🔴 <b>不是</b> {@code upload_batch_no}。两者不能互相替代：
     * 批次号是给<b>人</b>看的分组，时间戳是给<b>规则</b>用的判据。
     * 用批次号判会漏掉「同一批里既有定稿前的也有定稿后的」这种情形 ——
     * 而一次拖拽上传 20 份、跨过了定稿时刻，恰恰是最容易发生的。
     *
     * <p>🔴 {@code finalized_at} 取的是<b>首次</b>定稿时刻（{@code qlzg_report.finalized_at}
     * 只写一次、永不更新）。「报告已经交出去了、资料还在动」这个执业风险
     * 从第一次定稿就开始了；用「最近一次」会把「第一版交出后、第二版前补的资料」漏掉，
     * 而那恰恰是最需要披露的一批。
     */
    default List<QlzgMaterialDO> selectListCreatedAfter(Long projectId, LocalDateTime finalizedAt) {
        return selectList(new LambdaQueryWrapperX<QlzgMaterialDO>()
                .eq(QlzgMaterialDO::getProjectId, projectId)
                .gt(QlzgMaterialDO::getCreateTime, finalizedAt)
                .orderByAsc(QlzgMaterialDO::getCreateTime)
                .orderByAsc(QlzgMaterialDO::getId));
    }

    /**
     * 🔴 反查：这份文件被哪一行资料<b>认领</b> —— 直下签发的授权判据
     *
     * <p>方向是「由 {@code fileId} 找资料行」，不是「让前端传 {@code materialId}」。
     * 后者把授权判据交给调用方声明，而声明错了<b>不报错</b> ——
     * 只是把别人项目里的文件签了出去，两边都拿到 HTTP 200。
     *
     * <p>🔴 返回<b>编号最小的那一行</b>，不是「唯一的那一行」：秒传（{@code prepare} 发的
     * {@code reuseToken}）会让同一个 {@code infra_file.id} 被多行资料指向，
     * 所以 {@code selectOne} 在这里会抛 {@code TooManyResultsException} ——
     * 表现是「同一份字节第二次上传之后，第一份资料点不开了」，而两次上传之间毫无关系。
     * {@code LIMIT 1} 同时保证一个被 2 万行指着的文件不会被整表拉回堆里。
     *
     * <p>⚠️ 于是计量行的 {@code biz_id} 归到的是<b>认领方之一</b>（确定性地取最早那个），
     * 不一定是用户点的那一个。这个偏差是可接受的：出账按 {@code tenant_id} + {@code biz_type}
     * 聚合，秒传出来的多行在这两列上完全相同，账单上的金额一分不差；
     * 只有「哪一份资料被下载了」这条明细会指到同一批秒传里的另一行 ——
     * 而那几行本来就是同一份字节的两个名字。
     *
     * <p>走租户拦截器：资料行是本机构私有的，没有跨租户可见这一说
     * （与 {@code QlzgCaseMapper} 那条共享库纪律不同）。
     *
     * @return 没有资料行认领这个文件时返回 {@code null}，
     *         调用方落 {@code FILE_PRESIGN_OWNER_NOT_FOUND}
     */
    default QlzgMaterialDO selectFirstClaimantByFileId(Long fileId) {
        if (fileId == null) {
            return null;
        }
        List<QlzgMaterialDO> claimants = selectList(new LambdaQueryWrapperX<QlzgMaterialDO>()
                .eq(QlzgMaterialDO::getFileId, fileId)
                .orderByAsc(QlzgMaterialDO::getId)
                .last("LIMIT 1"));
        return claimants.isEmpty() ? null : claimants.get(0);
    }

}
