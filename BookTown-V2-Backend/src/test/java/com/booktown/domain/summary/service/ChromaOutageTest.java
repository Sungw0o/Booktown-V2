package com.booktown.domain.summary.service;

import com.booktown.domain.book.entity.Chapter;
import com.booktown.domain.summary.document.SummaryDocument;
import com.booktown.domain.summary.repository.SummaryDocumentRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** ChromaDB가 연결만 받고 응답하지 않아도 앱이 시작되고, 요약은 원문 발췌로 끝나야 한다. */
@ActiveProfiles("test")
@SpringBootTest(properties = {
        "spring.ai.vectorstore.chroma.initialize-schema=true",
        "booktown.chroma.read-timeout=1s"
})
@MockitoBean(types = EmbeddingModel.class)
class ChromaOutageTest {

    private static final ServerSocket SILENT_CHROMA = openSilentServer();

    @MockitoBean
    private SummaryJobTransactionService transactionService;
    @MockitoBean
    private SummaryDocumentRepository summaryDocumentRepository;
    @MockitoBean
    private ChatClient chatClient;
    @Autowired
    private SummaryProcessor summaryProcessor;

    @DynamicPropertySource
    static void chromaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.vectorstore.chroma.client.host", () -> "http://127.0.0.1");
        registry.add("spring.ai.vectorstore.chroma.client.port", SILENT_CHROMA::getLocalPort);
    }

    @AfterAll
    static void closeServer() throws IOException {
        SILENT_CHROMA.close();
    }

    @Test
    void summary_completes_from_original_text_when_chroma_does_not_respond() {
        Chapter chapter = Chapter.create(null, 1, "1부", "원문 발췌에 들어갈 문장");
        when(transactionService.updateJobToProcessing(1L)).thenReturn(
                new SummaryJobTransactionService.SummaryWork(10L, 20L, "제목", "저자", "소개", List.of(chapter)));
        ChatClient.ChatClientRequestSpec request = mock(ChatClient.ChatClientRequestSpec.class, RETURNS_DEEP_STUBS);
        when(chatClient.prompt()).thenReturn(request);
        when(request.user(anyString())).thenReturn(request);
        when(request.call().content()).thenReturn("요약 결과");

        summaryProcessor.process(1L, false);

        verify(transactionService, timeout(10_000)).updateJobToCompleted(eq(1L), any());
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(request).user(prompt.capture());
        assertThat(prompt.getValue()).contains("원문 발췌에 들어갈 문장");
        verify(summaryDocumentRepository).save(any(SummaryDocument.class));
    }

    private static ServerSocket openSilentServer() {
        try {
            return new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
