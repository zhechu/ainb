package cn.enlev.ainb.module.infra.framework.file.core.s3;

import cn.hutool.core.io.resource.ResourceUtil;
import cn.hutool.core.util.IdUtil;
import cn.enlev.ainb.framework.common.util.validation.ValidationUtils;
import cn.enlev.ainb.module.infra.framework.file.core.client.s3.S3FileClient;
import cn.enlev.ainb.module.infra.framework.file.core.client.s3.S3FileClientConfig;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SuppressWarnings("resource")
public class S3FileClientTest {

    @Test
    public void testPresignGetUrl_publicAccess_encodeUrlPath() {
        // 准备参数
        S3FileClientConfig config = new S3FileClientConfig();
        config.setDomain("http://127.0.0.1:48080");
        config.setEnablePublicAccess(true);
        S3FileClient client = new S3FileClient(0L, config);

        // 调用
        String result = client.presignGetUrl("avatar/中文 100%+文件.jpg", 300, null);

        // 断言。公开访问不签名，域名就是 config 里配的那个（别照抄下一个用例的 static.enlev.cn ——
        // 这条用例故意配的是本地域名，断言里写死 CDN 域名会让它永远红着）
        assertEquals("http://127.0.0.1:48080/avatar/%E4%B8%AD%E6%96%87%20100%25+%E6%96%87%E4%BB%B6.jpg", result);
    }

    @Test
    public void testPresignGetUrl_publicAccess_decodeDomainUrl() {
        // 准备参数
        S3FileClientConfig config = new S3FileClientConfig();
        config.setDomain("https://static.enlev.cn");
        config.setEnablePublicAccess(true);
        S3FileClient client = new S3FileClient(0L, config);

        // 调用
        String result = client.presignGetUrl("https://static.enlev.cn/avatar/%E4%B8%AD%E6%96%87%20100%25+%E6%96%87%E4%BB%B6.jpg?token=1", 300, null);

        // 断言
        assertEquals("https://static.enlev.cn/avatar/%E4%B8%AD%E6%96%87%20100%25+%E6%96%87%E4%BB%B6.jpg", result);
    }

    /**
     * 🔴 §11.14.1 判据 4（公开桶那一支）：{@code presign_id} 要出现在 URL 的 query 里。
     *
     * <p>公开桶没有签名，所以这里可以直接挂明文参数；私有桶不行，理由见
     * {@code S3FileClient#presignIdCacheControl} 的注释。
     * ⚠️ 对账 Job 的日志解析器必须<b>两种编码都认</b>，只认一种的话，
     * 换一次桶的公开/私有配置就会让整天的流量退回「暂估」。
     */
    @Test
    public void testPresignGetUrl_publicAccess_presignIdInQuery() {
        S3FileClientConfig config = new S3FileClientConfig();
        config.setDomain("https://static.enlev.cn");
        config.setEnablePublicAccess(true);
        S3FileClient client = new S3FileClient(0L, config);

        String result = client.presignGetUrl("avatar/a.jpg", 300, "0123456789abcdef0123456789abcdef");

        assertEquals("https://static.enlev.cn/avatar/a.jpg?presign_id=0123456789abcdef0123456789abcdef", result);
    }

    @Test
    public void testPresignGetUrl_privateAccess_rawPath() {
        // 准备参数
        S3FileClientConfig config = new S3FileClientConfig();
        config.setAccessKey("admin");
        config.setAccessSecret("password");
        config.setBucket("enlev");
        config.setDomain("http://127.0.0.1:9000/enlev");
        config.setEndpoint("http://127.0.0.1:9000");
        config.setEnablePathStyleAccess(true);
        config.setEnablePublicAccess(false);
        S3FileClient client = new S3FileClient(0L, config);
        client.init();

        // 调用
        String result = client.presignGetUrl("avatar/中文 100%+文件.jpg", 300, null);

        // 断言
        assertTrue(result.contains("/enlev/avatar/%E4%B8%AD%E6%96%87%20100%25"));
        assertTrue(result.contains("%E6%96%87%E4%BB%B6.jpg"));
        assertFalse(result.contains("%25E4%25B8%25AD"));
    }

    /**
     * 🔴 §11.14.1 判据 4（私有桶那一支）：{@code presign_id} 必须<b>参与签名</b>地出现在 query 里。
     *
     * <p>这条用例真正守的是「签名仍然有效」这件事——判据 4 的字面写法（签完再拼一个明文参数）
     * 在 SigV4 下会得到 {@code 403 SignatureDoesNotMatch}，而那个错<b>只在对象存储那一侧</b>，
     * 平台日志里一行都没有。这里能离线断言的是：
     * ① query 里带上了 {@code response-cache-control}，且它的值里含 {@code enlev-presign-id=<号>}；
     * ② {@code X-Amz-Signature} 仍然存在（说明 SDK 把它算进了签名）；
     * ③ 不带 presign_id 时那个参数一个都不出现（{@code upload} 的返回值与入库后的访问地址走这条）。
     */
    @Test
    public void testPresignGetUrl_privateAccess_presignIdSignedIntoQuery() {
        S3FileClientConfig config = new S3FileClientConfig();
        config.setAccessKey("admin");
        config.setAccessSecret("password");
        config.setBucket("enlev");
        config.setDomain("http://127.0.0.1:9000/enlev");
        config.setEndpoint("http://127.0.0.1:9000");
        config.setEnablePathStyleAccess(true);
        config.setEnablePublicAccess(false);
        S3FileClient client = new S3FileClient(0L, config);
        client.init();

        String presignId = "0123456789abcdef0123456789abcdef";
        String result = client.presignGetUrl("avatar/a.jpg", 300, presignId);

        assertTrue(result.contains("X-Amz-Signature="), "签名必须还在：" + result);
        assertTrue(result.contains("response-cache-control="), "覆盖参数必须进 query：" + result);
        // SDK 会把 Cache-Control 的值整体 URL 编码，所以这里断言的是编码后的形状
        assertTrue(result.contains(S3FileClient.PRESIGN_ID_DIRECTIVE)
                        || result.contains("enlev-presign-id"),
                "presign_id 的载体指令必须在 query 里：" + result);
        assertTrue(result.contains(presignId), "presign_id 本体必须在 query 里：" + result);

        String without = client.presignGetUrl("avatar/a.jpg", 300, null);
        assertFalse(without.contains("response-cache-control="), "不传号时不该多出这个参数：" + without);
    }

    @Test
    @Disabled // MinIO，如果要集成测试，可以注释本行
    public void testMinIO() throws Exception {
        S3FileClientConfig config = new S3FileClientConfig();
        // 配置成你自己的
        config.setAccessKey("admin");
        config.setAccessSecret("password");
        config.setBucket("enlevyuanma");
        config.setDomain(null);
        // 默认 9000 endpoint
        config.setEndpoint("http://127.0.0.1:9000");

        // 执行上传
        testExecuteUpload(config);
    }

    @Test
    @Disabled // 阿里云 OSS，如果要集成测试，可以注释本行
    public void testAliyun() throws Exception {
        S3FileClientConfig config = new S3FileClientConfig();
        // 配置成你自己的
        config.setAccessKey(System.getenv("ALIYUN_ACCESS_KEY"));
        config.setAccessSecret(System.getenv("ALIYUN_SECRET_KEY"));
        config.setBucket("yunai-aoteman");
        config.setDomain(null); // 如果有自定义域名，则可以设置。http://ali-oss.enlev.cn
        // 默认北京的 endpoint
        config.setEndpoint("oss-cn-beijing.aliyuncs.com");

        // 执行上传
        testExecuteUpload(config);
    }

    @Test
    @Disabled // 腾讯云 COS，如果要集成测试，可以注释本行
    public void testQCloud() throws Exception {
        S3FileClientConfig config = new S3FileClientConfig();
        // 配置成你自己的
        config.setAccessKey(System.getenv("QCLOUD_ACCESS_KEY"));
        config.setAccessSecret(System.getenv("QCLOUD_SECRET_KEY"));
        config.setBucket("aoteman-1255880240");
        config.setDomain(null); // 如果有自定义域名，则可以设置。http://tengxun-oss.enlev.cn
        // 默认上海的 endpoint
        config.setEndpoint("cos.ap-shanghai.myqcloud.com");

        // 执行上传
        testExecuteUpload(config);
    }

    @Test
    @Disabled // 七牛云存储，如果要集成测试，可以注释本行
    public void testQiniu() throws Exception {
        S3FileClientConfig config = new S3FileClientConfig();
        // 配置成你自己的
//        config.setAccessKey(System.getenv("QINIU_ACCESS_KEY"));
//        config.setAccessSecret(System.getenv("QINIU_SECRET_KEY"));
        config.setAccessKey("b7yvuhBSAGjmtPhMFcn9iMOxUOY_I06cA_p0ZUx8");
        config.setAccessSecret("kXM1l5ia1RvSX3QaOEcwI3RLz3Y2rmNszWonKZtP");
        config.setBucket("ruoyi-vue-pro");
        config.setDomain("http://127.0.0.1:48080"); // 如果有自定义域名，则可以设置。http://static.enlev.cn
        config.setEnablePathStyleAccess(false);
        // 默认上海的 endpoint
        config.setEndpoint("s3-cn-south-1.qiniucs.com");

        // 执行上传
        testExecuteUpload(config);
    }

    @Test
    @Disabled // 七牛云存储（读私有桶），如果要集成测试，可以注释本行
    public void testQiniu_privateGet() {
        S3FileClientConfig config = new S3FileClientConfig();
        // 配置成你自己的
//        config.setAccessKey(System.getenv("QINIU_ACCESS_KEY"));
//        config.setAccessSecret(System.getenv("QINIU_SECRET_KEY"));
        config.setAccessKey("b7yvuhBSAGjmtPhMFcn9iMOxUOY_I06cA_p0ZUx8");
        config.setAccessSecret("kXM1l5ia1RvSX3QaOEcwI3RLz3Y2rmNszWonKZtP");
        config.setBucket("ruoyi-vue-pro-private");
        config.setDomain("http://t151glocd.hn-bkt.clouddn.com"); // 如果有自定义域名，则可以设置。http://static.enlev.cn
        config.setEnablePathStyleAccess(false);
        // 默认上海的 endpoint
        config.setEndpoint("s3-cn-south-1.qiniucs.com");

        // 校验配置
        ValidationUtils.validate(Validation.buildDefaultValidatorFactory().getValidator(), config);
        // 创建 Client
        S3FileClient client = new S3FileClient(0L, config);
        client.init();
        // 执行生成 URL 签名
        String path = "output.png";
        String presignedUrl = client.presignGetUrl(path, 300, IdUtil.fastSimpleUUID());
        System.out.println(presignedUrl);
    }

    @Test
    @Disabled // 华为云存储，如果要集成测试，可以注释本行
    public void testHuaweiCloud() throws Exception {
        S3FileClientConfig config = new S3FileClientConfig();
        // 配置成你自己的
//        config.setAccessKey(System.getenv("HUAWEI_CLOUD_ACCESS_KEY"));
//        config.setAccessSecret(System.getenv("HUAWEI_CLOUD_SECRET_KEY"));
        config.setBucket("enlev");
        config.setDomain(null); // 如果有自定义域名，则可以设置。
        // 默认上海的 endpoint
        config.setEndpoint("obs.cn-east-3.myhuaweicloud.com");

        // 执行上传
        testExecuteUpload(config);
    }

    private void testExecuteUpload(S3FileClientConfig config) {
        // 校验配置
        ValidationUtils.validate(Validation.buildDefaultValidatorFactory().getValidator(), config);
        // 创建 Client
        S3FileClient client = new S3FileClient(0L, config);
        client.init();
        // 上传文件
        String path = IdUtil.fastSimpleUUID() + ".jpg";
        byte[] content = ResourceUtil.readBytes("file/erweima.jpg");
        String fullPath = client.upload(content, path, "image/jpeg");
        System.out.println("访问地址：" + fullPath);
        // 读取文件
        if (true) {
            byte[] bytes = client.getContent(path);
            System.out.println("文件内容：" + bytes.length);
        }
        // 删除文件
        if (false) {
            client.delete(path);
        }
    }

}
