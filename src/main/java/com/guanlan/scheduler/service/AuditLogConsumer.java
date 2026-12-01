package com.guanlan.scheduler.service;

import com.guanlan.scheduler.config.RabbitMQConfig;
import com.guanlan.scheduler.entity.AuditLog;
import com.guanlan.scheduler.mapper.AuditLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/** 审计日志消费者：从队列取消息异步落库，与排课主流程解耦。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditLogConsumer {

    private final AuditLogMapper auditLogMapper;

    @RabbitListener(queues = RabbitMQConfig.AUDIT_QUEUE)
    public void handle(AuditLog auditLog) {
        try {
            auditLogMapper.insert(auditLog);
        } catch (Exception e) {
            log.error("审计日志消费失败: {}", e.getMessage());
            throw e; // 抛异常触发重试；三次仍失败进死信，由运维排查
        }
    }
}
