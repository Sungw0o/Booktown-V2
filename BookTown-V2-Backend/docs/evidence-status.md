# BookTown V2 검증 현황

README와 포트폴리오에서 사용하는 기술 주장을 코드·설정·실행 증거 수준으로 구분합니다. 구현이 존재한다는 사실과 운영 환경에서 효과가 재현됐다는 사실을 섞지 않는 것이 목적입니다.

## 증거 등급

| 등급 | 의미 |
|---|---|
| 실행 확인 | 명령 출력, 테스트 결과, 로그 또는 원본 측정값으로 재현 |
| 자동 테스트 | 저장소의 테스트가 해당 동작을 직접 검증 |
| 코드·설정 확인 | 구현이나 설정은 있으나 실제 장애·부하 조건 실행 증거는 없음 |
| 후속 검증 | 주장에 필요한 직접 증거가 아직 없음 |

## 기능·운영 주장별 상태

| 항목 | 근거 | 상태 | 안전한 표현 |
|---|---|---|---|
| Job 상태 기반 비동기 처리 | Summary·Download Job 서비스와 관련 테스트 | 자동 테스트 + 코드 확인 | Job 상태를 저장하고 커밋 이후 처리를 시작하도록 구성 |
| ChromaDB 검색 실패 fallback | `ChromaOutageTest`, 실제 컨테이너 중지·일시정지 확인 | 실행 확인 + 자동 테스트 | ChromaDB가 꺼지거나 응답하지 않아도 앱이 시작되고 원문 발췌로 요약을 완료 |
| RAG 재색인 중복 제거 | `RagServiceTest`, 실제 ChromaDB 통합 테스트 | 실행 확인 + 자동 테스트 | 같은 책을 두 번 색인했을 때 상위 5개 중 서로 다른 조각이 3개→5개 |
| Redis Refresh Token Lua | Lua 스크립트, 결과 코드 단위 테스트, 실제 Redis 병렬 통합 테스트 | 실행 확인 + 자동 테스트 | 검증·교체·삭제를 Lua 원자 연산으로 구성하고, 동일 토큰의 병렬 갱신은 한 요청만 성공함을 확인 |
| 퀴즈 이력 복합 인덱스 | 재현 SQL, 인덱스 전후 `EXPLAIN ANALYZE` 원문 5회 | 실행 확인 | 50만 건 중 HEAVY 사용자 10만 건 조회에서 읽은 행 100,000→20, 중앙값 66.7ms→2.02ms |
| readiness 확인 | HealthController와 CI/CD 워크플로 | 코드·설정 확인 | 배포 후 readiness를 확인하도록 구성 |
| 이전 이미지 롤백 | `.github/workflows/cicd.yml` | 설정 확인 | readiness 실패 시 이전 이미지 재기동 흐름 구성 |
| N+1 개선 | 조회 코드, fetch join·EntityGraph·batch 적용 | 코드 확인 | 조회 경로에 맞춰 N+1 완화 전략 적용 |
| k6 부하 검증 | `performance/k6/health-check.js` | 스크립트 확인 | health endpoint 부하 스모크 스크립트 구성 |

## 실행 확인한 항목

### Redis 동시성

`RefreshTokenServiceRedisIntegrationTest`가 Redis 7.4에 같은 기존 Refresh Token으로 32개 갱신 요청을 동시에 보냅니다. 2026-08-13 로컬 실행에서 정확히 1개 요청만 성공하고 나머지 31개는 `REFRESH_TOKEN_REUSED` 또는 `REFRESH_TOKEN_NOT_FOUND`로 거절됐습니다. 실행 환경과 명령은 [Redis Refresh Token 병렬 통합 테스트](REDIS_REFRESH_TOKEN_CONCURRENCY_TEST.md)에 기록했습니다.

## 아직 성과 수치로 사용하지 않는 항목

### ChromaDB readiness 정책

장애 시 fallback은 [실행으로 확인](RAG_RETRIEVAL_EVALUATION.md)했습니다. 다만 readiness는 ChromaDB를 필수 의존성으로 판단해 503을 반환합니다. 애플리케이션 동작과 배포 정책이 다르므로 의도를 정리해야 합니다.

### RAG 검색 품질

로컬 임베딩 모델로 분할 방식을 비교했지만 바꿀 만한 차이가 없었습니다. 운영 임베딩 모델과 요약 품질은 측정하지 않았으므로 품질 향상 수치로 쓰지 않습니다.

### 배포 롤백

이전 이미지 재기동 로직은 워크플로에서 확인됩니다. 다만 실패 이미지를 배포하거나 의존성 장애를 주입해 롤백을 재현한 GitHub Actions 로그는 별도 보관되지 않았습니다.

### API·부하 성능 개선 수치

퀴즈 이력 복합 인덱스는 별도 재현 보고서와 원시 실행계획을 보관했습니다. 그 외 k6 기반 API·부하 측정은 비교 전후의 JSON 출력, 실행 환경, 데이터 규모가 저장소에 없습니다. 성능 수치를 공개하려면 다음을 함께 보관합니다.

1. 동일한 k6 스크립트와 VU·duration 조건
2. 테스트 데이터 규모와 인덱스 상태
3. 변경 전후 raw JSON 결과
4. 커밋 SHA와 실행 날짜

## 다음 검증 순서

1. 실패 배포를 주입한 rollback 실행 로그 보관
2. 동일 조건의 k6 전후 결과를 `performance/results`에 보관
