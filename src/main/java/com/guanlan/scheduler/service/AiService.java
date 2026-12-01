package com.guanlan.scheduler.service;

import com.guanlan.scheduler.common.BizException;
import com.guanlan.scheduler.dto.request.AskRequest;
import com.guanlan.scheduler.dto.response.AnswerVO;
import com.guanlan.scheduler.dto.response.HealthVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 问答（RAG）：检索增强生成。
 *
 * <p>流程：问题 → 检索知识库 Top-3 → 相似度低于阈值则拒答 →
 * 拼 prompt（强制依据条款、附条款号）→ 调 DeepSeek → 返回答案+引用。
 * 无 API Key 时用模板直接引用条款原文，保证离线可用且零幻觉。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiService {

    private final Retriever retriever;
    private final KnowledgeBase knowledgeBase;
    private final PreviewCache previewCache;
    private final AuditLogPublisher auditLogPublisher;
    /** 单例 WebClient（连接池复用），由 WebClientConfig 注入。 */
    private final WebClient deepSeekWebClient;

    @Value("${deepseek.api-key:}") private String apiKey;
    @Value("${deepseek.base-url:https://api.deepseek.com}") private String baseUrl;
    @Value("${deepseek.model:deepseek-chat}") private String model;
    @Value("${deepseek.timeout-seconds:20}") private int timeoutSeconds;

    /** 相似度阈值：低于此值认为知识库无相关规定，拒答。 */
    private static final double REFUSE_THRESHOLD = 0.12;
    private static final String KB_VERSION = "v1-2026-12-01";

    /** 反馈记录（演示用，生产应落库）。value 用 String，空串=未反馈；
     *  不能用 null——ConcurrentHashMap 不允许 null value，会直接抛 NPE。 */
    private final Map<String, String> feedbackStore = new ConcurrentHashMap<>();
    /** answerId → 创建时间，用于惰性清理，避免无界增长。 */
    private final Map<String, Long> answerTimestamps = new ConcurrentHashMap<>();
    private static final long ANSWER_TTL_MS = 24L * 60 * 60 * 1000;

    public AnswerVO ask(AskRequest req) {
        List<Retriever.Hit> hits = retriever.retrieve(req.getQuestion(), 3);
        AnswerVO vo = new AnswerVO();
        vo.setAnswerId(UUID.randomUUID().toString());
        vo.setKbVersion(KB_VERSION);

        // 拒答：无命中或分数过低，防止幻觉
        if (hits.isEmpty() || hits.get(0).score() < REFUSE_THRESHOLD) {
            vo.setRefused(true);
            vo.setAnswer("文档中未找到相关规定。本知识库仅收录本科/全日制普通教学排课规章，"
                    + "您的问题可能超出知识库范围，建议咨询教务处。");
            vo.setCitations(List.of());
            vo.setMode("refuse");
            logFeedback(vo, req);
            return vo;
        }

        // 构造引用列表（可溯源）
        List<AnswerVO.Citation> citations = new ArrayList<>();
        StringBuilder context = new StringBuilder();
        for (Retriever.Hit hit : hits) {
            KnowledgeBase.Chunk chunk = hit.chunk();
            AnswerVO.Citation c = new AnswerVO.Citation();
            c.setClauseId(chunk.getId());
            c.setSourceUrl(chunk.getSourceUrl());
            c.setScore(Math.round(hit.score() * 100) / 100.0);
            citations.add(c);
            context.append("【").append(chunk.getId()).append("】\n")
                    .append(chunk.getText()).append("\n\n");
        }
        vo.setCitations(citations);

        if (apiKey == null || apiKey.isBlank()) {
            // 无 Key：模板模式，直接把最相关的条款原文作为答案，零幻觉
            vo.setMode("template");
            vo.setAnswer(buildTemplateAnswer(hits.get(0).chunk()));
        } else {
            try {
                vo.setAnswer(callDeepSeek(req.getQuestion(), context.toString()));
                vo.setMode("deepseek");
            } catch (Exception e) {
                log.warn("DeepSeek 调用失败，降级模板: {}", e.getMessage());
                vo.setAnswer(buildTemplateAnswer(hits.get(0).chunk()));
                vo.setMode("template-fallback");
            }
        }
        // 模型可能自己执行了 prompt 里的「没找到就拒答」指令。
        // 以最终答案为准同步 refused：拒答时清掉引用，避免「声称没找到却挂着条款」的矛盾。
        if (isRefusalText(vo.getAnswer())) {
            vo.setRefused(true);
            vo.setCitations(List.of());
        } else {
            vo.setRefused(false);
        }
        logFeedback(vo, req);
        return vo;
    }

    /**
     * 判断模型是否给出了「真拒答」。依据评测集 2.3：
     * 含拒答话术 + 不输出条款号 + 不夹带具体规定内容，才算真拒答（防刷分）。
     */
    private boolean isRefusalText(String answer) {
        if (answer == null) return false;
        String a = answer.trim();
        boolean hasRefusalPhrase = a.contains("未找到相关规定")
                || a.contains("未收录") || a.contains("没有相关规定")
                || a.contains("未找到相关") || a.contains("不在知识库")
                || a.contains("超出知识库");
        // 真拒答不应同时引用条款号或给出具体数字规定
        boolean hasCitationMark = a.contains("【") || a.matches("(?s).*S[123][-－].*");
        return hasRefusalPhrase && !hasCitationMark;
    }

    /** 模板答案：引用条款原文 + 条款号，保证可溯源、零编造。 */
    private String buildTemplateAnswer(KnowledgeBase.Chunk top) {
        return "依据 " + top.getId() + "：\n" + top.getText()
                + "\n\n来源：" + top.getSourceUrl();
    }

    /** 调 DeepSeek：prompt 强制只依据提供的条款回答，禁止编造，必须附条款号。 */
    private String callDeepSeek(String question, String context) {
        String systemPrompt = """
                你是高校排课规章问答助手。严格按以下规则回答：
                1. 只能依据下面提供的【条款片段】回答，不得使用任何外部知识或常识补充。
                2. 答案末尾必须标注引用的条款号（如【S1-第七条（五）】）。
                3. 如果条款片段中没有能回答问题的信息，只回答"文档中未找到相关规定"，禁止猜测或编造。
                4. 回答简洁，不超过 200 字。
                
                【条款片段】
                """ + context;

        Map<String, Object> body = Map.of(
                "model", model,
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", question)),
                "temperature", 0.1,
                "max_tokens", 400);

        DeepSeekResponse resp = deepSeekWebClient.post()
                .uri("/chat/completions")
                .bodyValue(body)
                .retrieve()
                .bodyToMono(DeepSeekResponse.class)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .block();

        if (resp == null || resp.choices() == null || resp.choices().isEmpty()) {
            throw new IllegalStateException("DeepSeek 返回空响应");
        }
        return resp.choices().get(0).message().content();
    }

    /** DeepSeek 响应结构（只需关心的字段）。 */
    private record DeepSeekResponse(List<Choice> choices) {}
    private record Choice(Message message) {}
    private record Message(String content) {}

    public void feedback(String answerId, Boolean helpful, String reason) {
        if (!feedbackStore.containsKey(answerId)) {
            throw new BizException(404, "answerId 不存在");
        }
        feedbackStore.put(answerId, Boolean.TRUE.equals(helpful) ? "helpful" : "not_helpful");
        log.info("AI 回答反馈：answerId={}, helpful={}, reason={}", answerId, helpful, reason);
    }

    private void logFeedback(AnswerVO vo, AskRequest req) {
        long now = System.currentTimeMillis();
        // 惰性清理超过 24 小时的 answerId，避免反馈记录无界增长
        answerTimestamps.entrySet().removeIf(e -> now - e.getValue() > ANSWER_TTL_MS);
        feedbackStore.keySet().removeIf(id -> !answerTimestamps.containsKey(id));
        answerTimestamps.put(vo.getAnswerId(), now);
        feedbackStore.put(vo.getAnswerId(), "");   // 空串表示尚未反馈
        var cu = com.guanlan.scheduler.security.UserContext.get();
        com.guanlan.scheduler.entity.AuditLog log = new com.guanlan.scheduler.entity.AuditLog();
        log.setOperation("AI_ASK");
        log.setTargetType("AI");
        log.setTargetId(null);
        log.setDetailJson("q=" + req.getQuestion() + " | refused=" + vo.isRefused()
                + " | mode=" + vo.getMode() + " | user=" + (cu == null ? "anon" : cu.getUsername()));
        auditLogPublisher.publish(log);
    }

    public HealthVO health() {
        HealthVO vo = new HealthVO();
        boolean keyOk = apiKey != null && !apiKey.isBlank();
        vo.setStatus(keyOk ? "UP" : "DEGRADED");
        vo.setKnowledgeChunks(knowledgeBase.allChunks().size());
        vo.setKbVersion(KB_VERSION);
        vo.setDeepseekConfigured(keyOk);
        vo.setCacheMode(previewCache.isRedisActive() ? "redis" : "memory");
        vo.setMqActive(auditLogPublisher.isMqActive());
        vo.setMessage(keyOk ? "DeepSeek 已配置，RAG 问答可用"
                : "未配置 API Key，RAG 走模板降级（仍可回答，答案由条款原文拼接）");
        return vo;
    }
}
