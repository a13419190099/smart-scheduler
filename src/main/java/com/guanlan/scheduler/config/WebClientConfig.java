package com.guanlan.scheduler.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * WebClient 单例配置。
 *
 * <p>为什么必须是 Bean：WebClient 内部持有连接池，每次提问 new 一个会让连接无法复用，
 * 高频问答下迅速耗尽文件描述符。Spring 容器只建一次，全局共享连接池。</p>
 */
@Configuration
public class WebClientConfig {

    @Bean
    public WebClient deepSeekWebClient(@Value("${deepseek.base-url:https://api.deepseek.com}") String baseUrl,
                                       @Value("${deepseek.api-key:}") String apiKey) {
        return WebClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }
}
