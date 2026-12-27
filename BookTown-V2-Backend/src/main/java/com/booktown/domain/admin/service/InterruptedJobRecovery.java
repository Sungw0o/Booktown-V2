package com.booktown.domain.admin.service;

import com.booktown.domain.admin.entity.ContentJob;
import com.booktown.domain.illustration.entity.IllustrationJob;
import com.booktown.domain.quiz.entity.QuizJob;
import com.booktown.domain.summary.entity.SummaryJob;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 작업 큐는 메모리에만 있어 앱이 종료되면 이전 작업을 이어받을 주체가 없다.
 * 이번 실행 전에 만들어진 미완료 작업을 실패로 닫아 사용자가 다시 요청할 수 있게 한다.
 */
// ponytail: 백엔드가 한 대이고 옛 컨테이너가 멈춘 뒤 새 컨테이너가 뜬다는 전제(compose.prod.yaml).
// 여러 대나 무중단 배포로 바꾸면 작업별 소유 인스턴스와 heartbeat 기준으로 바꿔야 한다.
@Slf4j
@Component
@RequiredArgsConstructor
public class InterruptedJobRecovery implements ApplicationRunner {

    private static final List<Class<?>> JOB_TYPES =
            List.of(SummaryJob.class, IllustrationJob.class, QuizJob.class, ContentJob.class);
    private static final String ERROR_MESSAGE = "서버가 재시작되어 작업이 중단되었습니다. 다시 요청해주세요.";

    private final EntityManager entityManager;
    // created_at이 초 단위 DATETIME이라, 시작 직후 만든 작업이 더 이른 시각으로 저장되지 않도록 초로 맞춘다.
    private final LocalDateTime startedAt = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (Class<?> jobType : JOB_TYPES) {
            int closed = entityManager.createQuery("""
                            update %s j
                            set j.status = FAILED, j.errorMessage = :message, j.retryable = true, j.updatedAt = :now
                            where j.status in (QUEUED, PROCESSING) and j.createdAt < :startedAt
                            """.formatted(jobType.getSimpleName()))
                    .setParameter("message", ERROR_MESSAGE)
                    .setParameter("now", LocalDateTime.now())
                    .setParameter("startedAt", startedAt)
                    .executeUpdate();
            if (closed > 0) {
                log.warn("Closed {} interrupted {} rows as FAILED", closed, jobType.getSimpleName());
            }
        }
    }
}
