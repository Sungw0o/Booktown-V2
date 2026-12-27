package com.booktown.domain.summary.service;

import com.booktown.domain.book.entity.Chapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chroma.vectorstore.ChromaApi;
import org.springframework.ai.chroma.vectorstore.ChromaVectorStore;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 실제 ChromaDB에서 같은 책을 두 번 색인해도 상위 5개가 서로 다른 조각인지 확인한다. */
class RagServiceChromaIntegrationTest {

    private RagService ragService;

    @BeforeEach
    void connectToChroma() throws Exception {
        assumeTrue(Boolean.parseBoolean(System.getenv("BOOKTOWN_CHROMA_INTEGRATION")),
                "Set BOOKTOWN_CHROMA_INTEGRATION=true to run the real ChromaDB integration test");
        String url = System.getenv().getOrDefault("BOOKTOWN_CHROMA_URL", "http://127.0.0.1:18000");
        ChromaApi api = new ChromaApi(url, RestClient.builder(), JsonMapper.builder().build());
        ChromaVectorStore store = ChromaVectorStore.builder(api, new CharacterCountEmbedding())
                .collectionName("rag-it-" + System.nanoTime())
                .initializeSchema(true)
                .build();
        store.afterPropertiesSet();
        ragService = new RagService(store);
    }

    @Test
    void reindexing_does_not_fill_top_results_with_duplicates() {
        StringBuilder content = new StringBuilder();
        for (char letter = 'a'; letter <= 'j'; letter++) {
            content.append(String.valueOf(letter).repeat(900));
        }
        Chapter chapter = Chapter.create(null, 1, "1부", content.toString());
        ReflectionTestUtils.setField(chapter, "id", 1L);

        ragService.indexChapters(1L, List.of(chapter));
        ragService.indexChapters(1L, List.of(chapter));
        List<String> top = Arrays.asList(ragService.retrieveContext(1L, "abcde").split("\n\n"));

        System.out.printf("top=%d, distinct=%d%n", top.size(), top.stream().distinct().count());
        assertThat(top).hasSize(5).doesNotHaveDuplicates();
    }

    /** 글자 수를 세는 결정적 임베딩. 외부 모델과 비용 없이 저장·검색 경로만 확인한다. */
    private static class CharacterCountEmbedding implements EmbeddingModel {

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            List<Embedding> embeddings = new ArrayList<>();
            for (String text : request.getInstructions()) {
                embeddings.add(new Embedding(vector(text), embeddings.size()));
            }
            return new EmbeddingResponse(embeddings);
        }

        @Override
        public float[] embed(Document document) {
            return vector(document.getText());
        }

        private float[] vector(String text) {
            float[] vector = new float[26];
            text.chars().filter(c -> c >= 'a' && c <= 'z').forEach(c -> vector[c - 'a']++);
            return vector;
        }
    }
}
