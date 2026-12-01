package com.guanlan.scheduler.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * 启动时从 week0-chatbot 的 .env 读取 DEEPSEEK_API_KEY 注入环境。
 *
 * <p>为什么这样做：Key 绝不硬编码进代码或 git；复用你已有的 Key，不重复申请。
 * 优先级：系统环境变量 > .env 文件 > 空（空则 AI 走模板降级）。
 * .env 路径可用 DEEPSEEK_ENV_FILE 环境变量覆盖，默认指向你本机的 week0-chatbot。</p>
 */
@Slf4j
@Component
public class DeepSeekKeyLoader implements EnvironmentPostProcessor {

    private static final String DEFAULT_ENV_FILE = "D:/work Buddy/week0-chatbot/.env";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        // 环境变量已有值则跳过
        if (env.getProperty("DEEPSEEK_API_KEY") != null
                && !env.getProperty("DEEPSEEK_API_KEY").isBlank()) return;

        String envFile = env.getProperty("DEEPSEEK_ENV_FILE", DEFAULT_ENV_FILE);
        try {
            Path path = Path.of(envFile);
            if (!Files.exists(path)) {
                log.warn("DeepSeek .env 不存在({})，AI 问答将走模板降级", envFile);
                return;
            }
            Map<String, Object> props = new HashMap<>();
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isBlank() || trimmed.startsWith("#") || !trimmed.contains("=")) continue;
                int idx = trimmed.indexOf('=');
                String key = trimmed.substring(0, idx).trim();
                String value = trimmed.substring(idx + 1).trim().replaceAll("^\"|\"$", "");
                if ("DEEPSEEK_API_KEY".equals(key) && !value.isBlank()) {
                    props.put("DEEPSEEK_API_KEY", value);
                    log.info("已从 .env 加载 DeepSeek Key（长度 {}），AI 问答可用", value.length());
                }
            }
            if (!props.isEmpty()) {
                env.getPropertySources().addFirst(new MapPropertySource("deepseekEnvFile", props));
            }
        } catch (IOException e) {
            log.warn("读取 DeepSeek .env 失败：{}，AI 问答将走模板降级", e.getMessage());
        }
    }
}
