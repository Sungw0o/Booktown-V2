package com.booktown.domain.summary.service;

import com.booktown.domain.book.entity.Chapter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class RagServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void reindexing_same_book_reuses_chunk_ids() {
        VectorStore vectorStore = mock(VectorStore.class);
        RagService ragService = new RagService(vectorStore);
        Chapter chapter = Chapter.create(null, 1, "1부", "가".repeat(2_500));
        ReflectionTestUtils.setField(chapter, "id", 7L);

        ragService.indexChapters(3L, List.of(chapter));
        ragService.indexChapters(3L, List.of(chapter));

        ArgumentCaptor<List<Document>> added = ArgumentCaptor.forClass(List.class);
        verify(vectorStore, times(2)).add(added.capture());
        List<String> first = added.getAllValues().get(0).stream().map(Document::getId).toList();
        List<String> second = added.getAllValues().get(1).stream().map(Document::getId).toList();
        assertThat(first).hasSize(3).doesNotHaveDuplicates();
        assertThat(second).isEqualTo(first);
    }
}
