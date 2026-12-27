package com.booktown.domain.admin.service;

import com.booktown.BooktownBackendApplication;
import com.booktown.domain.admin.entity.ContentJob;
import com.booktown.domain.admin.entity.ContentJobStatus;
import com.booktown.domain.admin.repository.ContentJobRepository;
import com.booktown.domain.book.entity.Book;
import com.booktown.domain.book.entity.Chapter;
import com.booktown.domain.book.entity.Country;
import com.booktown.domain.book.entity.Genre;
import com.booktown.domain.book.entity.Scene;
import com.booktown.domain.book.repository.BookRepository;
import com.booktown.domain.book.repository.ChapterRepository;
import com.booktown.domain.book.repository.SceneRepository;
import com.booktown.domain.illustration.dto.CreateIllustrationRequest;
import com.booktown.domain.illustration.entity.IllustrationJob;
import com.booktown.domain.illustration.entity.IllustrationJobStatus;
import com.booktown.domain.illustration.entity.IllustrationStyle;
import com.booktown.domain.illustration.repository.IllustrationJobRepository;
import com.booktown.domain.illustration.service.IllustrationProcessor;
import com.booktown.domain.illustration.service.IllustrationService;
import com.booktown.domain.quiz.entity.QuizDifficulty;
import com.booktown.domain.quiz.entity.QuizJob;
import com.booktown.domain.quiz.entity.QuizJobStatus;
import com.booktown.domain.quiz.repository.QuizJobRepository;
import com.booktown.domain.summary.dto.CreateSummaryRequest;
import com.booktown.domain.summary.entity.SummaryJob;
import com.booktown.domain.summary.entity.SummaryJobStatus;
import com.booktown.domain.summary.repository.SummaryJobRepository;
import com.booktown.domain.summary.service.SummaryProcessor;
import com.booktown.domain.summary.service.SummaryService;
import com.booktown.domain.user.entity.User;
import com.booktown.domain.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

/** 같은 DB에 앱 컨텍스트를 다시 띄워 재시작을 재현한다. AI 처리기는 가짜라 외부 호출이 없다. */
class InterruptedJobRecoveryTest {

    private final String dbUrl = "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    private ConfigurableApplicationContext app;
    private User user;
    private Book book;
    private Scene scene;

    @BeforeEach
    void startFirstApp() {
        app = startApp("create");
        user = bean(UserRepository.class).save(User.local("reader@example.com", "reader", "hash"));
        book = Book.create("Title", "Author", "Intro", null, Genre.NOVEL, Country.WESTERN);
        book.markContentUploaded();
        book = bean(BookRepository.class).save(book);
        Chapter chapter = bean(ChapterRepository.class).save(Chapter.create(book, 1, "Chapter", "Content"));
        scene = bean(SceneRepository.class).save(Scene.create(book, chapter, "Scene", "Excerpt", 1));
    }

    @AfterEach
    void stopApp() {
        app.close();
    }

    @Test
    void restartClosesInterruptedJobsSoUserCanRequestAgain() {
        SummaryJob summary = SummaryJob.create(user, book);
        summary.markProcessing();
        bean(SummaryJobRepository.class).save(summary);
        IllustrationJob illustration = bean(IllustrationJobRepository.class)
                .save(IllustrationJob.create(user, scene, IllustrationStyle.INK, null));

        restart();

        assertThatCode(() -> bean(SummaryService.class)
                .createSummary(user.getId(), book.getId(), new CreateSummaryRequest("full")))
                .doesNotThrowAnyException();
        assertThatCode(() -> bean(IllustrationService.class)
                .createIllustration(user.getId(), scene.getId(), new CreateIllustrationRequest("INK", null)))
                .doesNotThrowAnyException();
        SummaryJob closed = bean(SummaryJobRepository.class).findById(summary.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(SummaryJobStatus.FAILED);
        assertThat(closed.isRetryable()).isTrue();
        assertThat(closed.getErrorMessage()).isNotBlank();
        assertThat(closed.getUpdatedAt()).isAfter(summary.getUpdatedAt());
        assertThat(bean(IllustrationJobRepository.class).findById(illustration.getId()).orElseThrow().getStatus())
                .isEqualTo(IllustrationJobStatus.FAILED);
    }

    @Test
    void restartClosesInterruptedQuizAndContentJobs() {
        QuizJob quiz = bean(QuizJobRepository.class).save(QuizJob.create(user, book, 5, QuizDifficulty.EASY));
        ContentJob content = bean(ContentJobRepository.class).save(ContentJob.create(book));

        restart();

        assertThat(bean(QuizJobRepository.class).findById(quiz.getId()).orElseThrow().getStatus())
                .isEqualTo(QuizJobStatus.FAILED);
        assertThat(bean(ContentJobRepository.class).findById(content.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentJobStatus.FAILED);
    }

    @Test
    void restartKeepsCompletedJobs() {
        SummaryJob completed = SummaryJob.create(user, book);
        completed.markCompleted("summary-id");
        bean(SummaryJobRepository.class).save(completed);

        restart();

        assertThat(bean(SummaryJobRepository.class).findById(completed.getId()).orElseThrow().getStatus())
                .isEqualTo(SummaryJobStatus.COMPLETED);
    }

    @Test
    void recoveryKeepsJobsCreatedByRunningApp() {
        restart();
        SummaryJob processing = SummaryJob.create(user, book);
        processing.markProcessing();
        bean(SummaryJobRepository.class).save(processing);
        QuizJob queued = bean(QuizJobRepository.class).save(QuizJob.create(user, book, 5, QuizDifficulty.EASY));

        bean(InterruptedJobRecovery.class).run(null);

        assertThat(bean(SummaryJobRepository.class).findById(processing.getId()).orElseThrow().getStatus())
                .isEqualTo(SummaryJobStatus.PROCESSING);
        assertThat(bean(QuizJobRepository.class).findById(queued.getId()).orElseThrow().getStatus())
                .isEqualTo(QuizJobStatus.QUEUED);
    }

    private void restart() {
        app.close();
        // 복구 기준 시각은 초 단위로 잘린다. 실제 재시작은 몇 초 걸리지만 테스트는 1초 안에 끝날 수 있어 다음 초까지 기다린다.
        LockSupport.parkNanos(Duration.ofMillis(1100).toNanos());
        app = startApp("none");
    }

    private ConfigurableApplicationContext startApp(String ddlAuto) {
        return new SpringApplicationBuilder(BooktownBackendApplication.class)
                .profiles("test")
                .properties("spring.main.banner-mode=off")
                .initializers(context -> {
                    GenericApplicationContext ctx = (GenericApplicationContext) context;
                    registerFake(ctx, VectorStore.class);
                    registerFake(ctx, EmbeddingModel.class);
                    registerFake(ctx, SummaryProcessor.class);
                    registerFake(ctx, IllustrationProcessor.class);
                })
                .run("--spring.datasource.url=" + dbUrl,
                        "--spring.jpa.hibernate.ddl-auto=" + ddlAuto,
                        "--spring.sql.init.mode=never",
                        "--spring.ai.vectorstore.type=none",
                        "--server.port=0",
                        "--management.server.port=0");
    }

    private <T> void registerFake(GenericApplicationContext ctx, Class<T> type) {
        ctx.registerBean("fake" + type.getSimpleName(), type, () -> mock(type), bd -> bd.setPrimary(true));
    }

    private <T> T bean(Class<T> type) {
        return app.getBean(type);
    }
}
