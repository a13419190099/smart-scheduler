package com.guanlan.scheduler.dto.response;

import lombok.Data;

/** AI 模块健康检查：知识库条数、模型是否可用、缓存与 MQ 状态。 */
@Data
public class HealthVO {
    private String status;
    private int knowledgeChunks;
    private String kbVersion;
    private boolean deepseekConfigured;
    private String cacheMode;      // redis / memory
    private boolean mqActive;
    private String message;
}
