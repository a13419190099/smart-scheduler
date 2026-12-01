package com.guanlan.scheduler.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** RabbitMQ 拓扑：审计日志走 direct 交换机 + 专用队列，失败可重试、可堆积不丢。 */
@Configuration
public class RabbitMQConfig {

    public static final String AUDIT_EXCHANGE = "scheduler.audit.exchange";
    public static final String AUDIT_QUEUE = "scheduler.audit.queue";
    public static final String AUDIT_ROUTING_KEY = "audit.log";

    @Bean
    public DirectExchange auditExchange() {
        return new DirectExchange(AUDIT_EXCHANGE, true, false);
    }

    @Bean
    public Queue auditQueue() {
        // durable=true：RabbitMQ 重启后队列不丢
        return new Queue(AUDIT_QUEUE, true);
    }

    @Bean
    public Binding auditBinding(DirectExchange auditExchange, Queue auditQueue) {
        return BindingBuilder.bind(auditQueue).to(auditExchange).with(AUDIT_ROUTING_KEY);
    }

    /** JSON 转换器：消息体可读，消费者直接反序列化成 AuditLog 对象。 */
    @Bean
    public Jackson2JsonMessageConverter jackson2JsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
