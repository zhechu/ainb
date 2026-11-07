package cn.enlev.ainb.module.infra.framework.file.core.client.s3;

import cn.hutool.core.io.IoUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpUtil;
import cn.enlev.ainb.framework.common.util.http.HttpUtils;
import cn.enlev.ainb.module.infra.framework.file.core.client.AbstractFileClient;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.time.Duration;

/**
 * 基于 S3 协议的文件客户端，实现 MinIO、阿里云、腾讯云、七牛云、华为云等云服务
 *
 * @author 芋道源码
 */
public class S3FileClient extends AbstractFileClient<S3FileClientConfig> {

    private static final Duration EXPIRATION_DEFAULT = Duration.ofHours(24);

    /**
     * 私有桶：{@code presign_id} 藏在 {@code response-cache-control} 的值里，用这个指令名承载
     *
     * <p>🔴 与 {@link #PRESIGN_ID_QUERY_KEY} 是<b>同一件事的两种编码</b>，
     * 对账侧两个都要认。为什么是两种，见 {@code presignIdCacheControl} 的注释
     */
    public static final String PRESIGN_ID_DIRECTIVE = "enlev-presign-id";

    /** 公开桶：URL 没有签名，直接挂一个明文 query 参数 */
    public static final String PRESIGN_ID_QUERY_KEY = "presign_id";

    private S3Client client;
    private S3Presigner presigner;

    public S3FileClient(Long id, S3FileClientConfig config) {
        super(id, config);
    }

    @Override
    protected void doInit() {
        // 补全 domain
        if (StrUtil.isEmpty(config.getDomain())) {
            config.setDomain(buildDomain());
        }
        // 初始化 S3 客户端
        // 优先级：配置的 region > 从 endpoint 解析的 region > 默认值 us-east-1
        String regionStr = resolveRegion();
        Region region = Region.of(regionStr);
        AwsCredentialsProvider credentialsProvider = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(config.getAccessKey(), config.getAccessSecret()));
        URI endpoint = URI.create(buildEndpoint());
        URI presignerEndpoint = URI.create(buildPresignerEndpoint());
        S3Configuration serviceConfiguration = S3Configuration.builder() // Path-style 访问
                .pathStyleAccessEnabled(Boolean.TRUE.equals(config.getEnablePathStyleAccess()))
                .chunkedEncodingEnabled(false) // 禁用分块编码，参见 https://t.zsxq.com/kBy57
                .build();
        client = S3Client.builder()
                .credentialsProvider(credentialsProvider)
                .region(region)
                .endpointOverride(endpoint)
                .serviceConfiguration(serviceConfiguration)
                .build();
        presigner = S3Presigner.builder()
                .credentialsProvider(credentialsProvider)
                .region(region)
                .endpointOverride(presignerEndpoint)
                .serviceConfiguration(serviceConfiguration)
                .build();
    }

    @Override
    public String upload(byte[] content, String path, String type) {
        // 构造 PutObjectRequest
        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(config.getBucket())
                .key(path)
                .contentType(type)
                .contentLength((long) content.length)
                .build();
        // 上传文件
        client.putObject(putRequest, RequestBody.fromBytes(content));
        // 拼接返回路径
        return presignGetUrl(path, null, null);
    }

    @Override
    public void delete(String path) {
        DeleteObjectRequest deleteRequest = DeleteObjectRequest.builder()
                .bucket(config.getBucket())
                .key(path)
                .build();
        client.deleteObject(deleteRequest);
    }

    @Override
    public byte[] getContent(String path) {
        GetObjectRequest getRequest = GetObjectRequest.builder()
                .bucket(config.getBucket())
                .key(path)
                .build();
        return IoUtil.readBytes(client.getObject(getRequest));
    }

    @Override
    public Long getFileSize(String path) {
        return client.headObject(HeadObjectRequest.builder()
                .bucket(config.getBucket())
                .key(path)
                .build()).contentLength();
    }

    @Override
    public InputStream getContentStream(String path) {
        // 🔴 不做 IoUtil.readBytes：直接返回架在连接上的流，字节不进 JVM 堆（§13.7.4 第 5 条）
        return client.getObject(GetObjectRequest.builder()
                .bucket(config.getBucket())
                .key(path)
                .build());
    }

    @Override
    public String presignPutUrl(String path) {
        return presigner.presignPutObject(PutObjectPresignRequest.builder()
                .signatureDuration(EXPIRATION_DEFAULT)
                .putObjectRequest(b -> b.bucket(config.getBucket()).key(path)).build())
                .url().toString();
    }

    @Override
    public String presignGetUrl(String url, Integer expirationSeconds, String presignId) {
        // 1. 将 url 转换为 path
        // 完整 Domain URL 会解码还原为原始对象名；裸 path 约定已经是未编码的对象名
        boolean domainUrl = StrUtil.startWith(url, config.getDomain() + "/");
        String path = domainUrl ? StrUtil.removePrefix(url, config.getDomain() + "/") : url;
        if (domainUrl) {
            path = HttpUtils.removeUrlPathQueryAndFragment(path);
            path = HttpUtils.decodeUrlPath(path);
        }

        // 2.1 情况一：公开访问：无需签名
        // 考虑到老版本的兼容，所以必须是 config.getEnablePublicAccess() 为 false 时，才进行签名
        if (!BooleanUtil.isFalse(config.getEnablePublicAccess())) {
            String publicUrl = config.getDomain() + "/" + HttpUtils.encodeUrlPath(path);
            // 公开桶的 URL 本来就没有签名，query 里多一个参数不会被任何人校验，
            // 所以这里可以直接挂明文 —— 与下面私有桶那一支的绕法完全不同，理由见那里的注释
            if (StrUtil.isBlank(presignId)) {
                return publicUrl;
            }
            return publicUrl + (publicUrl.contains("?") ? "&" : "?") + PRESIGN_ID_QUERY_KEY + "=" + presignId;
        }

        // 2.2 情况二：私有访问：生成 GET 预签名 URL
        String finalPath = path;
        Duration expiration = expirationSeconds != null ? Duration.ofSeconds(expirationSeconds) : EXPIRATION_DEFAULT;
        GetObjectRequest.Builder getRequest = GetObjectRequest.builder()
                .bucket(config.getBucket())
                .key(finalPath);
        if (StrUtil.isNotBlank(presignId)) {
            getRequest.responseCacheControl(presignIdCacheControl(presignId));
        }
        URL signedUrl = presigner.presignGetObject(GetObjectPresignRequest.builder()
                .signatureDuration(expiration)
                .getObjectRequest(getRequest.build()).build())
                .url();
        return signedUrl.toString();
    }

    /**
     * 把 {@code presign_id} 装进 {@code Cache-Control} 覆盖参数的值里
     *
     * <h3>🔴 为什么是 {@code response-cache-control}，而不是直接往 URL 后面拼一个 {@code presign_id=…}</h3>
     * 方案 §1.9 坑 P2 的第 ③ 招写的是「把 {@code presign_id} 塞进签名 URL 的 query」，
     * §11.14.1 判据 4 进一步要求「它必须出现在 URL query 里且与落库值相等」。
     * 字面照做在 S3 上<b>物理不可能</b>：SigV4 的规范请求（canonical request）包含
     * <b>除 {@code X-Amz-Signature} 之外的全部 query 参数</b>，签完之后再追加一个未参与签名的参数，
     * 对象存储重算出的签名对不上，返回 {@code 403 SignatureDoesNotMatch} ——
     * 表现是「所有直链一律打不开」，而且报错在客户端、平台侧一行日志都没有。
     * 而 AWS SDK v2 的 {@code GetObjectRequest} 也<b>没有</b>「任意 query 参数」这个口子，
     * 只有 S3 规范里那六个 {@code response-*} 覆盖参数是有字段的。
     *
     * <p>这六个里挑 {@code response-cache-control} 的理由：
     * <ol>
     *   <li>它<b>参与签名</b>，所以不会 {@code SignatureDoesNotMatch}；</li>
     *   <li>它<b>原样出现在请求 URI 的 query 里</b>，而 S3 / MinIO 的访问日志记的就是请求行，
     *       于是对账 Job 能把它捞回来 —— 这正是判据 4 要的效果；</li>
     *   <li>它<b>不改变用户看得见的行为</b>：{@code response-content-disposition} 会改掉下载文件名，
     *       {@code response-content-type} 会让浏览器把 docx 当纯文本打开，
     *       而 {@code Cache-Control} 里的未知指令按 RFC 9111 一律被忽略。</li>
     * </ol>
     *
     * <p>⚠️ 顺带那个 {@code private} 不是凑数的：签名 URL 本来就不该进共享缓存
     * （代理缓存住它，等于把一份评估报告留在了公司出口的缓存盘上）。
     *
     * <p>🔴 <b>不要把这段"简化"成拼字符串</b>。它看着像多余的绕路，实际是唯一的通路。
     */
    private static String presignIdCacheControl(String presignId) {
        return "private, " + PRESIGN_ID_DIRECTIVE + "=" + presignId;
    }

    /**
     * 基于 bucket + endpoint 构建访问的 Domain 地址
     *
     * @return Domain 地址
     */
    private String buildDomain() {
        // 如果已经是 http 或者 https，则不进行拼接.主要适配 MinIO
        if (HttpUtil.isHttp(config.getEndpoint()) || HttpUtil.isHttps(config.getEndpoint())) {
            return StrUtil.format("{}/{}", config.getEndpoint(), config.getBucket());
        }
        // 阿里云、腾讯云、华为云都适合。七牛云比较特殊，必须有自定义域名
        return StrUtil.format("https://{}.{}", config.getBucket(), config.getEndpoint());
    }

    /**
     * 节点地址补全协议头
     *
     * @return 节点地址
     */
    private String buildEndpoint() {
        // 如果已经是 http 或者 https，则不进行拼接
        if (HttpUtil.isHttp(config.getEndpoint()) || HttpUtil.isHttps(config.getEndpoint())) {
            return config.getEndpoint();
        }
        return StrUtil.format("https://{}", config.getEndpoint());
    }

    /**
     * presigner 节点地址
     *
     * @return 节点地址
     */
    private String buildPresignerEndpoint() {
        // 补全 domain
        if (StrUtil.isEmpty(config.getDomain())) {
            config.setDomain(buildDomain());
        }

        if (Boolean.TRUE.equals(config.getEnablePathStyleAccess())) {
            return StrUtil.removeSuffix(config.getDomain(), StrUtil.format("/{}", config.getBucket()));
        }
        return StrUtil.replace(config.getDomain(), StrUtil.format("://{}.", config.getBucket()), "://");
    }

    /**
     * 解析 AWS 区域
     * 优先级：配置的 region > 从 endpoint 解析的 region > 默认值 us-east-1
     *
     * @return 区域字符串
     */
    private String resolveRegion() {
        // 1. 如果配置了 region，直接使用
        if (StrUtil.isNotEmpty(config.getRegion())) {
            return config.getRegion();
        }

        // 2.1 尝试从 endpoint 中解析 region
        String endpoint = config.getEndpoint();
        if (StrUtil.isEmpty(endpoint)) {
            return "us-east-1";
        }

        // 2.2 移除协议头（http:// 或 https://）
        String host = endpoint;
        if (HttpUtil.isHttp(endpoint) || HttpUtil.isHttps(endpoint)) {
            try {
                host = URI.create(endpoint).getHost();
            } catch (Exception e) {
                // 解析失败，使用默认值
                return "us-east-1";
            }
        }
        if (StrUtil.isEmpty(host)) {
            return "us-east-1";
        }

        // 3.1 AWS S3 格式：s3.us-west-2.amazonaws.com 或 s3.amazonaws.com
        if (host.contains("amazonaws.com")) {
            // 匹配 s3.{region}.amazonaws.com 格式
            if (host.startsWith("s3.") && host.contains(".amazonaws.com")) {
                String regionPart = host.substring(3, host.indexOf(".amazonaws.com"));
                if (StrUtil.isNotEmpty(regionPart) && !regionPart.equals("accelerate")) {
                    return regionPart;
                }
            }
            // s3.amazonaws.com 或 s3-accelerate.amazonaws.com 使用默认值
            return "us-east-1";
        }
        // 3.2 阿里云 OSS 格式：oss-cn-beijing.aliyuncs.com
        if (host.contains(S3FileClientConfig.ENDPOINT_ALIYUN)) {
            // 匹配 oss-{region}.aliyuncs.com 格式
            if (host.startsWith("oss-") && host.contains("." + S3FileClientConfig.ENDPOINT_ALIYUN)) {
                String regionPart = host.substring(4, host.indexOf("." + S3FileClientConfig.ENDPOINT_ALIYUN));
                if (StrUtil.isNotEmpty(regionPart)) {
                    return regionPart;
                }
            }
        }
        // 3.3 腾讯云 COS 格式：cos.ap-shanghai.myqcloud.com
        if (host.contains(S3FileClientConfig.ENDPOINT_TENCENT)) {
            // 匹配 cos.{region}.myqcloud.com 格式
            if (host.startsWith("cos.") && host.contains("." + S3FileClientConfig.ENDPOINT_TENCENT)) {
                String regionPart = host.substring(4, host.indexOf("." + S3FileClientConfig.ENDPOINT_TENCENT));
                if (StrUtil.isNotEmpty(regionPart)) {
                    return regionPart;
                }
            }
        }

        // 3.4 其他情况（MinIO、七牛云等）使用默认值
        return "us-east-1";
    }

}
