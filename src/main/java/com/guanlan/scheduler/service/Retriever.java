package com.guanlan.scheduler.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 混合召回：中文 bigram 重叠度 + 关键词命中。
 *
 * <p>为什么不用向量检索：本项目离线可跑、零额外依赖是硬约束；中文 bigram 对条款要点
 * 这种短文本召回效果足够，且能给出可解释的分数用于拒答阈值判断。
 * 定稿的向量方案可在后续接 embedding 模型平滑替换，接口不变。</p>
 */
@Component
@RequiredArgsConstructor
public class Retriever {

    private final KnowledgeBase knowledgeBase;

    /** 高信息量关键词：命中后加权，避免"的/了"等停用词干扰。 */
    private static final Set<String> STOPWORDS = Set.of(
            "的", "了", "和", "是", "在", "吗", "怎么", "什么", "如何", "可以", "是否", "一下", "请问");

    public record Hit(KnowledgeBase.Chunk chunk, double score) {}

    /** 返回 Top-K 命中；分数 = bigram 交集占比 × 0.6 + 关键词覆盖率 × 0.4。 */
    public List<Hit> retrieve(String question, int topK) {
        Map<String, Double> qBigrams = bigrams(normalize(question));
        Set<String> qKeywords = keywords(question);
        List<Hit> hits = new ArrayList<>();

        for (KnowledgeBase.Chunk chunk : knowledgeBase.allChunks()) {
            Map<String, Double> cBigrams = bigrams(normalize(chunk.getText()));
            double overlap = 0;
            for (String gram : qBigrams.keySet()) {
                if (cBigrams.containsKey(gram)) overlap += 1;
            }
            double bigramScore = qBigrams.isEmpty() ? 0 : overlap / qBigrams.size();

            Set<String> cKeywords = keywords(chunk.getText());
            int hitCount = 0;
            for (String kw : qKeywords) if (cKeywords.contains(kw)) hitCount++;
            double keywordScore = qKeywords.isEmpty() ? 0 : (double) hitCount / qKeywords.size();

            double score = bigramScore * 0.6 + keywordScore * 0.4;
            if (score > 0) hits.add(new Hit(chunk, score));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return hits.stream().limit(topK).toList();
    }

    /** 中文按 2 字切；英文/数字按词切。 */
    private Map<String, Double> bigrams(String text) {
        Map<String, Double> map = new HashMap<>();
        for (int i = 0; i < text.length() - 1; i++) {
            String gram = text.substring(i, i + 2);
            map.merge(gram, 1.0, Double::sum);
        }
        return map;
    }

    /** 提取 2–4 字中文词组作为关键词，过滤停用词。 */
    private Set<String> keywords(String text) {
        Set<String> set = new HashSet<>();
        String cleaned = normalize(text);
        for (int len = 2; len <= 4; len++) {
            for (int i = 0; i <= cleaned.length() - len; i++) {
                String word = cleaned.substring(i, i + len);
                if (!STOPWORDS.contains(word)) set.add(word);
            }
        }
        return set;
    }

    /** 只保留中日韩文字与数字，转小写。 */
    private String normalize(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : text.toLowerCase().toCharArray()) {
            if (Character.isIdeographic(c) || Character.isDigit(c)) sb.append(c);
        }
        return sb.toString();
    }
}
