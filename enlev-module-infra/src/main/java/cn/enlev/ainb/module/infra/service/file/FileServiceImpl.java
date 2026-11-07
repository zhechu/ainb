package cn.enlev.ainb.module.infra.service.file;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.date.LocalDateTimeUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.http.HttpUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.api.file.FileRetentionChecker;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRegisterReqDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApi;
import cn.enlev.ainb.module.infra.api.metering.dto.FileUsageLogCreateReqDTO;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FileCreateReqVO;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FilePageReqVO;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FilePresignedUrlRespVO;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.redis.file.FileRelayTokenRedisDAO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.framework.file.core.client.FileClient;
import cn.enlev.ainb.module.infra.framework.file.core.utils.FilePathUtils;
import cn.enlev.ainb.module.infra.framework.file.core.utils.FileTypeUtils;
import com.google.common.annotations.VisibleForTesting;
import jakarta.annotation.Resource;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static cn.hutool.core.date.DatePattern.PURE_DATE_PATTERN;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.FILE_ACCESS_DENIED;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.FILE_NOT_EXISTS;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.FILE_RETENTION_LOCKED;

/**
 * 文件 Service 实现类
 *
 * @author 芋道源码
 */
@Service
@Slf4j
public class FileServiceImpl implements FileService {

    /**
     * 上传文件的前缀，是否包含日期（yyyyMMdd）
     *
     * 目的：按照日期，进行分目录
     */
    static boolean PATH_PREFIX_DATE_ENABLE = true;
    /**
     * 上传文件的后缀，是否启用
     *
     * 算法：当前时间戳（毫秒）+ 5 位随机数；目的是保证文件的唯一性，避免覆盖
     * 定制：可按需调整成 UUID、或者其他方式
     */
    static boolean PATH_SUFFIX_TIMESTAMP_ENABLE = false;
    /**
     * 后缀是否作为上级目录
     *
     * true：{@code yyyyMMdd/<后缀>/原文件名.ext}；保留原文件名
     * false：{@code yyyyMMdd/原文件名_<后缀>.ext}；后缀拼到文件名
     */
    static boolean PATH_SUFFIX_AS_DIRECTORY = true;

    /**
     * 读取用签名 URL 的 TTL 区间（秒）—— §1.9 坑 P2 给的是「默认 120 秒，可配 60–300」
     *
     * <p>🔴 上限不是实现细节，是<b>数据泄露的窗口上界</b>：签名 URL 会被转发到微信群里，
     * TTL 就是「转发出去之后，陌生人还能下载多久」。评估报告含委托方身份与资产明细。
     */
    static final int PRESIGN_GET_MIN_EXPIRE_SECONDS = 60;
    static final int PRESIGN_GET_DEFAULT_EXPIRE_SECONDS = 120;
    static final int PRESIGN_GET_MAX_EXPIRE_SECONDS = 300;

    /**
     * 读取用签名 URL 的默认有效期
     *
     * <p>⚠️ 写成<b>基本类型并带初值</b>，不是 {@code Integer}：纯 Mockito 的单元测试里
     * {@code @Value} 不被处理，装箱类型会是 {@code null}，于是「签发一个读取地址」
     * 在测试里 NPE、在生产里正常 —— 那种只在测试里炸的字段最难查。
     */
    @Value("${enlev.infra.file-presign.get-expire-seconds:" + PRESIGN_GET_DEFAULT_EXPIRE_SECONDS + "}")
    private int presignGetExpireSeconds = PRESIGN_GET_DEFAULT_EXPIRE_SECONDS;

    /**
     * 过堆中转的单次下载上限（MB）—— §1.9 B4 给的是「默认 200 MB，可配」
     *
     * <p>⚠️ 同上面那个字段：写成<b>基本类型并带初值</b>，纯 Mockito 的测试里
     * {@code @Value} 不被处理，装箱类型会是 {@code null}，于是「下载一个文件」
     * 在测试里 NPE、在生产里正常。
     */
    static final long RELAY_MAX_DOWNLOAD_DEFAULT_MB = 200;

    @Value("${enlev.infra.file-relay.max-download-mb:" + RELAY_MAX_DOWNLOAD_DEFAULT_MB + "}")
    private long relayMaxDownloadMb = RELAY_MAX_DOWNLOAD_DEFAULT_MB;

    @Resource
    private FileConfigService fileConfigService;

    /**
     * 计量入口（§11.14.1 判据 3 的落点）
     *
     * <p>🔴 走 {@code FileUsageApi} 而不是直接注入 {@code FileUsageLogService}：
     * 前者会把 {@code storageKind}（按 configId 解析）与 {@code userId} / {@code deptId}
     * （当前登录人 + 部门快照）一并补齐。绕开它就得在这里重抄一遍，
     * 而两份补全逻辑漂移的表现是「同一张表里两批行的口径不一样」——
     * 账单上看不出来，只有对账时才发现。
     */
    @Resource
    private FileUsageApi fileUsageApi;

    @Resource
    private FileMapper fileMapper;

    /**
     * 过堆中转下载的一次性令牌（缺陷 #111 的修法，理由见该类的注释）
     *
     * <p>🔴 铸令牌的入口<b>只有</b> {@link #presignGetUrl} 一处，销令牌的入口<b>只有</b>
     * {@link #isRelayDownloadAllowed} 一处。这是刻意的：铸令牌的前提是「已经过了
     * 登录态 + 租户比对 + 权限点 + 用途 + 反查认领方」五道闸，
     * 而那五道闸只在 {@code presignGetUrl} 的调用链上。
     * 把铸令牌开放给第二个入口，等于让「跳过五道闸直接发一个能下载任意文件的令牌」成为可能。
     *
     * <p>🔴 给本类加一个 {@code @Resource} 字段时，有<b>四个</b>独立测试上下文要一起补
     * {@code @MockitoBean}：{@code FileServiceImplTest} / {@code FileServiceImplRetentionTest}
     * / {@code DirectDownloadWhitelistTest} / {@code PresignMeteringReconcileTest}。
     * 漏一个的表现是那个类<b>整个</b>起不来（{@code BeanCreationException}），
     * 而报错里一个字都不提你刚加的那个字段。这一条在 #111 上实测踩过两次
     */
    @Resource
    private FileRelayTokenRedisDAO fileRelayTokenRedisDAO;

    /**
     * 业务侧的保留期 / 引用检查器（方案 §5.2 B9 第 ① 步）
     *
     * <p>🔴 用 {@link ObjectProvider} 而<b>不是</b>本类其余字段那样的 {@code @Resource List<...>}：
     * 一个实现都没有时，{@code List} 注入会让容器直接起不来
     * （{@code NoSuchBeanDefinitionException}），而 infra 是<b>被</b>依赖的一方 ——
     * 它不该要求「必须有人实现我这个 SPI」。实测这一条不是假设：
     * {@code FileServiceImplTest} 的上下文是 {@code @Import({FileServiceImpl.class})}，
     * 里面一个 checker 都没有。
     */
    @Autowired
    private ObjectProvider<FileRetentionChecker> retentionCheckers;

    @Override
    public PageResult<FileDO> getFilePage(FilePageReqVO pageReqVO) {
        return fileMapper.selectPage(pageReqVO);
    }

    @Override
    @SneakyThrows
    public String createFile(byte[] content, String name, String directory, String type, String bizType) {
        return uploadFile(content, name, directory, type, bizType).getUrl();
    }

    @Override
    @SneakyThrows
    public FileDO uploadFile(byte[] content, String name, String directory, String type, String bizType) {
        // 1.1 处理 name 的合法性，禁止携带目录路径
        name = FilePathUtils.validateFileName(name);

        // 1.2.1 处理 type 为空的情况
        if (StrUtil.isEmpty(type)) {
            type = FileTypeUtils.getMineType(content, name);
        }
        // 1.2.2 处理 name 为空的情况
        // 🔴 摘要在这里算一次、两处用：既给 name 兜底，也写进 infra_file.sha256（脚本 32）。
        //    刻意不挪进 if 里 —— 挪进去就变成「只有没给文件名的上传才有摘要」，
        //    而报告成文与计算成果表导出都是给了文件名的，正是最需要摘要的那两批。
        String sha256 = DigestUtil.sha256Hex(content);
        if (StrUtil.isEmpty(name)) {
            name = sha256;
        }
        if (StrUtil.isEmpty(FileUtil.extName(name))) {
            // 如果 name 没有后缀 type，则补充后缀
            String extension = FileTypeUtils.getExtension(type);
            if (StrUtil.isNotEmpty(extension)) {
                name = name + extension;
            }
        }

        // 2.1 生成上传的 path，需要保证唯一
        String path = generateUploadPath(name, directory);
        // 2.2 上传到文件存储器
        FileClient client = fileConfigService.getMasterFileClient();
        Assert.notNull(client, "客户端(master) 不能为空");
        // 🔴 入库前去掉 query：私有桶下 S3FileClient#upload 返回的是带签名的地址，
        //    而 infra_file.url 是「这一行是谁」的标识，不是「现在能不能打开」的凭证。
        //    存签名地址有两个后果，都不报错：① 签名 24 小时后失效，于是这一行的 url
        //    变成一个死链，界面上看还是正常的一串地址；② selectLatestByUrl 查库前会先
        //    removeUrlQuery，带 query 的存量值一律匹配不上，而匹配不上的表现是
        //    validateFileTenant「不比对、直接放行」—— B2 的租户校验就此静默失效。
        //    另外两条写入路径（createFile(FileCreateReqVO) / createFile(FileRegisterReqDTO)）
        //    一直都是这么做的，这里此前漏了。读取一律走 presign-get 现签。
        String url = HttpUtils.removeUrlQuery(client.upload(content, path, type));

        // 3. 保存到数据库
        FileDO file = new FileDO().setConfigId(client.getId())
                .setName(name).setPath(path).setUrl(url)
                .setType(type).setSize((long) content.length)
                // 🔴 这一列是【服务端自己算出来的】，所以它是一个证据。
                //    另两条写入路径（createFile(FileCreateReqVO) / createFile(FileRegisterReqDTO)）
                //    刻意不写它：那两条手里没有字节，能填的只有客户端申报的值，
                //    而「一份内容与摘要不符的文件在库里有一条看起来很可信的摘要」比 NULL 坏得多。
                .setSha256(sha256)
                // 🔴 ofStrict 不是 of：这是一条写入路径，值只能来自 Java 代码。
                //    拼错的常量用 of 会静默变成一次错误分账（文件落进 INFRA_COMMON，
                //    存储快照永远归不到真正的业务类型），全程 200 无异常。
                .setBizType(FileBizTypeEnum.ofStrict(bizType).getBizType())
                .setTenantId(TenantContextHolder.getTenantId());
        fileMapper.insert(file);
        return file;
    }

    @VisibleForTesting
    String generateUploadPath(String name, String directory) {
        // 1.1 处理 name 和 directory 的合法性
        name = FilePathUtils.validateFileName(name);
        FilePathUtils.validatePath(name);
        FilePathUtils.validateDirectory(directory);
        // 1.2 生成前缀、后缀
        String prefix = null;
        if (PATH_PREFIX_DATE_ENABLE) {
            prefix = LocalDateTimeUtil.format(LocalDateTimeUtil.now(), PURE_DATE_PATTERN);
        }
        String suffix = null;
        if (PATH_SUFFIX_TIMESTAMP_ENABLE) {
            // 5 位随机数，避免同一毫秒内的重复
            suffix = String.valueOf(System.currentTimeMillis()) + RandomUtil.randomInt(10000, 100000);
        }

        // 2.1 先拼接 suffix 后缀
        if (StrUtil.isNotEmpty(suffix)) {
            if (PATH_SUFFIX_AS_DIRECTORY) {
                name = suffix + StrUtil.SLASH + name;
            } else {
                String ext = FileUtil.extName(name);
                if (StrUtil.isNotEmpty(ext)) {
                    name = FileUtil.mainName(name) + StrUtil.C_UNDERLINE + suffix + StrUtil.DOT + ext;
                } else {
                    name = name + StrUtil.C_UNDERLINE + suffix;
                }
            }
        }
        // 2.2 再拼接 prefix 前缀
        if (StrUtil.isNotEmpty(prefix)) {
            name = prefix + StrUtil.SLASH + name;
        }
        // 2.3 最后拼接 directory 目录
        if (StrUtil.isNotEmpty(directory)) {
            name = directory + StrUtil.SLASH + name;
        }
        return name;
    }

    @Override
    @SneakyThrows
    public FilePresignedUrlRespVO presignPutUrl(String name, String directory) {
        // 1. 生成上传的 path，需要保证唯一
        String path = generateUploadPath(name, directory);

        // 2. 获取文件预签名地址
        FileClient fileClient = fileConfigService.getMasterFileClient();
        String uploadUrl = fileClient.presignPutUrl(path);
        String visitUrl = fileClient.presignGetUrl(path, null, null);
        return new FilePresignedUrlRespVO().setConfigId(fileClient.getId())
                .setPath(path).setUploadUrl(uploadUrl).setUrl(visitUrl);
    }

    @Override
    public FilePresignedGetRespDTO presignGetUrl(String url, Integer expirationSeconds,
                                                 FileUsagePresignContext context) {
        // 🔴 B2：签发前先比对租户。infra_file 带 @TenantIgnore，插件不会替我们加条件
        FileDO file = validateFileTenantForPresign(url);

        // 1. 夹 TTL（§1.9 坑 P2 的第 ① 招：默认 120 秒，可配 60–300）
        int expireSeconds = clampPresignExpire(expirationSeconds);
        // 2. 🔴 一次一签：每次请求都新铸一个号，不缓存、不复用、不按 URL 去重
        String presignId = IdUtil.fastSimpleUUID();

        // 3. 签名
        FileClient fileClient = fileConfigService.getMasterFileClient();
        String signedUrl;
        try {
            signedUrl = fileClient.presignGetUrl(url, expireSeconds, presignId);
        } catch (UnsupportedOperationException e) {
            // 🔴 B10：DB / LOCAL / FTP / SFTP 物理上没有 presign。回落成「带一次性令牌的中转地址」，
            //    而不是把 UnsupportedOperationException 继续抛给调用方 —— 理由见 relayFallback
            return relayFallback(file, url, expireSeconds);
        }

        // 4. 🔴 判据 3：签一次发，落一行 INTENT。放在这里而不是各个调用方，理由见接口注释
        recordPresignIntent(file, url, context, presignId);
        return new FilePresignedGetRespDTO().setUrl(signedUrl)
                .setPresignId(presignId).setExpireSeconds(expireSeconds).setPresigned(true);
    }

    /**
     * 非 S3 介质下的回落：铸一个一次性中转令牌，拼进那条中转地址的 query
     *
     * <h3>🔴 为什么回落做在【这一处】，而不是抛出去让四个调用方各自 catch</h3>
     * 此前它正是抛出去的，于是全仓有<b>四个</b> {@code catch (UnsupportedOperationException)}
     * （{@code QlzgFileAccessServiceImpl} / {@code QlzgMaterialServiceImpl} /
     * {@code QlzgReportComposeServiceImpl} / {@code QlzgTemplateDesignServiceImpl}），
     * 每一处都自己写一遍 {@code respVO.setUrl(file.getUrl())} ——
     * 也就是<b>四处各自 handing out 一条永久有效、匿名可拉、不校验租户的中转地址</b>。
     * 实测（2026-11-06，证据 {@code _logs/d19-relay.txt}）：不带任何身份、也不带 {@code tenant-id}，
     * 直接打一份<b>别的租户</b>的评估报告 docx，HTTP 200、6291 字节真的出去了。
     *
     * <p>收进这一处之后，「交出一条没有令牌的中转地址」在结构上就不可能了：
     * 拿不到 {@code FilePresignedGetRespDTO} 就没有地址，拿到了就一定带令牌。
     * 这与 {@link #recordPresignIntent} 放在签发处而不是各个调用方是同一条纪律
     * —— 靠 code review 和 grep 守的东西，迟早会被第五个调用方漏掉。
     *
     * <h3>🔴 这一支【不落 INTENT】</h3>
     * 那不是「一次失败的签发」，是能力回落。真实字节数由中转路由拷完之后记成
     * {@code meter_kind='RELAY'}（当场实测，比意图值准）。
     * 在这里补一行的话，私有化部署下<b>每一次读文件</b>都会在账单上出现两次。
     * 因此 {@code presignId} 也一并留空：它唯一的用途是让对账 Job 关联对象存储的访问日志，
     * 而中转下载压根不经过对象存储，没有日志可对。
     *
     * <h3>⚠️ {@code file == null} 时原样返回，不铸令牌</h3>
     * 库里查不到这一行 ⇒ 这个 URL 不是本平台的对象（例如 AI 生成的外链），
     * 它压根不打到中转路由上，没有令牌可铸、也不需要铸。
     * 顺带一说，即便有人拿一个查不到行的中转地址来打，
     * {@link #isRelayDownloadAllowed} 那边两条白名单也都命中不了（{@code file} 为 null ⇒
     * 第一条无从判、第二条没有令牌），照样 403。
     *
     * <h3>🔴 拼的是 {@code file.getUrl()}，不是调用方传进来的那个 {@code url}</h3>
     * 三条写入路径（{@link #uploadFile}、{@link #createFile(FileCreateReqVO)}、
     * {@code registerFile}）都先过一遍 {@code HttpUtils.removeUrlQuery}，
     * 所以库里那一列<b>永远不带 query</b> —— 于是这里可以用一个固定的 {@code "?"} 拼接，
     * 不需要判「已经有 query 了就改用 &」。
     * 而调用方传进来的那个 {@code url} 是<b>可能带 query 的</b>（租户比对刻意先
     * {@code removeUrlQuery} 再查库，就是为了接住 {@code …jpg?X-Amz-Signature=abc} 这种），
     * 拿它拼的话要么拼出两个 {@code ?}（后面那个参数名压根不存在，服务端读到 null ⇒ 静默 403），
     * 要么就得留一个 {@code contains("?")} 的分支去伺候一段本来就不该有的 query。
     *
     * @param expireSeconds 已夹进 60–300 的 TTL，与直链共用同一个区间
     */
    private FilePresignedGetRespDTO relayFallback(FileDO file, String url, int expireSeconds) {
        if (file == null) {
            return new FilePresignedGetRespDTO().setUrl(url);
        }
        String token = fileRelayTokenRedisDAO.mint(file.getConfigId(), file.getPath(),
                Duration.ofSeconds(expireSeconds));
        return new FilePresignedGetRespDTO()
                .setUrl(file.getUrl() + "?" + FileService.RELAY_TOKEN_PARAM + "=" + token)
                .setExpireSeconds(expireSeconds);
    }

    /**
     * 把 TTL 夹进 {@code [60, 300]} 秒
     *
     * <p>🔴 夹而不是抛：调用方传 3600 是一个<b>过时但无害</b>的写法（本仓三个调用点此前都写 3600），
     * 抛错会把「读文件」整条路径打断，而正确的处置是把签名收窄到安全区间、
     * 再把<b>实际生效值</b>返回给调用方（{@code FilePresignedGetRespDTO#expireSeconds}），
     * 让它转告前端。少了返回那一步，前端会拿着 3600 去算「还能用多久」，
     * 于是用户看到的是「明明没过期却 403」。
     *
     * <p>⚠️ 上限 300 是方案给的区间上界，不是随便挑的：签名 URL 会被转发到微信群里
     * （§1.9 坑 P2 的原话），TTL 就是「转发出去之后还能被陌生人下载多久」的上界。
     * 评估报告含委托方身份与资产明细，这个上界不该由某个调用方随手放宽 ——
     * 要放宽就改配置，改动会留在部署记录里。
     */
    private int clampPresignExpire(Integer expirationSeconds) {
        int requested = expirationSeconds != null ? expirationSeconds : presignGetExpireSeconds;
        return Math.max(PRESIGN_GET_MIN_EXPIRE_SECONDS, Math.min(requested, PRESIGN_GET_MAX_EXPIRE_SECONDS));
    }

    /**
     * 落一行 {@code meter_kind='INTENT'} 的意图计量
     *
     * <p>🔴 {@code bytes} / {@code bizType} / {@code storageKind} 一律<b>服务端自己取</b>，
     * 不收调用方给的：前端报的字节数可以被改成 0 来逃计量，而这个逃法不报错、不留日志。
     *
     * <p>⚠️ {@code file == null} 时<b>不落行、只 WARN</b>：库里没有这一行说明这个 URL
     * 不是本平台的对象（例如 AI 生成的外链），没有 {@code file_id} 可归因、
     * 也没有 {@code tenant_id} 可入账 —— 而 {@code fileId} 与 {@code tenantId} 都是 NOT NULL。
     * 硬落一行的唯一办法是编一个 file_id，那是把「统计不出来」换成「统计错了」，
     * §10.8 说得很清楚：前者危险得多，但后者<b>更难发现</b>。
     */
    private void recordPresignIntent(FileDO file, String url, FileUsagePresignContext context, String presignId) {
        if (file == null) {
            log.warn("[recordPresignIntent][URL({}) 在 infra_file 里没有对应记录，本次签发未计量 —— "
                    + "外部地址不计入任何租户的账单]", url);
            return;
        }
        if (file.getTenantId() == null && TenantContextHolder.getTenantId() == null) {
            // 存量行：tenant_id 是 I0 加列之前写的，全为 NULL。这些字节真实占着存储，
            // 却对每一个租户的账单都不可见 —— StorageSnapshotJob 每天把总数打成一条 WARN，
            // 出账前必须决定归属。这里同样只能 WARN：一行无主的计费流水比一次失败的签发危险得多
            log.warn("[recordPresignIntent][文件({}) 的 tenant_id 为空且当前无租户上下文，本次签发未计量]", file.getId());
            return;
        }
        FileUsageActionEnum action = FileUsageActionEnum.of(context.getAction());
        Assert.notNull(action, "签发读取地址的 action({}) 不是已知取值", context.getAction());

        FileUsageLogCreateReqDTO usage = new FileUsageLogCreateReqDTO();
        usage.setFileId(file.getId());
        usage.setConfigId(file.getConfigId());
        // 🔴 bizType 取文件自己的，不取上下文里的：它是「这笔流量记到哪个业务头上」的判据，
        //    也是过堆下载白名单的判据，两处口径必须是同一个来源
        usage.setBizType(StrUtil.blankToDefault(file.getBizType(), FileBizTypeEnum.INFRA_COMMON.getBizType()));
        usage.setBizId(context.getBizId());
        usage.setAction(action.getAction());
        usage.setBytes(file.getSize());
        usage.setMeterKind(FileUsageMeterKindEnum.INTENT.getMeterKind());
        usage.setPresignId(presignId);
        usage.setClientType(context.getClientType());
        // 🔴 显式带上归属租户：签发有可能发生在 TenantUtils.executeIgnore 里
        //    （模板设计器就是），那时拦截器不补这一列，而它是 NOT NULL
        usage.setTenantId(file.getTenantId() != null ? file.getTenantId() : TenantContextHolder.getTenantId());
        fileUsageApi.createFileUsageLog(usage);
    }

    @Override
    public void recordRelayDownload(FileDO file, long bytes, long durationMs) {
        if (file == null) {
            log.warn("[recordRelayDownload][中转下载吐出了 {} 字节，但这个路径在 infra_file 里没有记录，"
                    + "本次未计量 —— 没有 file_id 可归因、也没有 tenant_id 可入账]", bytes);
            return;
        }
        // 🔴 这条路由是 @TenantIgnore + @PermitAll：拦截器不补 tenant_id，也没有登录人可推。
        //    两个来源都空时只能 WARN，理由与 recordPresignIntent 里那一条完全相同
        Long tenantId = file.getTenantId() != null ? file.getTenantId() : TenantContextHolder.getTenantId();
        if (tenantId == null) {
            log.warn("[recordRelayDownload][文件({}) 的 tenant_id 为空且当前无租户上下文，"
                    + "本次中转下载（{} 字节）未计量]", file.getId(), bytes);
            return;
        }

        FileUsageLogCreateReqDTO usage = new FileUsageLogCreateReqDTO();
        usage.setFileId(file.getId());
        usage.setConfigId(file.getConfigId());
        usage.setBizType(StrUtil.blankToDefault(file.getBizType(), FileBizTypeEnum.INFRA_COMMON.getBizType()));
        usage.setAction(FileUsageActionEnum.DOWNLOAD.getAction());
        // 🔴 bytes 是实际计数值，meterKind 是 RELAY：这两个字段合起来才是「这笔流量准不准」的答案。
        //    actual_bytes 一律不设 —— 它只能由对账 Job 写（守卫 A1），而 RELAY 行压根不参与对账
        usage.setBytes(bytes);
        usage.setMeterKind(FileUsageMeterKindEnum.RELAY.getMeterKind());
        // ⚠️ bizId 留空：这条路由是匿名的，服务端无从知道这次下载与哪一行业务有关。
        //    编一个（例如反查认领方）会把「一次公章图的渲染」归到某个随机的机构行上，
        //    而出账按 tenant_id + biz_type 聚合，biz_id 只影响明细 —— 宁可如实留空
        usage.setDurationMs((int) Math.min(durationMs, Integer.MAX_VALUE));
        usage.setTenantId(tenantId);
        fileUsageApi.createFileUsageLog(usage);
    }

    /**
     * 签发前的租户校验，并<b>把命中的文件行返回来</b>给计量用
     *
     * <p>判据本体仍是 {@link #validateFileTenant(FileDO)}（进而 {@link #isFileVisible}），
     * 这里只多做一件事：把反查到的行留着。
     * {@code fileId} / {@code bizType} / {@code size} / {@code configId} / {@code tenantId}
     * 五个计量字段全从这一行取，🔴 一个都不从请求里取。
     * 校验完再查一次库是浪费，而两份判据各写一遍是等着它们漂移。
     *
     * @return 命中的文件行；库里没有这条 URL 时返回 {@code null}（外部地址，不拦也不计量）
     */
    private FileDO validateFileTenantForPresign(String url) {
        // 🔴 入库时 URL 的 query 已经被 HttpUtils.removeUrlQuery 去掉了（私有桶的签名参数），
        //    比对前必须同样处理，否则带签名参数的 URL 一律查不到 —— 而查不到的表现是「不比对、直接放行」
        FileDO file = fileMapper.selectLatestByUrl(HttpUtils.removeUrlQuery(url));
        if (file == null) {
            return null; // 可能是外部地址（例如 AI 生成的外链），不拦
        }
        validateFileTenant(file);
        return file;
    }

    @Override
    public Long createFile(FileCreateReqVO createReqVO) {
        // 1.1 校验参数的合法性
        FilePathUtils.validatePath(createReqVO.getPath());
        createReqVO.setName(FilePathUtils.validateFileName(createReqVO.getName()));
        // 1.2 处理 URL 的合法性，移除 URL 中的查询参数（例如签名参数），保证 URL 的唯一性
        createReqVO.setUrl(HttpUtils.removeUrlQuery(createReqVO.getUrl())); // 目的：移除私有桶情况下，URL 的签名参数

        // 2. 保存到数据库
        FileDO file = BeanUtils.toBean(createReqVO, FileDO.class);
        // 🔴 bizType 刻意不从 createReqVO 里取：这条是前端直传路径的回调，请求体整个由客户端拼，
        //    而 biz_type 是过堆下载白名单的判据 —— 可被写入方指定，白名单就形同虚设。
        //    前端直传上来的文件在 qlzg 侧由业务模块（例如 I1 的资料确认接口）另行归类。
        file.setBizType(FileBizTypeEnum.INFRA_COMMON.getBizType())
                .setTenantId(TenantContextHolder.getTenantId());
        fileMapper.insert(file);
        return file.getId();
    }

    @Override
    public Long createFile(FileRegisterReqDTO registerReqDTO) {
        // 1.1 校验参数的合法性，与前端直传那条路径同一套
        FilePathUtils.validatePath(registerReqDTO.getPath());
        String name = FilePathUtils.validateFileName(registerReqDTO.getName());
        // 1.2 移除 URL 中的签名参数，保证入库的 URL 是规范形态
        // 🔴 这一步不能省：presignGetUrl 比对租户是按 URL 反查记录的，
        //    入库带签名、查询去签名，两者永远对不上 —— 而「查不到」的表现是「不比对、直接放行」
        String url = HttpUtils.removeUrlQuery(registerReqDTO.getUrl());
        // 1.3 业务归类：认不出来直接抛，不静默兜到 INFRA_COMMON
        FileBizTypeEnum bizType = FileBizTypeEnum.ofStrict(registerReqDTO.getBizType());

        // 2. 保存到数据库
        // 🔴 tenantId 必须显式写：FileDO 带 @TenantIgnore，租户插件既不注入 WHERE 也不注入 INSERT 列，
        //    而 DefaultDBFieldHandler 从不填 tenantId。漏写的表现是这一行不属于任何租户，
        //    它占着存储却对每一个租户的账单都不可见。
        FileDO file = new FileDO().setConfigId(registerReqDTO.getConfigId())
                .setName(name).setPath(registerReqDTO.getPath()).setUrl(url)
                .setType(registerReqDTO.getType()).setSize(registerReqDTO.getSize())
                .setBizType(bizType.getBizType())
                .setTenantId(TenantContextHolder.getTenantId());
        fileMapper.insert(file);
        return file.getId();
    }

    @Override
    public FileDO getFile(Long id) {
        return validateFileExists(id);
    }

    @Override
    public List<FileDO> getVisibleFileList(Collection<Long> ids) {
        if (CollUtil.isEmpty(ids)) {
            return List.of();
        }
        // 🔴 selectByIds 是 MP 内置方法，同样不带租户条件（FileDO 有 @TenantIgnore），在 Java 里过滤
        return fileMapper.selectByIds(ids).stream().filter(this::isFileVisible).toList();
    }

    @Override
    public void deleteFile(Long id) throws Exception {
        // 1.1 校验存在
        FileDO file = validateFileExists(id);
        // 1.2 校验路径合法性，避免误删文件存储器中的其他文件
        FilePathUtils.validatePath(file.getPath());
        // 1.3 🔴 校验没被业务侧的保留期锁住（B9 第 ① 步）
        validateNotRetentionLocked(List.of(id));

        // 2. 🔴 只逻辑删记录，字节留给 FilePhysicalDeleteJob 在延迟窗口之后回收（B9 第 ② 步）
        //    原来是「先 client.delete(path) 真删对象存储、再 deleteById 逻辑删记录」：
        //    第二步一失败（或进程在两步之间被杀）就是「记录还在、字节没了」——
        //    记录指向一个空洞，而对象存储的删除不可撤销，30 年法定档案就这么消失了。
        //    调成「先逻辑删、后物删」之后最坏结果变成「记录 deleted = 1、字节还在」：
        //    泄漏一点存储，而不是丢掉一份档案。但那只是把不可逆变成【可重试】，
        //    误删仍然救不回来 —— 所以字节也不在这里删，而是留给 Job 在窗口
        //    （默认 7 天，配在 infra_job.handler_param 上）之后删。
        //    🔴 窗口内把这一行的 deleted 改回 0 就是一次完整的撤销：字节一个都没动过。
        // ⚠️ 代价说清楚：窗口内直连对象存储的那个 URL 仍然取得到字节（走后端中转的
        //    /infra/file/{configId}/get/** 已经取不到了 —— 它按 deleted = 0 查记录）。
        //    公共读的桶上这是一段真实的暴露期，所以窗口必须可配、且默认值落在 Job 的注册行上，
        //    让运维在「定时任务」页面上看得见它，而不是埋在某个 yaml 里。
        // ⚠️ 顺序与窗口都拦不住「有人主动来删」。真正拦住主动删除的是上面那道 1.3；
        //    闸 G-09 剩下的档案语义（清单齐备、chain_hash_final）在 I31。
        fileMapper.deleteById(id);
    }

    @Override
    public void deleteFileList(List<Long> ids) {
        // 删除文件
        List<FileDO> files = fileMapper.selectByIds(ids);
        // 🔴 selectByIds 同样不带租户条件（@TenantIgnore），逐个补上，否则批量删除就是一个跨租户入口
        files.forEach(this::validateFileTenant);
        for (FileDO file : files) {
            FilePathUtils.validatePath(file.getPath());
        }
        // 🔴 一次性把整批交给检查器，而不是一份一份地问：
        //    批量入口上「报出第一个锁住的、用户改完再撞上第二个」是最磨人的失败方式，
        //    而 FILE_RETENTION_LOCKED 的占位符就是为「一次列全」留的
        validateNotRetentionLocked(ids);
        // 🔴 与 deleteFile 同一条纪律：只逻辑删，字节交给 FilePhysicalDeleteJob。
        //    批量入口更要如此 —— 一次误勾 200 个文件，立即物删就是 200 个不可撤销
        fileMapper.deleteByIds(ids);
    }

    /**
     * 这批文件里有没有被业务侧的保留期 / 引用锁住的，有就整批不删
     *
     * <p>🔴 位置在<b>任何写操作之前</b>：{@code deleteByIds} 是逻辑删，
     * 先删一半再发现锁着，剩下的一半已经 {@code deleted = 1} 了 ——
     * 一次「部分成功」的批量删除比一次干净的失败难收拾得多。
     *
     * <p>⚠️ 检查器抛出的异常<b>不</b>在这里兜：那是它自己炸了（库连不上、SQL 写错），
     * 应该让它响出去变成一次看得见的失败。这里只处理它<b>如实回答</b>「锁着」的那一支。
     */
    private void validateNotRetentionLocked(Collection<Long> ids) {
        if (CollUtil.isEmpty(ids)) {
            return;
        }
        Map<Long, String> locked = new LinkedHashMap<>();
        retentionCheckers.orderedStream().forEach(checker -> {
            Map<Long, String> found = checker.findLockedFiles(ids);
            // 🔴 判 null 而不是假定实现守约：SPI 的约定写在接口注释里，
            //    而约定拦不住一个返回 null 的实现 —— 那会变成删除入口上的一次 NPE（500），
            //    把「这份文件在保留期内」这句本该说给用户听的话整个盖掉
            if (found != null) {
                found.forEach(locked::putIfAbsent);
            }
        });
        if (locked.isEmpty()) {
            return;
        }
        throw exception(FILE_RETENTION_LOCKED, locked.entrySet().stream()
                .map(entry -> "文件 " + entry.getKey() + "（" + entry.getValue() + "）")
                .collect(Collectors.joining("；")));
    }

    private FileDO validateFileExists(Long id) {
        FileDO fileDO = fileMapper.selectById(id);
        if (fileDO == null) {
            throw exception(FILE_NOT_EXISTS);
        }
        validateFileTenant(fileDO);
        return fileDO;
    }

    /**
     * 校验文件属于当前租户（方案 §1.9 B2 的「读取时由调用方自己加租户条件」）
     *
     * <p>🔴 判据本体在 {@link #isFileVisible}，这里只负责把「不可见」翻译成异常。
     * 之所以要拆出来：{@link #getVisibleFileList} 需要的是<b>过滤</b>而不是抛错，
     * 两处各写一遍判据就是等着它们漂移 —— 而漂移的表现是「有的入口能看见跨租户文件、有的不能」，
     * 谁都不会当成 bug 报。
     */
    private void validateFileTenant(FileDO file) {
        if (!isFileVisible(file)) {
            log.warn("[validateFileTenant][文件({}) 属于租户({})，当前登录租户({})，已拒绝]",
                    file.getId(), file.getTenantId(), TenantContextHolder.getTenantId());
            throw exception(FILE_ACCESS_DENIED);
        }
    }

    /**
     * 🔴 文件对当前租户是否可见 —— 全仓<b>唯一</b>一份判据
     *
     * <p>三种情况可见：① 没有租户上下文（租户功能关闭、单元测试）；② 显式声明了跨租户
     * （{@code TenantContextHolder.isIgnore()}，定时任务与 MQ 消费走这条）；
     * ③ 文件的 {@code tenant_id} 为 NULL，即建列之前的存量行。
     * ③ 是一个刻意的妥协 —— 把存量行判成「谁的都不是」会让升级后所有历史文件当场消失，
     * 而这一列本来就是为「可空以兼容存量」设计的。新写入的行一定会带上租户，
     * 所以这个口子随存量自然消退，不需要一次数据迁移去堵。
     *
     * <p>🔴 判据必须在 Java 里做：{@code FileDO} 带 {@code @TenantIgnore}，
     * {@code FileMapper} 的每一条查询（含 MP 内置的 {@code selectByIds}）都<b>不会</b>被插件加租户条件。
     */
    private boolean isFileVisible(FileDO file) {
        if (TenantContextHolder.isIgnore()) {
            return true;
        }
        Long tenantId = TenantContextHolder.getTenantId();
        return tenantId == null || file.getTenantId() == null || tenantId.equals(file.getTenantId());
    }

    @Override
    public boolean isRelayDownloadAllowed(Long configId, String path, FileDO file, String relayToken) {
        // 白名单第一条：biz_type 命中（目前只有 QLZG_SEAL）—— 服务端渲染期注入公章图，
        // 没有浏览器参与，铸不出令牌也不需要令牌
        if (file != null && FileBizTypeEnum.of(file.getBizType()).isRelayWhitelisted()) {
            return true;
        }
        // 白名单第二条：带一个有效的一次性令牌，由 presignGetUrl 在介质不支持 presign 时铸。
        // 🔴 核销是【破坏性】的：返回 true 的同时令牌已经没了，同一个令牌第二次来一律 false
        return fileRelayTokenRedisDAO.consume(relayToken, configId, path);
    }

    @Override
    public long getRelayMaxDownloadBytes() {
        long mb = relayMaxDownloadMb;
        if (mb <= 0) {
            // 🔴 兜回默认值而不是照用它：0 会让「所有中转下载一律 413」，
            //    而这条路由承载的是公章图（I30 的渲染期注入）与私有化非 S3 部署下的<b>全部</b>图片 ——
            //    一个笔误的配置项能把它们一起关掉，且 HTTP 状态码是「合法」的 413，看不出是配错了
            log.warn("[getRelayMaxDownloadBytes][enlev.infra.file-relay.max-download-mb 配成了({})，"
                    + "已兜回默认 {} MB]", relayMaxDownloadMb, RELAY_MAX_DOWNLOAD_DEFAULT_MB);
            mb = RELAY_MAX_DOWNLOAD_DEFAULT_MB;
        }
        return mb * 1024 * 1024;
    }

    @Override
    public Long getFileSize(Long configId, String path) {
        FilePathUtils.validatePath(path);
        return getFileClientAsserted(configId).getFileSize(path);
    }

    @Override
    public InputStream getFileContentStream(Long configId, String path) throws Exception {
        FilePathUtils.validatePath(path);
        // 🔴 返回的流由调用方负责关闭（try-with-resources）。S3 的实现架在 HTTP 连接上，
        //    漏关就把连接漏出池外，症状是「抽取任务全部超时」而对象存储一切正常。
        return getFileClientAsserted(configId).getContentStream(path);
    }

    private FileClient getFileClientAsserted(Long configId) {
        FileClient client = fileConfigService.getFileClient(configId);
        Assert.notNull(client, "客户端({}) 不能为空", configId);
        return client;
    }

    @Override
    public FileDO getFileByConfigIdAndPath(Long configId, String path) {
        return fileMapper.selectLatestByConfigIdAndPath(configId, path);
    }

}
