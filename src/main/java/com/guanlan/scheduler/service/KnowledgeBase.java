package com.guanlan.scheduler.service;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地知识库：启动时加载 knowledge/排课规章知识库.md，按 [条款ID] 标记切片。
 *
 * <p>切片＝把长文档切成小段便于检索；每条切片带条款号与来源 URL，回答时引用可溯源。</p>
 */
@Slf4j
@Component
public class KnowledgeBase {

    @Getter
    public static class Chunk {
        private final String id;
        private final String text;
        private final String sourceUrl;

        public Chunk(String id, String text, String sourceUrl) {
            this.id = id;
            this.text = text;
            this.sourceUrl = sourceUrl;
        }
    }

    private final List<Chunk> chunks = new ArrayList<>();

    /** 匹配行首形如 [S1-第六条] 的条款 ID 标记，ID 后面可跟正文。 */
    private static final Pattern CHUNK_MARKER = Pattern.compile("^\\[([^]]+)]\\s*(.*)$");
    private static final Pattern URL_PATTERN = Pattern.compile("来源：(https?://\\S+)");

    @PostConstruct
    public void load() {
        try (InputStream in = new ClassPathResource("knowledge/排课规章知识库.md").getInputStream()) {
            String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            String[] lines = content.split("\\R");
            String currentId = null;
            StringBuilder currentText = new StringBuilder();
            String currentUrl = "";
            for (String line : lines) {
                Matcher marker = CHUNK_MARKER.matcher(line.trim());
                if (marker.matches()) {
                    if (currentId != null) {
                        chunks.add(new Chunk(currentId, currentText.toString().trim(), currentUrl));
                    }
                    currentId = marker.group(1);
                    currentText = new StringBuilder();
                    // 标记行剩余的正文（如「天津商业大学排课管理办法...」）也是切片内容
                    String rest = marker.group(2);
                    if (rest != null && !rest.isBlank()) currentText.append(rest).append('\n');
                    currentUrl = "";
                } else if (currentId != null && !line.startsWith("---") && !line.startsWith("#")) {
                    Matcher url = URL_PATTERN.matcher(line);
                    if (url.find()) currentUrl = url.group(1);
                    if (!line.isBlank()) currentText.append(line).append('\n');
                }
            }
            if (currentId != null) {
                chunks.add(new Chunk(currentId, currentText.toString().trim(), currentUrl));
            }
            log.info("知识库加载完成：{} 条条款切片", chunks.size());
        } catch (Exception e) {
            log.error("知识库加载失败，RAG 将只能拒答", e);
        }
    }

    public List<Chunk> allChunks() {
        return List.copyOf(chunks);
    }
}
