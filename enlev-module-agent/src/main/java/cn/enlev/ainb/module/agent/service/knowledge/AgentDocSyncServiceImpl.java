package cn.enlev.ainb.module.agent.service.knowledge;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.enlev.ainb.module.agent.framework.agent.config.AgentDocProperties;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 文档语料同步 Service 实现类
 *
 * @author 走进新时代
 */
@Service
@Slf4j
public class AgentDocSyncServiceImpl implements AgentDocSyncService {

    private static final String STATUS_ADDED = "ADDED";
    private static final String STATUS_CHANGED = "CHANGED";
    private static final String STATUS_UNCHANGED = "UNCHANGED";

    @Resource
    private AgentDocProperties docProperties;
    @Resource
    private cn.enlev.ainb.module.ai.api.rag.AiRagApi ragApi;
    @Resource
    private cn.enlev.ainb.module.ai.api.model.AiModelApi modelApi;

    /**
     * 上次同步时记录的 hash：相对路径 → contentHash
     *
     * ⚠️ 当前是<b>进程内</b>的，重启即失效（重启后所有文档都会被当成 ADDED）。
     * 真正灌库时要落库，否则每次重启都会重新向量化一遍、白花 embedding 费用。
     * 留到接上向量库那一步一起做 —— 现在存了也没有配套的「已灌库」事实可对照。
     */
    private final Map<String, String> syncedHashes = new HashMap<>();

    @Override
    public DocSyncPlan planSync() {
        DocSyncPlan plan = new DocSyncPlan();
        List<DocItem> documents = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        Path root = resolveRoot(warnings);
        plan.setRootPath(root == null ? "(未找到)" : root.toString());
        if (root == null) {
            plan.setDocuments(List.of());
            plan.setWarnings(warnings);
            return plan;
        }

        for (String dir : docProperties.getDirectories()) {
            Path dirPath = root.resolve(dir).normalize();
            // 防目录穿越：配置项被改坏时不该让它读到仓库外的东西
            if (!dirPath.startsWith(root)) {
                warnings.add("跳过越界目录：" + dir);
                continue;
            }
            if (!Files.isDirectory(dirPath)) {
                warnings.add("子目录不存在，已跳过：" + dir);
                continue;
            }
            collectMarkdown(root, dirPath, documents, warnings);
        }

        for (DocItem item : documents) {
            String previous = syncedHashes.get(item.getPath());
            if (previous == null) {
                item.setStatus(STATUS_ADDED);
            } else if (!previous.equals(item.getContentHash())) {
                item.setStatus(STATUS_CHANGED);
            } else {
                item.setStatus(STATUS_UNCHANGED);
            }
        }

        plan.setDocuments(documents);
        plan.setAddedCount((int) documents.stream().filter(d -> STATUS_ADDED.equals(d.getStatus())).count());
        plan.setChangedCount((int) documents.stream().filter(d -> STATUS_CHANGED.equals(d.getStatus())).count());
        plan.setUnchangedCount((int) documents.stream().filter(d -> STATUS_UNCHANGED.equals(d.getStatus())).count());
        plan.setWarnings(warnings);
        return plan;
    }

    @Override
    public DocSyncResult doSync() {
        long begin = System.currentTimeMillis();
        DocSyncResult result = new DocSyncResult();
        List<String> failures = new ArrayList<>();
        result.setFailures(failures);

        DocSyncPlan plan = planSync();
        if (plan.getDocuments() == null || plan.getDocuments().isEmpty()) {
            failures.addAll(plan.getWarnings() == null ? List.of() : plan.getWarnings());
            result.setDurationMs(System.currentTimeMillis() - begin);
            return result;
        }

        // 1. 选向量模型：取第一个可用的 type=5。
        //    没有就直接失败并说清楚 —— 灌库没有 embedding 是做不了的，
        //    不要静默跳过留下一个「空知识库」让人以为灌成功了
        List<cn.enlev.ainb.module.ai.api.model.AiModelApi.AiModelSimpleRespDTO> embeddingModels =
                modelApi.getEnabledModelList(5);
        if (embeddingModels.isEmpty()) {
            failures.add("没有可用的向量模型（type=5）。请在「AI 模型」里启用一个 embedding 模型，"
                    + "并确认它关联的密钥也是启用状态");
            result.setDurationMs(System.currentTimeMillis() - begin);
            return result;
        }
        Long embeddingModelId = embeddingModels.get(0).getId();

        // 2. 知识库按名称幂等
        Long knowledgeId = ragApi.getOrCreateKnowledge(
                docProperties.getKnowledgeName(),
                "平台产品手册，由 " + docProperties.getDirectories() + " 自动同步，请勿手工编辑",
                embeddingModelId, docProperties.getTopK(), docProperties.getSimilarityThreshold());
        result.setKnowledgeId(knowledgeId);

        // 3. 逐篇同步
        for (DocItem item : plan.getDocuments()) {
            if (STATUS_UNCHANGED.equals(item.getStatus())) {
                result.setSkippedCount(result.getSkippedCount() + 1);
                continue;
            }
            try {
                String content = readDocument(item);
                if (content == null) {
                    failures.add(item.getPath() + "：内容读取失败");
                    continue;
                }
                // 变更的先删旧的：只覆盖记录会在向量库里留下无主的旧向量，
                // 那些内容永远召回得到、却已经不存在了
                int removed = ragApi.deleteDocumentByName(knowledgeId, item.getPath());
                ragApi.createDocumentByContent(knowledgeId, item.getPath(), content);
                if (removed > 0) {
                    result.setUpdatedCount(result.getUpdatedCount() + 1);
                } else {
                    result.setAddedCount(result.getAddedCount() + 1);
                }
                syncedHashes.put(item.getPath(), item.getContentHash());
            } catch (Exception ex) {
                log.warn("[doSync][文档({}) 同步失败]", item.getPath(), ex);
                failures.add(item.getPath() + "：" + ex.getMessage());
            }
        }
        result.setDurationMs(System.currentTimeMillis() - begin);
        log.info("[doSync][知识库({}) 新增 {} 更新 {} 跳过 {} 失败 {} 耗时 {}ms]",
                knowledgeId, result.getAddedCount(), result.getUpdatedCount(),
                result.getSkippedCount(), failures.size(), result.getDurationMs());
        return result;
    }

    /** 重新读一遍文件内容（planSync 只留了 hash，没留正文，避免把 110KB 全驻留在内存里） */
    private String readDocument(DocItem item) {
        try {
            Path root = resolveRoot(new ArrayList<>());
            return root == null ? null : Files.readString(root.resolve(item.getPath()), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return null;
        }
    }

    /**
     * 解析文档根目录
     *     * 显式配置了就用配置；否则从工作目录逐级向上找标记目录。
     *
     * <p>🔴 为什么不写死相对层数：工作目录随启动方式变 ——
     * {@code mvn -pl enlev-server spring-boot:run} 下是 {@code ruoyi-vue-pro/enlev-server}，
     * IDE 里常是 {@code ruoyi-vue-pro}。第一版写死 {@code ../} 就解析错了，
     * 而且错得很隐蔽：目录不存在只会得到「0 篇文档」，不会报错。
     */
    private Path resolveRoot(List<String> warnings) {
        // 1. 显式配置优先
        if (StrUtil.isNotBlank(docProperties.getRootPath())) {
            Path configured = Paths.get(docProperties.getRootPath()).toAbsolutePath().normalize();
            if (Files.isDirectory(configured)) {
                return configured;
            }
            warnings.add("配置的文档根目录不存在：" + configured + "（配置项 enlev.agent.doc.root-path）");
            return null;
        }
        // 2. 向上查找标记目录
        Path current = Paths.get("").toAbsolutePath().normalize();
        String marker = docProperties.getAutoDetectMarker();
        for (int depth = 0; depth <= docProperties.getAutoDetectMaxDepth() && current != null; depth++) {
            Path candidate = current.resolve(marker).normalize();
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        warnings.add("未能自动找到文档目录（从 " + Paths.get("").toAbsolutePath().normalize()
                + " 向上 " + docProperties.getAutoDetectMaxDepth() + " 层找 " + marker
                + "）。请显式配置 enlev.agent.doc.root-path");
        return null;
    }

    private void collectMarkdown(Path root, Path dirPath, List<DocItem> documents, List<String> warnings) {
        try (Stream<Path> stream = Files.walk(dirPath)) {
            List<Path> files = stream.filter(Files::isRegularFile)
                    .filter(p -> p.toString().toLowerCase().endsWith(".md"))
                    .sorted()
                    .toList();
            for (Path file : files) {
                try {
                    String content = Files.readString(file, StandardCharsets.UTF_8);
                    DocItem item = new DocItem();
                    item.setPath(root.relativize(file).toString().replace('\\', '/'));
                    item.setTitle(resolveTitle(file, content));
                    item.setContentHash(DigestUtil.sha256Hex(content));
                    item.setCharCount(content.length());
                    item.setEstimatedTokens(estimateTokens(content));
                    documents.add(item);
                } catch (IOException ex) {
                    warnings.add("读取失败：" + file + "（" + ex.getMessage() + "）");
                }
            }
        } catch (IOException ex) {
            warnings.add("遍历失败：" + dirPath + "（" + ex.getMessage() + "）");
        }
    }

    /**
     * 取标题：优先首个一级标题，回落文件名
     *
     * 文件名形如 {@code 09-常见坑.md}，去掉序号前缀更适合作为文档标题。
     */
    private String resolveTitle(Path file, String content) {
        for (String line : StrUtil.split(content, '\n', 40, true, false)) {
            if (line.startsWith("# ")) {
                return line.substring(2).trim();
            }
        }
        String name = file.getFileName().toString().replaceAll("\\.md$", "");
        return name.replaceFirst("^\\d+[-_]", "");
    }

    /**
     * 粗估 token 数
     *
     * 中文按 1 字≈1 token、其余按 4 字符≈1 token。
     * <b>只用于评估灌库成本量级</b>，不作计费依据 —— 真实计费一律以厂商回传的 usage 为准。
     */
    private int estimateTokens(String content) {
        int chinese = 0;
        int other = 0;
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) >= 0x4E00 && content.charAt(i) <= 0x9FFF) {
                chinese++;
            } else {
                other++;
            }
        }
        return chinese + other / 4;
    }

}
