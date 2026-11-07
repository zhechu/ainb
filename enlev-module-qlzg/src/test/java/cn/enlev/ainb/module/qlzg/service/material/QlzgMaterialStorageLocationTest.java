package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.module.qlzg.service.material.QlzgMaterialServiceImpl.StorageLocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_FILE_NAME_INVALID;
import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link QlzgMaterialServiceImpl#resolveStorageLocation} 的单元测试
 *
 * <h3>🔴 这个类存在的理由：拖文件夹上传曾经是整批失败的</h3>
 * 前端拖文件夹时发的 {@code fileName} 是相对路径（{@code 查勘照片/一层/1.jpg}，
 * 见 vue3 仓 {@code folderFlatten.ts}），而 {@code FileApi} 的三个入口
 * （{@code uploadFile} / {@code presignPutUrl} / {@code registerFile}）都只收<b>纯文件名</b>——
 * {@code FileServiceImpl} 在每一条上都会调 {@code FilePathUtils#validateFileName}，
 * 那句判据里明写着「禁止携带目录路径」。透传的后果是整批 prepare 撞
 * infra 的 {@code 1001003003 文件路径不正确}，而拖单个文件一切正常。
 *
 * <p>这个组合最难被报上来：开发时都是拖单个文件测的，用户第一次拖文件夹就整批失败，
 * 而报错文案既不说哪个文件、也不说该改成什么。
 *
 * <h3>🔴 这是系统边界上的路径拼接，拒绝用例比接受用例更重要</h3>
 * 拼出来的目录决定字节落在存储的哪里。放过一个 {@code ../} 就等于让任何登录用户
 * 把文件写到 {@code qlzg/material/{projectId}} 之外去 —— 覆盖别的项目、
 * 甚至别的租户的资料，而 {@code infra_file} 那一行看起来完全正常。
 * 所以下面每条拒绝用例都断言了「拆完仍然在前缀之内」这条不变式。
 *
 * @author 走进新时代
 */
class QlzgMaterialStorageLocationTest {

    private static final Long PROJECT_ID = 7L;
    private static final String PREFIX = "qlzg/material/7";

    private static StorageLocation resolve(String fileName) {
        return QlzgMaterialServiceImpl.resolveStorageLocation(fileName, PROJECT_ID);
    }

    // ==================== 接受 ====================

    @Test
    @DisplayName("纯文件名：目录就是前缀，名字原样")
    void plainFileName() {
        StorageLocation location = resolve("不动产权证.pdf");

        assertEquals(PREFIX, location.directory());
        assertEquals("不动产权证.pdf", location.name());
    }

    @Test
    @DisplayName("一层文件夹：文件夹变成存储目录的一部分，层级不丢")
    void singleFolderLevel() {
        StorageLocation location = resolve("权属证明/不动产权证.pdf");

        assertEquals(PREFIX + "/权属证明", location.directory());
        assertEquals("不动产权证.pdf", location.name());
    }

    @Test
    @DisplayName("多层文件夹：中间各层全进目录，只有最后一段是文件名")
    void deepFolderLevels() {
        StorageLocation location = resolve("查勘照片/一层/客厅/1.jpg");

        assertEquals(PREFIX + "/查勘照片/一层/客厅", location.directory());
        assertEquals("1.jpg", location.name());
    }

    @Test
    @DisplayName("空格、中文、点号原样保留——它们是合法的文件名字符，不是路径技巧")
    void ordinaryCharactersArePreserved() {
        StorageLocation location = resolve("委托书 扫描件/第 1 份（正本）.PDF");

        assertEquals(PREFIX + "/委托书 扫描件", location.directory());
        assertEquals("第 1 份（正本）.PDF", location.name());
    }

    @Test
    @DisplayName("以点开头的隐藏文件名合法（.gitignore 这种），它不是「当前目录」段")
    void dotPrefixedFileNameIsLegal() {
        StorageLocation location = resolve("附件/.hidden");

        assertEquals(PREFIX + "/附件", location.directory());
        assertEquals(".hidden", location.name());
    }

    // ==================== 拒绝：目录穿越 ====================

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {
            "../其他项目/1.pdf",
            "a/../../b.pdf",
            "查勘照片/../../../escape.pdf",
            "a/..",
            "..",
            "./a.pdf",
            "a/./b.pdf",
            "."
    })
    @DisplayName("🔴 . 与 .. 段一律拒绝——这是唯一能逃出项目目录的写法")
    void dotSegmentsAreRejected(String fileName) {
        assertRejected(fileName);
    }

    // ==================== 拒绝：分隔符与绝对路径 ====================

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {
            "/etc/passwd",
            "/不动产权证.pdf",
            "C:/Windows/1.pdf",
            "c:/x.pdf",
            "C:\\x.pdf",
            "查勘照片\\一层\\1.jpg",
            "..\\..\\escape.pdf",
            "a/b\\c.pdf"
    })
    @DisplayName("🔴 以 / 开头、Windows 盘符、反斜杠一律拒绝")
    void absoluteAndBackslashFormsAreRejected(String fileName) {
        assertRejected(fileName);
    }

    @Test
    @DisplayName("🔴 反斜杠必须拒，不能「顺手规范化成 /」")
    void backslashIsRejectedRatherThanNormalized() {
        // 反斜杠在 Windows 上是分隔符、在对象存储的 key 里是普通字符。
        // 把它翻译成 / 再放行，等于同一个入参在两种存储下解析成两个不同的位置，
        // 而「校验通过」这个结论只对其中一种成立
        assertRejected("a\\..\\b.pdf");
    }

    // ==================== 拒绝：空段与空名 ====================

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {
            "",
            "   ",
            "a//b.pdf",
            "a/",
            "a/b/",
            "//a.pdf"
    })
    @DisplayName("空名、空白名、空路径段（连续的 / 或结尾的 /）一律拒绝")
    void emptyNamesAndSegmentsAreRejected(String fileName) {
        assertRejected(fileName);
    }

    @Test
    @DisplayName("🔴 空字符必须拒：它在 C 系路径解析里会截断，校验看到的与存储写下的不是同一个串")
    void nulCharacterIsRejected() {
        assertRejected("a.pdf\0.txt");
        assertRejected("a\0/b.pdf");
    }

    // ==================== 不变式 ====================

    @Test
    @DisplayName("🔴 不变式：拆出来的名字绝不含分隔符——FileApi 收的就是这一半")
    void resolvedNameNeverContainsASeparator() {
        for (String fileName : new String[]{
                "a.pdf", "a/b.pdf", "a/b/c/d/e.pdf", "查勘照片/一层/客厅/1.jpg"}) {
            StorageLocation location = resolve(fileName);
            assertFalse(location.name().contains("/"), fileName + " → " + location.name());
            assertFalse(location.name().contains("\\"), fileName + " → " + location.name());
            assertFalse(location.name().isBlank(), fileName + " 拆出了空文件名");
        }
    }

    @Test
    @DisplayName("🔴 不变式：目录永远在 qlzg/material/{projectId} 之下")
    void resolvedDirectoryAlwaysStaysUnderTheProjectPrefix() {
        for (String fileName : new String[]{
                "a.pdf", "a/b.pdf", "a/b/c/d/e.pdf", "查勘照片/一层/客厅/1.jpg"}) {
            String directory = resolve(fileName).directory();
            assertTrue(directory.equals(PREFIX) || directory.startsWith(PREFIX + "/"),
                    fileName + " → 目录 " + directory + " 逃出了 " + PREFIX);
        }
    }

    @Test
    @DisplayName("🔴 报的是 qlzg 自己的错误码，不是 infra 那句「文件路径不正确」")
    void rejectionCarriesTheQlzgErrorCode() {
        ServiceException ex = assertThrows(ServiceException.class, () -> resolve("../escape.pdf"));

        assertEquals(MATERIAL_FILE_NAME_INVALID.getCode(), ex.getCode(),
                "报 infra 的 FILE_PATH_INVALID 的话，用户只会看到「文件路径不正确」——"
                        + "既不知道是哪个文件，也不知道该改成什么");
        assertTrue(ex.getMessage().contains("../escape.pdf"),
                "文案里要带上出问题的文件名，实际=" + ex.getMessage());
    }

    private static void assertRejected(String fileName) {
        assertThrows(ServiceException.class, () -> resolve(fileName),
                "应当被拒：" + fileName);
    }

}
