package com.guanlan.scheduler.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guanlan.scheduler.dto.response.SchedulePreviewVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 排课预览缓存：Redis 优先，不可用时自动降级到进程内存。
 *
 * <p>为什么要降级：Docker 里的 Redis 可能没启动，若缓存不可用就抛异常，
 * 整个排课预览功能都废了。降级保证「核心功能永远可用」，Redis 只是加速与跨实例共享。</p>
 *
 * <p>存储编码用 <b>JSON</b>（Jackson），不用 Java 原生序列化。原因：原生序列化要求整条
 * 引用链上的每个类都 implements Serializable，只要漏一个嵌套 DTO（曾经就是
 * SchedulePreviewVO 里的 List&lt;ScheduleVO&gt; 漏了）就会在运行时抛
 * NotSerializableException，而编译期完全看不出来。JSON 没有这个约束，
 * 且 redis-cli 里能直接读懂内容，便于排查。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PreviewCache {

    private static final String KEY_PREFIX = "scheduler:preview:";
    private static final Duration TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;
    /** Spring 容器里那个配置好的 ObjectMapper（带 JavaTimeModule），直接复用不要 new。 */
    private final ObjectMapper objectMapper;

    @Value("${scheduler.preview-cache:auto}")
    private String cacheMode;

    /** 内存兜底。 */
    private final Map<String, PreviewSnapshot> memory = new ConcurrentHashMap<>();
    /** Redis 是否可用；探测失败后冷却一段时间再试，避免每次请求都等超时。 */
    private volatile boolean redisAvailable = true;
    /** 降级后多久重试一次（毫秒）：Docker 后启动 / Redis 重启后要能自动恢复。 */
    private static final long RETRY_COOLDOWN_MS = 30_000L;
    private volatile long lastFailureAt = 0L;

    /** 缓存条目：VO + 学期 + 确认标记。字段都是可 JSON 化的简单类型/POJO。 */
    public static class PreviewSnapshot {
        private SchedulePreviewVO vo;
        private Long termId;
        private long createdAt;
        private boolean confirmed;

        public SchedulePreviewVO getVo() { return vo; }
        public void setVo(SchedulePreviewVO vo) { this.vo = vo; }
        public Long getTermId() { return termId; }
        public void setTermId(Long termId) { this.termId = termId; }
        public long getCreatedAt() { return createdAt; }
        public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
        public boolean isConfirmed() { return confirmed; }
        public void setConfirmed(boolean confirmed) { this.confirmed = confirmed; }
    }

    public void put(String previewId, PreviewSnapshot snapshot) {
        if (useRedis()) {
            try {
                // 先序列化再写：序列化失败属于代码问题，不该被当成「Redis 挂了」而降级，
                // 所以这一步单独处理，不调 markRedisFailure。
                String json = objectMapper.writeValueAsString(snapshot);
                redisTemplate.opsForValue().set(KEY_PREFIX + previewId, json, TTL);
                return;
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                log.error("预览快照 JSON 序列化失败（数据结构问题，需修代码）: {}", e.getMessage());
            } catch (Exception e) {
                // 到这里说明是 Redis 连接/超时问题，才进入降级
                markRedisFailure("写入预览", e);
            }
        }
        // 惰性清理：内存兜底没有 Redis 的 TTL 自动过期，写入时顺手剔除过期条目，
        // 否则每次 generate 都留下一个快照，长时间运行会内存泄漏。
        long now = System.currentTimeMillis();
        memory.entrySet().removeIf(e -> now - e.getValue().getCreatedAt() > TTL.toMillis());
        memory.put(previewId, snapshot);
    }

    public PreviewSnapshot get(String previewId) {
        if (useRedis()) {
            String json;
            try {
                json = redisTemplate.opsForValue().get(KEY_PREFIX + previewId);
            } catch (Exception e) {
                markRedisFailure("读取预览", e);
                return memory.get(previewId);
            }
            if (json == null) {
                // Redis 里没有可能是过期被删，也可能是从未写过；不回退内存，避免读到陈旧数据。
                return null;
            }
            try {
                return objectMapper.readValue(json, PreviewSnapshot.class);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                // 脏数据/旧格式：删掉这个 key 当成未命中，不能因此判定 Redis 不可用
                log.warn("预览缓存内容无法解析，已丢弃该 key: {}（{}）", previewId, e.getMessage());
                try {
                    redisTemplate.delete(KEY_PREFIX + previewId);
                } catch (Exception ignore) {
                    // 删不掉也不影响本次请求
                }
                return null;
            }
        }
        return memory.get(previewId);
    }

    public void markConfirmed(String previewId, PreviewSnapshot snapshot) {
        snapshot.setConfirmed(true);
        put(previewId, snapshot);
    }

    public void remove(String previewId) {
        if (useRedis()) {
            try {
                redisTemplate.delete(KEY_PREFIX + previewId);
            } catch (Exception e) {
                markRedisFailure("删除预览", e);
            }
        }
        memory.remove(previewId);
    }

    /** 是否启用 Redis："force" 必须成功，"memory" 强制内存，"auto" 探测可用则用。 */
    private boolean useRedis() {
        if ("memory".equalsIgnoreCase(cacheMode)) return false;
        if ("force".equalsIgnoreCase(cacheMode)) return true;
        if (!redisAvailable && System.currentTimeMillis() - lastFailureAt >= RETRY_COOLDOWN_MS) {
            redisAvailable = true;
            log.info("冷却结束，尝试恢复 Redis 预览缓存");
        }
        return redisAvailable;
    }

    /** 记录一次 Redis 失败并进入冷却。 */
    private void markRedisFailure(String operation, Exception e) {
        log.warn("Redis {}失败，降级到内存: {}", operation, e.getMessage());
        lastFailureAt = System.currentTimeMillis();
        redisAvailable = false;
    }

    /** 是否真正落在 Redis（供健康检查接口展示）。 */
    public boolean isRedisActive() {
        return useRedis();
    }
}
