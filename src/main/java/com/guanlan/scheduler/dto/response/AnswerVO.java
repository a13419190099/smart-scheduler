package com.guanlan.scheduler.dto.response;

import lombok.Data;

import java.util.List;

/** AI 回答：答案 + 引用条款（可溯源）+ 是否拒答 + 知识库版本。 */
@Data
public class AnswerVO {
    private String answerId;
    private String answer;
    private boolean refused;          // 是否拒答
    private List<Citation> citations; // 引用的条款
    private String kbVersion;
    private String mode;              // deepseek / template

    @Data
    public static class Citation {
        private String clauseId;   // 如 S1-第七条（五）
        private String sourceUrl;
        private double score;
    }
}
