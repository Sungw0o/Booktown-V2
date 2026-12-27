package com.booktown.global.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiConfig {

    // Spring AI는 Builder만 자동 등록한다. @ConditionalOnBean은 자동 설정보다 먼저 평가되므로 모델 설정값을 기준으로 한다.
    @Bean
    @ConditionalOnProperty(name = "spring.ai.model.chat", havingValue = "openai", matchIfMissing = true)
    public ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();
    }
}
