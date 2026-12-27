package com.booktown.global.config;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

/** 요약·퀴즈 처리기가 쓰는 ChatClient가 운영과 같은 자동 설정 경로로 등록되는지 확인한다. */
@ActiveProfiles("test")
@SpringBootTest(properties = {"spring.ai.model.chat=openai", "spring.ai.openai.api-key=test-key"})
@MockitoBean(types = {VectorStore.class, EmbeddingModel.class})
class AiConfigTest {

    @Autowired
    private ObjectProvider<ChatClient> chatClientProvider;

    @Test
    void chatClientIsRegisteredWhenOpenAiChatIsEnabled() {
        assertThat(chatClientProvider.getIfAvailable()).isNotNull();
    }
}
