package com.guanlan.scheduler.service;

import com.guanlan.scheduler.config.RabbitMQConfig;
import com.guanlan.scheduler.entity.AuditLog;
import com.guanlan.scheduler.mapper.AuditLogMapper;
import com.guanlan.scheduler.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 审计日志发布者：优先异步投递 RabbitMQ，失败降级为同步入库。
 *
 * <p>为什么降级：审计日志是辅助功能，绝不能因为 MQ 没启动就拖垮排课主流程。
 * 但审计记录本身不能丢，所以降级路径直接写库。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditLogPublisher {

    private final RabbitTemplate rabbitTemplate;
    private final AuditLogMapper auditLogMapper;
    private volatile boolean mqAvailable = true;
    /** 降级后多久试探一次 MQ 是否恢复（毫秒）。 */
    private static final long RETRY_COOLDOWN_MS = 30_000L;
    private volatile long lastFailureAt = 0L;

    public void publish(AuditLog entry) {
        // 必须在同步调用栈里取操作人：MQ 消费线程中 ThreadLocal 已被 filter 清空。
        // 一处统一补齐，覆盖 generate/confirm/update/cancel/AI 问答全部调用点。
        if (entry.getOperatorId() == null) {
            UserContext.CurrentUser cu = UserContext.get();
            if (cu != null) entry.setOperatorId(cu.getUserId());
        }
        // 降级期间定期重试：Docker 后启动 / MQ 重启后要能自动恢复异步模式，而不是永久同步。
        if (!mqAvailable && System.currentTimeMillis() - lastFailureAt >= RETRY_COOLDOWN_MS) {
            mqAvailable = true;
            log.info("冷却结束，尝试恢复 RabbitMQ 审计日志异步投递");
        }
        if (mqAvailable) {
            try {
                rabbitTemplate.convertAndSend(
                        RabbitMQConfig.AUDIT_EXCHANGE, RabbitMQConfig.AUDIT_ROUTING_KEY, entry);
                return;
            } catch (Exception e) {
                lastFailureAt = System.currentTimeMillis();
                mqAvailable = false;
                log.warn("RabbitMQ 投递审计日志失败，降级同步入库: {}", e.getMessage());
            }
        }
        auditLogMapper.insert(entry);
    }

    public boolean isMqActive() {
        return mqAvailable;
    }
}
