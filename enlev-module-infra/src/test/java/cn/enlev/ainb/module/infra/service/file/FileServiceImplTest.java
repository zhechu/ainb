package cn.enlev.ainb.module.infra.service.file;

import cn.hutool.core.io.resource.ResourceUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.object.ObjectUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.framework.test.core.util.AssertUtils;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApi;
import cn.enlev.ainb.module.infra.api.metering.dto.FileUsageLogCreateReqDTO;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FileCreateReqVO;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FilePageReqVO;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.redis.file.FileRelayTokenRedisDAO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.framework.file.core.client.FileClient;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static cn.enlev.ainb.framework.common.util.date.LocalDateTimeUtils.buildTime;
import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.framework.test.core.util.RandomUtils.*;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.FILE_ACCESS_DENIED;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.FILE_NOT_EXISTS;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.FILE_PATH_INVALID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;

@Import({FileServiceImpl.class})
public class FileServiceImplTest extends BaseDbUnitTest {

    @Resource
    private FileServiceImpl fileService;

    @Resource
    private FileMapper fileMapper;

    @MockitoBean
    private FileConfigService fileConfigService;

    /**
     * 🔴 计量 API 必须被 mock 掉：{@code FileServiceImpl#presignGetUrl} 每签一次就调它一次，
     * 而这个上下文是 {@code @Import({FileServiceImpl.class})}，里面没有 {@code FileUsageApiImpl}
     */
    @MockitoBean
    private FileUsageApi fileUsageApi;

    /**
     * 🔴 中转令牌也必须 mock 掉，理由同上：这个上下文里没有 Redis。
     *
     * <p>⚠️ 代价是「令牌真的能一次性消费掉」这件事在本类里<b>验不了</b> ——
     * 那要靠 {@code DirectDownloadWhitelistTest}（它有 H2，但 Redis 同样是 mock 的）
     * 与真机端到端。本类能验的是<b>调用契约</b>：
     * 铸令牌时传的是不是夹过的那个 TTL、销令牌时传的是不是同一组 {@code (token, configId, path)}。
     * 传错一组的表现是「令牌有效但路径对不上 → 403」，看着像令牌丢了，极难查。
     */
    @MockitoBean
    private FileRelayTokenRedisDAO fileRelayTokenRedisDAO;

    @BeforeEach
    public void setUp() {
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_AS_DIRECTORY = true;
    }

    @Test
    public void testGetFilePage() {
        // mock 数据
        FileDO dbFile = randomPojo(FileDO.class, o -> { // 等会查询到
            o.setPath("yunai");
            o.setType("image/jpg");
            o.setCreateTime(buildTime(2021, 1, 15));
        });
        fileMapper.insert(dbFile);
        // 测试 path 不匹配
        fileMapper.insert(ObjectUtils.cloneIgnoreId(dbFile, o -> o.setPath("tudou")));
        // 测试 type 不匹配
        fileMapper.insert(ObjectUtils.cloneIgnoreId(dbFile, o -> {
            o.setType("image/png");
        }));
        // 测试 createTime 不匹配
        fileMapper.insert(ObjectUtils.cloneIgnoreId(dbFile, o -> {
            o.setCreateTime(buildTime(2020, 1, 15));
        }));
        // 准备参数
        FilePageReqVO reqVO = new FilePageReqVO();
        reqVO.setPath("yunai");
        reqVO.setType("jp");
        reqVO.setCreateTime((new LocalDateTime[]{buildTime(2021, 1, 10), buildTime(2021, 1, 20)}));

        // 调用
        PageResult<FileDO> pageResult = fileService.getFilePage(reqVO);
        // 断言
        assertEquals(1, pageResult.getTotal());
        assertEquals(1, pageResult.getList().size());
        AssertUtils.assertPojoEquals(dbFile, pageResult.getList().get(0));
    }

    /**
     * 文件管理页必须是租户内的：infra_file 带 @TenantIgnore，插件不会替我们加条件，
     * 而 infra:file:query 是随租户套餐下发的，每个租户管理员都点得进来。
     */
    @Test
    public void testGetFilePage_只看本租户() {
        fileMapper.insert(randomPojo(FileDO.class, o -> o.setPath("own").setTenantId(121L)));
        fileMapper.insert(randomPojo(FileDO.class, o -> o.setPath("other").setTenantId(122L)));
        FilePageReqVO reqVO = new FilePageReqVO();

        TenantContextHolder.setTenantId(121L);
        try {
            PageResult<FileDO> result = fileService.getFilePage(reqVO);
            assertEquals(1, result.getTotal());
            assertEquals("own", result.getList().get(0).getPath());
        } finally {
            TenantContextHolder.clear();
        }

        // 没有租户上下文（租户功能关闭、平台级任务）时不加条件，行为与加列之前一致
        assertEquals(2, fileService.getFilePage(reqVO).getTotal());
    }

    /**
     * content、name、directory、type 都非空
     */
    @Test
    public void testCreateFile_success_01() throws Exception {
        // 准备参数
        byte[] content = ResourceUtil.readBytes("file/erweima.jpg");
        String name = "单测文件名";
        String directory = randomString();
        String type = "image/jpeg";
        // mock Master 文件客户端
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        String url = randomString();
        AtomicReference<String> pathRef = new AtomicReference<>();
        when(client.upload(same(content), argThat(path -> {
            assertTrue(path.matches(directory + "/\\d{8}/\\d+/" + name + ".jpg"));
            pathRef.set(path);
            return true;
        }), eq(type))).thenReturn(url);
        when(client.getId()).thenReturn(10L);
        // 调用
        String result = fileService.createFile(content, name, directory, type);
        // 断言
        assertEquals(result, url);
        // 校验数据
        FileDO file = fileMapper.selectOne(FileDO::getUrl, url);
        assertEquals(10L, file.getConfigId());
        assertEquals(pathRef.get(), file.getPath());
        assertEquals(url, file.getUrl());
        assertEquals(type, file.getType());
        assertEquals(content.length, file.getSize());
    }

    /**
     * content 非空，其它都空
     */
    @Test
    public void testCreateFile_success_02() throws Exception {
        // 准备参数
        byte[] content = ResourceUtil.readBytes("file/erweima.jpg");
        // mock Master 文件客户端
        String type = "image/jpeg";
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        String url = randomString();
        AtomicReference<String> pathRef = new AtomicReference<>();
        when(client.upload(same(content), argThat(path -> {
            assertTrue(path.matches("\\d{8}/\\d+/6318848e882d8a7e7e82789d87608f684ee52d41966bfc8cad3ce15aad2b970e\\.jpg"));
            pathRef.set(path);
            return true;
        }), eq(type))).thenReturn(url);
        when(client.getId()).thenReturn(10L);
        // 调用
        String result = fileService.createFile(content, null, null, null);
        // 断言
        assertEquals(result, url);
        // 校验数据
        FileDO file = fileMapper.selectOne(FileDO::getUrl, url);
        assertEquals(10L, file.getConfigId());
        assertEquals(pathRef.get(), file.getPath());
        assertEquals(url, file.getUrl());
        assertEquals(type, file.getType());
        assertEquals(content.length, file.getSize());
    }

    /**
     * 🔴 删除只逻辑删记录，<b>一个字节都不碰</b> —— 物删交给 {@code FilePhysicalDeleteJob}
     *
     * <p>方案 §5.2 B9 第 ② 步的「延迟窗口」就靠这一条成立：窗口内把 {@code deleted}
     * 改回 0 是一次完整的撤销，因为字节从来没动过。
     * 一旦这里又把 {@code client.delete} 加回来，撤销就变成「记录回来了、文件是空的」——
     * 而界面上看不出区别，用户要到打开那份报告时才发现。
     */
    @Test
    public void testDeleteFile_success() throws Exception {
        // mock 数据
        FileDO dbFile = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("tudou.jpg"));
        fileMapper.insert(dbFile);// @Sql: 先插入出一条存在的数据
        // 准备参数
        Long id = dbFile.getId();

        // 调用
        fileService.deleteFile(id);
        // 校验数据不存在了
        assertNull(fileMapper.selectById(id));
        // 🔴 校验：连存储客户端都没去取过。不是「取了但没删」——
        //    getFileClient 本身会读 infra_file_config，而删除路径上压根不需要它
        verify(fileConfigService, never()).getFileClient(any());
    }

    @Test
    public void testDeleteFile_notExists() {
        // 准备参数
        Long id = randomLongId();

        // 调用, 并断言异常
        assertServiceException(() -> fileService.deleteFile(id), FILE_NOT_EXISTS);
    }

    @Test
    public void testDeleteFile_pathInvalid() {
        // mock 数据
        FileDO dbFile = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("../tudou.jpg"));
        fileMapper.insert(dbFile);

        // 调用，并断言异常
        assertServiceException(() -> fileService.deleteFile(dbFile.getId()), FILE_PATH_INVALID);
    }

    /**
     * 批量删除同样只逻辑删记录、不碰字节。
     *
     * <p>🔴 这一条比单个删除更要紧：批量入口上一次误勾就是几十上百个文件，
     * 立即物删等于几十上百个不可撤销。而它在旧代码里是<b>循环</b>调
     * {@code client.delete} 的 —— 中间任何一个失败，前面的已经真删了、后面的没删，
     * 一次「部分成功」的物删，谁都说不清到底删掉了哪些。
     */
    @Test
    public void testDeleteFileList_不碰字节() {
        FileDO a = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("a.jpg").setTenantId(121L));
        FileDO b = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("b.jpg").setTenantId(121L));
        fileMapper.insert(a);
        fileMapper.insert(b);
        TenantContextHolder.setTenantId(121L);
        try {
            fileService.deleteFileList(List.of(a.getId(), b.getId()));

            assertNull(fileMapper.selectById(a.getId()));
            assertNull(fileMapper.selectById(b.getId()));
            verify(fileConfigService, never()).getFileClient(any());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 读文件内容只有流式这一个入口 —— §1.9 B4
     *
     * <p>🔴 断言的是「同一个流对象」，<b>不是</b>「字节内容相等」：后一种写法在实现偷偷改成
     * {@code getContent} + 包一层 {@code ByteArrayInputStream} 时照样绿，
     * 而那次偷偷改动的后果是整个文件重新入堆。{@code assertSame} + 那条 {@code never()}
     * 一起才把「不过堆」这件事钉住。
     */
    @Test
    public void testGetFileContentStream() throws Exception {
        // 准备参数
        Long configId = 10L;
        String path = "tudou.jpg";
        // mock 方法
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);
        InputStream stream = new ByteArrayInputStream(new byte[]{1, 2, 3});
        when(client.getContentStream(eq("tudou.jpg"))).thenReturn(stream);

        // 调用
        assertSame(stream, fileService.getFileContentStream(configId, path));
        // 断言
        verify(client, never()).getContent(any());
    }

    @Test
    public void testGetFileContentStream_pathInvalid() {
        // 准备参数
        Long configId = 10L;
        String path = "../tudou.jpg";

        // 调用，并断言异常
        assertServiceException(() -> fileService.getFileContentStream(configId, path), FILE_PATH_INVALID);
    }

    @Test
    public void testGetFileByConfigIdAndPath() {
        // mock 数据
        FileDO dbFile = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("avatar/中文 100%+文件.jpg"));
        fileMapper.insert(dbFile);
        FileDO latestFile = ObjectUtils.cloneIgnoreId(dbFile, o -> o.setName("最新文件名.jpg"));
        fileMapper.insert(latestFile);
        fileMapper.insert(ObjectUtils.cloneIgnoreId(dbFile, o -> o.setPath("avatar/other.jpg")));
        fileMapper.insert(ObjectUtils.cloneIgnoreId(dbFile, o -> o.setConfigId(20L)));

        // 调用
        FileDO result = fileService.getFileByConfigIdAndPath(10L, "avatar/中文 100%+文件.jpg");

        // 断言
        AssertUtils.assertPojoEquals(latestFile, result);
    }

    @Test
    public void testCreateFileByPresignedPath_success() {
        // 准备参数
        FileCreateReqVO reqVO = randomPojo(FileCreateReqVO.class, o -> {
            o.setPath("avatar/test.jpg");
            o.setName("test.jpg");
            o.setUrl("https://www.enlev.cn/test.jpg?token=123");
        });

        // 调用
        Long fileId = fileService.createFile(reqVO);

        // 断言
        FileDO file = fileMapper.selectById(fileId);
        assertEquals("avatar/test.jpg", file.getPath());
        assertEquals("test.jpg", file.getName());
        assertEquals("https://www.enlev.cn/test.jpg", file.getUrl());
    }

    @Test
    public void testCreateFileByPresignedPath_nameInvalid() {
        // 准备参数
        FileCreateReqVO reqVO = randomPojo(FileCreateReqVO.class, o -> {
            o.setPath("avatar/test.jpg");
            o.setName("../test.jpg");
        });

        // 调用，并断言异常
        assertServiceException(() -> fileService.createFile(reqVO), FILE_PATH_INVALID);
    }

    @Test
    public void testCreateFileByPresignedPath_pathInvalid() {
        // 准备参数
        FileCreateReqVO reqVO = randomPojo(FileCreateReqVO.class, o -> {
            o.setPath("../test.jpg");
            o.setName("test.jpg");
        });

        // 调用，并断言异常
        assertServiceException(() -> fileService.createFile(reqVO), FILE_PATH_INVALID);
    }

    @Test
    public void testGenerateUploadPath_AllEnabled() {
        // 准备参数
        String name = "test.jpg";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：avatar/yyyyMMdd/{时间戳+随机数}/test.jpg
        assertTrue(path.startsWith(directory + "/"));
        // 包含日期格式：8 位数字，如 20240517
        assertTrue(path.matches(directory + "/\\d{8}/\\d+/test\\.jpg"));
    }

    @Test
    public void testGenerateUploadPath_PrefixEnabled_SuffixDisabled() {
        // 准备参数
        String name = "test.jpg";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = false;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：avatar/yyyyMMdd/test.jpg
        assertTrue(path.startsWith(directory + "/"));
        // 包含日期格式：8 位数字，如 20240517
        assertTrue(path.matches(directory + "/\\d{8}/test\\.jpg"));
    }

    @Test
    public void testGenerateUploadPath_PrefixDisabled_SuffixEnabled() {
        // 准备参数
        String name = "test.jpg";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = false;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：avatar/{时间戳+随机数}/test.jpg
        assertTrue(path.startsWith(directory + "/"));
        assertTrue(path.matches(directory + "/\\d+/test\\.jpg"));
    }

    @Test
    public void testGenerateUploadPath_AllDisabled() {
        // 准备参数
        String name = "test.jpg";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = false;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = false;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：avatar/test.jpg
        assertEquals(directory + "/" + name, path);
    }

    @Test
    public void testGenerateUploadPath_NoExtension() {
        // 准备参数
        String name = "test";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：avatar/yyyyMMdd/{时间戳+随机数}/test
        assertTrue(path.startsWith(directory + "/"));
        assertTrue(path.matches(directory + "/\\d{8}/\\d+/test"));
    }

    @Test
    public void testGenerateUploadPath_DirectoryNull() {
        // 准备参数
        String name = "test.jpg";
        String directory = null;
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：yyyyMMdd/{时间戳+随机数}/test.jpg
        assertTrue(path.matches("\\d{8}/\\d+/test\\.jpg"));
    }

    @Test
    public void testGenerateUploadPath_SuffixAsName_AllEnabled() {
        // 准备参数
        String name = "test.jpg";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_AS_DIRECTORY = false;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：avatar/yyyyMMdd/test_{时间戳+随机数}.jpg
        assertTrue(path.matches(directory + "/\\d{8}/test_\\d+\\.jpg"));
    }

    @Test
    public void testGenerateUploadPath_SuffixAsName_PrefixDisabled() {
        // 准备参数
        String name = "test.jpg";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = false;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_AS_DIRECTORY = false;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：avatar/test_{时间戳+随机数}.jpg
        assertTrue(path.matches(directory + "/test_\\d+\\.jpg"));
    }

    @Test
    public void testGenerateUploadPath_SuffixAsName_NoExtension() {
        // 准备参数
        String name = "test";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_AS_DIRECTORY = false;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：avatar/yyyyMMdd/test_{时间戳+随机数}
        assertTrue(path.matches(directory + "/\\d{8}/test_\\d+"));
    }

    @Test
    public void testGenerateUploadPath_FileNameInvalid() {
        // 准备参数
        String name = "../test.jpg";
        String directory = "avatar";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = false;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = false;

        // 调用，并断言异常
        assertServiceException(() -> fileService.generateUploadPath(name, directory), FILE_PATH_INVALID);
    }

    @Test
    public void testGenerateUploadPath_DirectoryInvalid() {
        // 准备参数
        String name = "test.jpg";
        String directory = "../avatar";

        // 调用，并断言异常
        assertServiceException(() -> fileService.generateUploadPath(name, directory), FILE_PATH_INVALID);
    }

    @Test
    public void testGenerateUploadPath_DirectoryEmpty() {
        // 准备参数
        String name = "test.jpg";
        String directory = "";
        FileServiceImpl.PATH_PREFIX_DATE_ENABLE = true;
        FileServiceImpl.PATH_SUFFIX_TIMESTAMP_ENABLE = true;

        // 调用
        String path = fileService.generateUploadPath(name, directory);

        // 断言
        // 格式为：yyyyMMdd/{时间戳+随机数}/test.jpg
        assertTrue(path.matches("\\d{8}/\\d+/test\\.jpg"));
    }

    // ========== 过堆下载白名单（启凌智估方案 §1.9 B1 / D19⑥） ==========

    /**
     * 白名单第一条：biz_type 命中，<b>不需要任何令牌</b>。
     *
     * <p>🔴 这一条命中时，即便存储器支持 presign 也要放行 —— 公章图必须服务端渲染期注入，
     * 前端永远拿不到原图，签名直下对它来说本身就是错的通道。
     * 而它恰好也<b>拿不到</b>令牌：那枚令牌是 {@code presignGetUrl} 铸的，
     * 公章图压根不走那条路（它由 I30 在渲染期从服务端本地读）。
     * 所以「先判 biz_type、后销令牌」这个顺序不是性能优化，是<b>正确性</b>：
     * 反过来写的话每一次公章图渲染都会去打一次 Redis。
     */
    @Test
    public void testIsRelayDownloadAllowed_公章图放行() {
        FileDO file = randomPojo(FileDO.class,
                o -> o.setBizType(FileBizTypeEnum.QLZG_SEAL.getBizType()));

        assertTrue(fileService.isRelayDownloadAllowed(10L, "qlzg/seal/a.png", file, null));
        verify(fileRelayTokenRedisDAO, never()).consume(any(), any(), any());
    }

    /**
     * 普通文件 + 不带令牌 ⇒ 一律拒绝。
     *
     * <p>🔴 这一条<b>与部署在哪种存储上无关</b>，正是方案 D19⑥ / #36① 要的那句
     * 「{@code QLZG_SEAL} 白名单在 MVP 期为空 ⇒ 那条过堆下载路由对所有人返回 403」。
     * MVP 期签章模块（I30）还没做，所以白名单事实上恒为空。
     */
    @Test
    public void testIsRelayDownloadAllowed_不带令牌的普通文件拒绝() {
        FileDO file = randomPojo(FileDO.class,
                o -> o.setBizType(FileBizTypeEnum.QLZG_MATERIAL.getBizType()));

        assertFalse(fileService.isRelayDownloadAllowed(10L, "qlzg/material/a.pdf", file, null));
        assertFalse(fileService.isRelayDownloadAllowed(10L, "qlzg/material/a.pdf", file, ""));
    }

    /**
     * 白名单第二条：带一枚<b>有效的一次性令牌</b>。
     *
     * <p>🔴 这一条不能删。DB / LOCAL / FTP / SFTP 四种存储写入 infra_file.url 的
     * 就是这条中转路由，两个前端都在未鉴权的 &lt;img src&gt; / &lt;a href&gt; 里直接加载它；
     * 删掉的表现是私有化部署下所有图片全部裂开，而且不报任何错。
     *
     * <p>🔴 但它以前写的是「存储器不支持 presign 就放行」，那是一个<b>跨租户的匿名下载洞</b>
     * （缺陷 #111）：私有化部署的主存储器恰恰是 LOCAL ⇒ 那一句恒真 ⇒ 不带登录态、
     * 不带 {@code tenant-id} 就能拉到任意租户的报告。2026-11-06 实测 HTTP 200、6291 字节，
     * 而且 {@code infra_file_usage_log} 照记一行 RELAY —— 账单对得上，鉴权压根没发生。
     */
    @Test
    public void testIsRelayDownloadAllowed_带有效令牌放行() {
        FileDO file = randomPojo(FileDO.class,
                o -> o.setBizType(FileBizTypeEnum.QLZG_REPORT.getBizType()));
        when(fileRelayTokenRedisDAO.consume("tok", 10L, "qlzg/report/r1.docx")).thenReturn(true);

        assertTrue(fileService.isRelayDownloadAllowed(10L, "qlzg/report/r1.docx", file, "tok"));
        // 🔴 销令牌时传的三元组必须与铸令牌时【逐字一致】，所以这里用精确值而不是 any()
        verify(fileRelayTokenRedisDAO).consume("tok", 10L, "qlzg/report/r1.docx");
    }

    /**
     * 🔴 一次一签（方案 D19③ / #35④）：同一个令牌第二次使用被拒。
     *
     * <p>这一条在 {@code FileRelayTokenRedisDAO#consume} 里是靠「{@code DEL} 的返回值」实现的 ——
     * 删掉的那一刻就没了，所以第二次 {@code DEL} 返回 false。
     * 本用例钉的是<b>本层如实把那个 false 传出去</b>，不在这里做任何兜底。
     */
    @Test
    public void testIsRelayDownloadAllowed_令牌用过一次即失效() {
        FileDO file = randomPojo(FileDO.class,
                o -> o.setBizType(FileBizTypeEnum.QLZG_REPORT.getBizType()));
        when(fileRelayTokenRedisDAO.consume("tok", 10L, "qlzg/report/r1.docx"))
                .thenReturn(true).thenReturn(false);

        assertTrue(fileService.isRelayDownloadAllowed(10L, "qlzg/report/r1.docx", file, "tok"));
        assertFalse(fileService.isRelayDownloadAllowed(10L, "qlzg/report/r1.docx", file, "tok"),
                "同一个令牌第二次使用必须被拒 —— 否则它就是一张永久有效的匿名下载票");
    }

    /**
     * 令牌与 {@code (configId, path)} 绑死：换一个路径就不是同一枚令牌。
     *
     * <p>🔴 这条绑定<b>不在 value 里比，而是哈希进了 Redis 的 key</b>，
     * 于是一条 {@code DEL} 同时兑现「持有」与「绑定一致」两件事、且是原子的。
     * 写成「先 GET 再比 value 再 DEL」的话，中间那一步不是原子的：
     * 两个并发请求能拿着同一枚令牌都通过比对，然后各下一次 ——
     * 一次一签就在最需要它的场景（重放）下失效了。
     */
    @Test
    public void testIsRelayDownloadAllowed_令牌绑定的路径不符则拒绝() {
        FileDO file = randomPojo(FileDO.class,
                o -> o.setBizType(FileBizTypeEnum.QLZG_REPORT.getBizType()));
        when(fileRelayTokenRedisDAO.consume("tok", 10L, "qlzg/report/r1.docx")).thenReturn(true);

        assertFalse(fileService.isRelayDownloadAllowed(10L, "qlzg/report/别人的报告.docx", file, "tok"));
        assertFalse(fileService.isRelayDownloadAllowed(11L, "qlzg/report/r1.docx", file, "tok"));
    }

    /**
     * 库里没有这条记录（file 为 null）时，第一条白名单必然落空，只剩令牌可判。
     *
     * <p>🔴 判据必须在记录缺失时照常工作，否则「没登记过的文件」反而比登记过的更开放 ——
     * 而 path 是 yyyyMMdd/原文件名、没有随机成分，猜得出路径就能绕过。
     * 这一条在改成令牌之前写的是「按存储能力判」，于是 LOCAL 部署下
     * {@code isRelayDownloadAllowed(11L, null)} 返回 <b>true</b>：
     * 一个库里压根不存在的 configId + 一个猜出来的路径 = 匿名可下载。
     */
    @Test
    public void testIsRelayDownloadAllowed_记录缺失时只剩令牌可判() {
        assertFalse(fileService.isRelayDownloadAllowed(10L, "guess/20261106/a.docx", null, null));

        when(fileRelayTokenRedisDAO.consume("tok", 10L, "guess/20261106/a.docx")).thenReturn(true);
        assertTrue(fileService.isRelayDownloadAllowed(10L, "guess/20261106/a.docx", null, "tok"));
    }

    /**
     * biz_type 认不出来时兜到 INFRA_COMMON，即不在白名单里。
     *
     * <p>兜的方向必须是安全那一边：兜到 QLZG_SEAL 就是把不明文件放成匿名可下载。
     */
    @Test
    public void testIsRelayDownloadAllowed_归类认不出来时拒绝() {
        FileDO file = randomPojo(FileDO.class, o -> o.setBizType("QLZG_SEALL"));

        assertFalse(fileService.isRelayDownloadAllowed(10L, "a.png", file, null));
    }

    // ========== 过堆中转的上限与实测计量（启凌智估方案 §1.9 B4 / 坑 P1） ==========

    @Test
    public void testGetRelayMaxDownloadBytes_默认两百兆() {
        assertEquals(200L * 1024 * 1024, fileService.getRelayMaxDownloadBytes());
    }

    @Test
    public void testGetRelayMaxDownloadBytes_按配置放大() {
        ReflectionTestUtils.setField(fileService, "relayMaxDownloadMb", 7L);
        try {
            assertEquals(7L * 1024 * 1024, fileService.getRelayMaxDownloadBytes());
        } finally {
            ReflectionTestUtils.setField(fileService, "relayMaxDownloadMb",
                    FileServiceImpl.RELAY_MAX_DOWNLOAD_DEFAULT_MB);
        }
    }

    /**
     * 🔴 配成 0 或负数时<b>兜回默认值</b>，而不是照用。
     *
     * <p>照用的后果是「所有中转下载一律 413」，而这条路由承载的是公章图与私有化非 S3 部署下的
     * 全部图片 —— 状态码是「合法」的 413，看不出这是一个笔误的配置项。
     */
    @Test
    public void testGetRelayMaxDownloadBytes_非正数兜回默认() {
        ReflectionTestUtils.setField(fileService, "relayMaxDownloadMb", 0L);
        try {
            assertEquals(200L * 1024 * 1024, fileService.getRelayMaxDownloadBytes());
        } finally {
            ReflectionTestUtils.setField(fileService, "relayMaxDownloadMb",
                    FileServiceImpl.RELAY_MAX_DOWNLOAD_DEFAULT_MB);
        }
    }

    /**
     * 🔴 计量字段全部来自「实际发生了什么」，而不是库里的声明值。
     *
     * <p>这条测试守的是 RELAY 与 INTENT 的<b>全部差别</b>：{@code bytes} 是调用方传进来的实测计数，
     * {@code meter_kind} 是 RELAY（于是不参与对账、也不需要 {@code actual_bytes} —— 它本来就已经是实测值），
     * 而 {@code presign_id} 在中转下载这件事上压根不存在。
     */
    @Test
    public void testRecordRelayDownload_按实测字节落一行中转计量() {
        FileDO file = new FileDO().setId(4096L).setConfigId(7L).setSize(999_999L)
                .setBizType(FileBizTypeEnum.QLZG_SEAL.getBizType()).setTenantId(121L);

        fileService.recordRelayDownload(file, 12345L, 88L);

        ArgumentCaptor<FileUsageLogCreateReqDTO> captor =
                ArgumentCaptor.forClass(FileUsageLogCreateReqDTO.class);
        verify(fileUsageApi).createFileUsageLog(captor.capture());
        FileUsageLogCreateReqDTO usage = captor.getValue();
        assertEquals(Long.valueOf(4096L), usage.getFileId());
        assertEquals(Long.valueOf(7L), usage.getConfigId());
        assertEquals(FileBizTypeEnum.QLZG_SEAL.getBizType(), usage.getBizType());
        assertEquals(FileUsageActionEnum.DOWNLOAD.getAction(), usage.getAction());
        // 🔴 实测值，不是库里声明的 999_999
        assertEquals(Long.valueOf(12345L), usage.getBytes());
        assertEquals(FileUsageMeterKindEnum.RELAY.getMeterKind(), usage.getMeterKind());
        // ⚠️ 这里刻意没有「actual_bytes 必须为空」的断言：DTO 上压根没有这个字段。
        //    结构性保证比断言更强 —— 任何调用方都无法在写入时填它（守卫 A1 守 DO 那一侧）。
        assertNull(usage.getPresignId());
        // ⚠️ 匿名路由，服务端无从归因到某一行业务，宁可留空也不编一个
        assertNull(usage.getBizId());
        assertEquals(Integer.valueOf(88), usage.getDurationMs());
        assertEquals(Long.valueOf(121L), usage.getTenantId());
    }

    /**
     * 🔴 这条路由是 {@code @TenantIgnore} + {@code @PermitAll}：拦截器不补 {@code tenant_id}，
     * 也没有登录人可推。文件行自己带着租户时必须用<b>它</b>，而不是当前上下文。
     */
    @Test
    public void testRecordRelayDownload_租户取自文件行而不是上下文() {
        FileDO file = new FileDO().setId(4096L).setConfigId(7L)
                .setBizType(FileBizTypeEnum.QLZG_SEAL.getBizType()).setTenantId(121L);
        TenantContextHolder.setTenantId(999L);
        try {
            fileService.recordRelayDownload(file, 1L, 1L);

            ArgumentCaptor<FileUsageLogCreateReqDTO> captor =
                    ArgumentCaptor.forClass(FileUsageLogCreateReqDTO.class);
            verify(fileUsageApi).createFileUsageLog(captor.capture());
            assertEquals(Long.valueOf(121L), captor.getValue().getTenantId());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 文件行的租户为空时退回当前上下文（存量行的 {@code tenant_id} 全是 NULL）。
     */
    @Test
    public void testRecordRelayDownload_文件无租户时退回上下文() {
        FileDO file = new FileDO().setId(4096L).setConfigId(7L)
                .setBizType(FileBizTypeEnum.QLZG_SEAL.getBizType());
        TenantContextHolder.setTenantId(999L);
        try {
            fileService.recordRelayDownload(file, 1L, 1L);

            ArgumentCaptor<FileUsageLogCreateReqDTO> captor =
                    ArgumentCaptor.forClass(FileUsageLogCreateReqDTO.class);
            verify(fileUsageApi).createFileUsageLog(captor.capture());
            assertEquals(Long.valueOf(999L), captor.getValue().getTenantId());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 🔴 归属定不下来时<b>不落行</b>，只 WARN。
     *
     * <p>{@code tenant_id} 是 NOT NULL：硬落一行的唯一办法是编一个归属，
     * 那是把「统计不出来」换成「统计错了」，而后者更难发现（§10.8）。
     */
    @Test
    public void testRecordRelayDownload_无主字节不落行() {
        FileDO file = new FileDO().setId(4096L).setConfigId(7L)
                .setBizType(FileBizTypeEnum.QLZG_SEAL.getBizType());
        TenantContextHolder.clear();

        fileService.recordRelayDownload(file, 1L, 1L);

        verify(fileUsageApi, never()).createFileUsageLog(any());
    }

    /**
     * 库里有字节、没有记录（{@code file == null}）时同样不落行 —— {@code file_id} 也是 NOT NULL。
     */
    @Test
    public void testRecordRelayDownload_没有文件记录时不落行() {
        fileService.recordRelayDownload(null, 1L, 1L);

        verify(fileUsageApi, never()).createFileUsageLog(any());
    }

    // ========== 租户归属（启凌智估方案 §1.9 B2） ==========

    /**
     * infra_file 带 @TenantIgnore，租户插件既不注入 WHERE 也不注入 INSERT 列，
     * 而 DefaultDBFieldHandler 从不填 tenantId —— 所以这两列必须由 Service 显式写入。
     */
    @Test
    public void testCreateFile_写入租户与业务归类() throws Exception {
        TenantContextHolder.setTenantId(121L);
        try {
            byte[] content = ResourceUtil.readBytes("file/erweima.jpg");
            FileClient client = mock(FileClient.class);
            when(fileConfigService.getMasterFileClient()).thenReturn(client);
            String url = randomString();
            when(client.upload(same(content), anyString(), any())).thenReturn(url);
            when(client.getId()).thenReturn(10L);

            fileService.createFile(content, "单测文件名", randomString(), "image/jpeg",
                    FileBizTypeEnum.QLZG_MATERIAL.getBizType());

            FileDO file = fileMapper.selectOne(FileDO::getUrl, url);
            assertEquals(121L, file.getTenantId());
            assertEquals(FileBizTypeEnum.QLZG_MATERIAL.getBizType(), file.getBizType());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 没有租户上下文时 tenantId 落 null，而不是抛异常 —— 兼容租户功能关闭的部署。
     */
    @Test
    public void testCreateFile_无租户上下文时归类兜到通用() throws Exception {
        byte[] content = ResourceUtil.readBytes("file/erweima.jpg");
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        String url = randomString();
        when(client.upload(same(content), anyString(), any())).thenReturn(url);
        when(client.getId()).thenReturn(10L);

        fileService.createFile(content, null, null, null);

        FileDO file = fileMapper.selectOne(FileDO::getUrl, url);
        assertNull(file.getTenantId());
        assertEquals(FileBizTypeEnum.INFRA_COMMON.getBizType(), file.getBizType());
    }

    /**
     * 按 id 直取拿到的是全平台的行：一个租户管理员只要能报出 id，就能删掉别的租户的文件。
     */
    @Test
    public void testDeleteFile_跨租户拒绝() {
        FileDO dbFile = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("tudou.jpg").setTenantId(122L));
        fileMapper.insert(dbFile);
        TenantContextHolder.setTenantId(121L);
        try {
            assertServiceException(() -> fileService.deleteFile(dbFile.getId()), FILE_ACCESS_DENIED);
            // 断言：字节一个都没动
            assertNotNull(fileMapper.selectById(dbFile.getId()));
            verify(fileConfigService, never()).getFileClient(any());
        } finally {
            TenantContextHolder.clear();
        }
    }

    @Test
    public void testDeleteFileList_跨租户拒绝() {
        FileDO own = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("own.jpg").setTenantId(121L));
        FileDO other = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("other.jpg").setTenantId(122L));
        fileMapper.insert(own);
        fileMapper.insert(other);
        TenantContextHolder.setTenantId(121L);
        try {
            assertServiceException(() -> fileService.deleteFileList(List.of(own.getId(), other.getId())),
                    FILE_ACCESS_DENIED);
            // 断言：整批都没删，包括自己那一份 —— 批量删除不做「跳过越权项、删掉其余」
            assertNotNull(fileMapper.selectById(own.getId()));
            assertNotNull(fileMapper.selectById(other.getId()));
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * presign-get 的租户比对靠 url 反查，所以入库时去掉的签名参数，比对前也要去掉。
     */
    @Test
    public void testPresignGetUrl_跨租户拒绝() {
        FileDO dbFile = randomPojo(FileDO.class, o -> o
                .setUrl("https://static.enlev.cn/avatar/test.jpg").setTenantId(122L));
        fileMapper.insert(dbFile);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        TenantContextHolder.setTenantId(121L);
        try {
            assertServiceException(() -> fileService.presignGetUrl(
                            "https://static.enlev.cn/avatar/test.jpg?X-Amz-Signature=abc", 60, presignContext()),
                    FILE_ACCESS_DENIED);
            verify(client, never()).presignGetUrl(any(), any(), any());
            // 🔴 拒绝的那一次也不能落计量：一行「意图流量」对应的是一次真实签发，
            //    而这次签发没有发生。落了的后果是越权尝试把别人的账单顶上去
            verify(fileUsageApi, never()).createFileUsageLog(any());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 存量行（tenant_id 为 NULL）放行：判成「谁的都不是」会让升级后所有历史文件当场消失。
     */
    @Test
    public void testPresignGetUrl_存量无主行放行() {
        FileDO dbFile = randomPojo(FileDO.class, o -> o
                .setUrl("https://static.enlev.cn/avatar/legacy.jpg").setTenantId(null));
        fileMapper.insert(dbFile);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.presignGetUrl(any(), any(), any())).thenReturn("signed");
        TenantContextHolder.setTenantId(121L);
        try {
            assertEquals("signed", fileService.presignGetUrl(
                    "https://static.enlev.cn/avatar/legacy.jpg", 60, presignContext()).getUrl());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 🔴 §11.14.1 判据 3：签一次发，落一行 {@code meter_kind='INTENT'}。
     *
     * <p>这条测试守的不是「代码里写了 createFileUsageLog」，而是<b>五个计量字段的来源</b>：
     * 它们必须全部来自库里那一行文件，一个都不来自 {@code context}。
     * {@code bytes} 尤其关键——前端报的字节数可以被改成 0 来逃计量，而这个逃法不报错。
     */
    @Test
    public void testPresignGetUrl_签发即落一行意图计量() {
        FileDO dbFile = randomPojo(FileDO.class, o -> o
                .setUrl("https://static.enlev.cn/qlzg/report/r1.docx")
                .setConfigId(7L).setSize(123456L).setTenantId(121L)
                .setBizType(FileBizTypeEnum.QLZG_REPORT.getBizType()));
        fileMapper.insert(dbFile);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.presignGetUrl(any(), any(), any())).thenReturn("signed");
        TenantContextHolder.setTenantId(121L);
        try {
            FilePresignedGetRespDTO resp = fileService.presignGetUrl(
                    "https://static.enlev.cn/qlzg/report/r1.docx", 120,
                    FileUsagePresignContext.of(FileUsageActionEnum.DOWNLOAD, 999L));

            ArgumentCaptor<FileUsageLogCreateReqDTO> captor =
                    ArgumentCaptor.forClass(FileUsageLogCreateReqDTO.class);
            verify(fileUsageApi).createFileUsageLog(captor.capture());
            FileUsageLogCreateReqDTO usage = captor.getValue();
            assertEquals(dbFile.getId(), usage.getFileId());
            assertEquals(Long.valueOf(7L), usage.getConfigId());
            assertEquals(FileBizTypeEnum.QLZG_REPORT.getBizType(), usage.getBizType());
            assertEquals(Long.valueOf(999L), usage.getBizId());
            assertEquals(FileUsageActionEnum.DOWNLOAD.getAction(), usage.getAction());
            // 🔴 字节数取库里那一行的 size，不是 context 给的
            assertEquals(Long.valueOf(123456L), usage.getBytes());
            assertEquals(FileUsageMeterKindEnum.INTENT.getMeterKind(), usage.getMeterKind());
            assertEquals(Long.valueOf(121L), usage.getTenantId());
            // 🔴 判据 4：presign_id 必须既落在流水里、又交到签名器手上（它会进 URL 的 query），
            //    两边是同一个值，否则对账时永远匹配不上
            assertEquals(resp.getPresignId(), usage.getPresignId());
            verify(client).presignGetUrl("https://static.enlev.cn/qlzg/report/r1.docx", 120, resp.getPresignId());
            // 🔴 这一支是【真签名】，presigned 必须为 true 且不铸中转令牌：
            //    两个都发出去的话，前端拿到的 url 上会同时挂着 X-Amz-Signature 与 relay_token，
            //    而后者是一次性的 —— 一次点击就把 S3 那条直链的配额白烧掉一枚令牌
            assertTrue(resp.isPresigned());
            assertEquals("signed", resp.getUrl());
            verify(fileRelayTokenRedisDAO, never()).mint(any(), any(), any());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 🔴 §1.9 坑 P2 的第 ① 招：TTL 夹进 {@code [60, 300]}，并把<b>实际生效值</b>返回去。
     *
     * <p>返回那一步不能省：前端拿请求值（3600）去算「还能用多久」的话，
     * 用户看到的是「明明没过期却 403」，而后端日志里一切正常。
     */
    @Test
    public void testPresignGetUrl_TTL被夹进区间且返回实际值() {
        FileDO dbFile = randomPojo(FileDO.class, o -> o
                .setUrl("https://static.enlev.cn/a.jpg").setTenantId(121L));
        fileMapper.insert(dbFile);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.presignGetUrl(any(), any(), any())).thenReturn("signed");
        TenantContextHolder.setTenantId(121L);
        try {
            // 本仓三个调用点此前都写 3600，这是「过时但无害」的写法，所以要夹而不是抛
            assertEquals(Integer.valueOf(300), fileService.presignGetUrl(
                    "https://static.enlev.cn/a.jpg", 3600, presignContext()).getExpireSeconds());
            assertEquals(Integer.valueOf(60), fileService.presignGetUrl(
                    "https://static.enlev.cn/a.jpg", 1, presignContext()).getExpireSeconds());
            assertEquals(Integer.valueOf(120), fileService.presignGetUrl(
                    "https://static.enlev.cn/a.jpg", 120, presignContext()).getExpireSeconds());
            // 不传 = 用配置值（默认 120）
            assertEquals(Integer.valueOf(120), fileService.presignGetUrl(
                    "https://static.enlev.cn/a.jpg", null, presignContext()).getExpireSeconds());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 🔴 存储器不支持 presign 时<b>不抛</b>，而是回落成「中转路由 + 一次性令牌」，且<b>不落任何计量行</b>。
     *
     * <p>这一条同时钉住三件事：
     * <ol>
     *   <li><b>不抛</b>。以前这里抛 {@code UnsupportedOperationException}，由四个调用方各自 catch ——
     *       而它们 catch 住之后回的都是<b>不带令牌的裸 url</b>，那条 {@code @PermitAll} 路由的老判据
     *       「存储器不支持 presign 就放行」让它照样能下：这就是缺陷 #111 的跨租户匿名下载洞。
     *       回落收进签发这一处之后，「发一个没有令牌的中转地址」在结构上不可能 ——
     *       与 INTENT 计量收在同一个位置是同一条纪律（见 {@code FileService#presignGetUrl} 的注释）。</li>
     *   <li><b>不计量</b>。那是能力回落而不是一次失败的签发：调用方随后走中转路由，
     *       中转路由自己记 {@code RELAY}（字节数是实测的，比这里的意图值更准）。
     *       在这里落一行的后果是——LOCAL 部署下每一次文件读取都多出一行永远对不上账的 INTENT，
     *       而它被解释成「暂估」，把「这个部署形态根本没有直下」这件事藏起来。</li>
     *   <li><b>令牌的 TTL 是夹过的那个</b>，不是调用方传进来的原值。传 3600 而实际签 300 的话，
     *       前端按 3600 提示「还能用一小时」，用户第 6 分钟点下去就是 403。</li>
     * </ol>
     */
    @Test
    public void testPresignGetUrl_存储不支持时回落成带令牌的中转地址() {
        FileDO dbFile = randomPojo(FileDO.class, o -> o
                .setUrl("http://127.0.0.1:48080/admin-api/infra/file/10/get/qlzg/report/r1.docx")
                .setConfigId(10L).setPath("qlzg/report/r1.docx").setTenantId(121L));
        fileMapper.insert(dbFile);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.presignGetUrl(any(), any(), any())).thenThrow(new UnsupportedOperationException("不支持的操作"));
        when(fileRelayTokenRedisDAO.mint(eq(10L), eq("qlzg/report/r1.docx"), any()))
                .thenReturn("0f3a9c1e7b2d4f6a8c0e2b4d6f8a0c2e");
        TenantContextHolder.setTenantId(121L);
        try {
            FilePresignedGetRespDTO resp = fileService.presignGetUrl(dbFile.getUrl(), 3600, presignContext());

            assertFalse(resp.isPresigned(), "能力回落不是直链，前端不该把它当直链去算过期");
            assertNull(resp.getPresignId(), "回落那一支没有 presign_id，也就压根不参与对账");
            // 🔴 令牌走 query 参数，不走请求头：这条路是给 <img src> / window.open 用的，
            //    那些浏览器原生请求发不出自定义头
            assertEquals(dbFile.getUrl() + "?" + FileService.RELAY_TOKEN_PARAM
                    + "=0f3a9c1e7b2d4f6a8c0e2b4d6f8a0c2e", resp.getUrl());
            assertEquals(Integer.valueOf(300), resp.getExpireSeconds());
            // 🔴 铸令牌时传的必须是【夹过】的 300 秒，且绑定的是文件行上的 configId 与 path
            verify(fileRelayTokenRedisDAO).mint(10L, "qlzg/report/r1.docx", Duration.ofSeconds(300));
            verify(fileUsageApi, never()).createFileUsageLog(any());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 🔴 回落时拼的是<b>库里那一行的 url</b>，不是调用方传进来的那个。
     *
     * <p>调用方传进来的地址是<b>可能带 query 的</b>（租户比对刻意先 {@code removeUrlQuery}
     * 再查库，就是为了接住 {@code …jpg?X-Amz-Signature=abc} 这种；
     * 见 {@link #testPresignGetUrl_跨租户拒绝}），而库里那一列<b>永远不带</b>
     * （三条写入路径都过了 {@code removeUrlQuery}）。
     *
     * <p>🔴 拿传进来的那个拼，后果不是报错而是<b>静默 403</b>：
     * 拼出 {@code …docx?X-Amz-Signature=abc?relay_token=tok} 的话，
     * 第二个 {@code ?} 之后的内容会被当成前一个参数值的一部分，
     * 于是 {@code relay_token} 这个参数名压根不存在，服务端读到 null，
     * 判据落到「不带令牌」那一支 —— 而日志里只说「不在白名单内」。
     */
    @Test
    public void testPresignGetUrl_回落时用库里那个地址拼令牌() {
        String stored = "http://127.0.0.1:48080/admin-api/infra/file/10/get/a.docx";
        FileDO dbFile = randomPojo(FileDO.class, o -> o
                .setUrl(stored).setConfigId(10L).setPath("a.docx").setTenantId(121L));
        fileMapper.insert(dbFile);
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.presignGetUrl(any(), any(), any())).thenThrow(new UnsupportedOperationException("不支持的操作"));
        when(fileRelayTokenRedisDAO.mint(eq(10L), eq("a.docx"), any())).thenReturn("tok");
        TenantContextHolder.setTenantId(121L);
        try {
            assertEquals(stored + "?" + FileService.RELAY_TOKEN_PARAM + "=tok",
                    fileService.presignGetUrl(stored + "?X-Amz-Signature=abc", 120,
                            presignContext()).getUrl());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 回落时库里查不到这条 URL（例如 AI 生成的外链）：<b>不铸令牌</b>，原样返回。
     *
     * <p>🔴 这一支没有 {@code configId} 也没有 {@code path}，令牌<b>无从绑定</b> ——
     * 铸一枚出来只会是一枚「绑不到任何东西」的票，而它在 Redis 里长得与真票一模一样。
     * 反正那个 URL 也不是中转路由，走不到那条 {@code @PermitAll} 的路由上去。
     * 顺带：这里返回的 {@code expireSeconds} 是 null，调用方拆箱前要判空
     * （{@code QlzgTemplateDesignServiceImpl#readUrlOf} 就是这么写的）。
     */
    @Test
    public void testPresignGetUrl_回落但查不到文件行时不铸令牌() {
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.presignGetUrl(any(), any(), any())).thenThrow(new UnsupportedOperationException("不支持的操作"));
        TenantContextHolder.setTenantId(121L);
        try {
            FilePresignedGetRespDTO resp = fileService.presignGetUrl(
                    "https://cdn.example.com/not-ours.png", 120, presignContext());

            assertEquals("https://cdn.example.com/not-ours.png", resp.getUrl());
            assertFalse(resp.isPresigned());
            assertNull(resp.getExpireSeconds());
            verify(fileRelayTokenRedisDAO, never()).mint(any(), any(), any());
            verify(fileUsageApi, never()).createFileUsageLog(any());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 库里查不到的 URL（例如 AI 生成的外链）：照常签发，但<b>不计量</b>、只 WARN。
     *
     * <p>🔴 硬落一行的唯一办法是编一个 {@code file_id}，那是把「统计不出来」换成「统计错了」，
     * 而后者更难发现（§10.8）。
     */
    @Test
    public void testPresignGetUrl_外部地址不计量() {
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.presignGetUrl(any(), any(), any())).thenReturn("signed");
        TenantContextHolder.setTenantId(121L);
        try {
            assertEquals("signed", fileService.presignGetUrl(
                    "https://cdn.example.com/not-ours.png", 120, presignContext()).getUrl());
            verify(fileUsageApi, never()).createFileUsageLog(any());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 🔴 过堆上传入库的 url 必须去掉签名参数，与另外两条写入路径同口径。
     *
     * <p>不去掉的后果有两个，都不报错：① 私有桶的签名 24 小时后失效，这一行的 url 变成死链，
     * 而界面上看还是正常的一串地址；② {@code selectLatestByUrl} 查库前会先 {@code removeUrlQuery}，
     * 带 query 的存量值一律匹配不上，而匹配不上的表现是租户校验「不比对、直接放行」——
     * B2 就此静默失效。
     */
    @Test
    public void testUploadFile_入库url去掉签名参数() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.getId()).thenReturn(7L);
        when(client.upload(any(), any(), any())).thenReturn(
                "https://static.enlev.cn/avatar/a.jpg?X-Amz-Signature=abc&X-Amz-Expires=86400");
        try {
            FileDO stored = fileService.uploadFile(new byte[]{1, 2, 3}, "a.jpg", "avatar", "image/jpeg",
                    FileBizTypeEnum.INFRA_COMMON.getBizType());
            assertEquals("https://static.enlev.cn/avatar/a.jpg", stored.getUrl());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 摘要由【服务端自己】算出来，所以它是一个证据（脚本 32 补的 infra_file.sha256）。
     *
     * <p>🔴 这条用例钉的是「算了名也照样算摘要」：{@code DigestUtil.sha256Hex(content)}
     * 在 {@code uploadFile} 里本来只服务于「name 为空时拿摘要当文件名」，
     * 于是最自然的写法是把它挪进那个 {@code if} —— 挪进去之后本用例立刻红，
     * 而红得很有价值：报告成文与计算成果表导出<b>都是给了文件名的</b>，
     * 正是 D1 判据②「导出的 docx 与 xlsx 的 sha256 与平台记录一致」最需要的两批，
     * 少了摘要的话那一条判据不是「没验过」，是<b>根本无法验</b>。
     */
    @Test
    public void testUploadFile_入库带上服务端算出的摘要() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileConfigService.getMasterFileClient()).thenReturn(client);
        when(client.getId()).thenReturn(7L);
        when(client.upload(any(), any(), any())).thenReturn("https://static.enlev.cn/avatar/a.jpg");
        byte[] content = "启凌智估·住宅抵押估价报告".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try {
            FileDO stored = fileService.uploadFile(content, "a.docx", "avatar",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    FileBizTypeEnum.INFRA_COMMON.getBizType());

            assertEquals(DigestUtil.sha256Hex(content), stored.getSha256());
            assertEquals(64, stored.getSha256().length());
            // 落库的那一行与返回的是同一份，不是「返回对象上有、库里没有」
            assertEquals(DigestUtil.sha256Hex(content), fileMapper.selectById(stored.getId()).getSha256());
        } finally {
            TenantContextHolder.clear();
        }
    }

    /**
     * 🔴 前端直传的回调<b>刻意不写</b>摘要：那条路上服务端手里没有字节，
     * 能填的只有客户端申报的值，而客户端申报的摘要不是证据。
     *
     * <p>存一个由写入方自己填的摘要比 NULL 坏得多 ——
     * NULL 说的是「不知道」，一个假的摘要说的是「知道，且是这句话」，
     * 于是「一份内容与摘要不符的文件在库里有一条看起来很可信的摘要」。
     * 这与同一个 {@code createFile(FileCreateReqVO)} 里 {@code bizType} 刻意不从 reqVO 取
     * （它是过堆下载白名单的判据）、以及计量 D10 判据④「以服务端 HEAD 的字节数为准」
     * 是同一条纪律。
     */
    @Test
    public void testCreateFileByPresignedPath_不写摘要() {
        FileCreateReqVO reqVO = randomPojo(FileCreateReqVO.class, o -> {
            o.setPath("avatar/test.jpg");
            o.setName("test.jpg");
            o.setUrl("https://www.enlev.cn/test.jpg");
        });

        Long fileId = fileService.createFile(reqVO);

        assertNull(fileMapper.selectById(fileId).getSha256());
    }

    private static FileUsagePresignContext presignContext() {
        return FileUsagePresignContext.of(FileUsageActionEnum.DOWNLOAD);
    }

}
