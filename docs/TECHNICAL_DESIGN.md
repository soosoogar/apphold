# 모아가계부 기술 설계서

## 1. 권장 기술 스택

### Backend

- Java 21 LTS
- Spring Boot 3.x
- Spring Web, Validation, Security, Data JPA
- PostgreSQL
- Flyway 데이터베이스 마이그레이션
- Redis: 캐시, 초대 코드, 선택적 분산 락
- JWT Access Token + 회전형 Refresh Token
- Spring Batch 또는 별도 비동기 작업: 대용량 파일 가져오기
- OpenAPI/Swagger
- Testcontainers, JUnit 5, MockMvc

### Android

- Kotlin
- Jetpack Compose + Material 3
- MVVM 또는 단방향 데이터 흐름
- Hilt, Retrofit/OkHttp, Kotlin Serialization
- Room, DataStore, WorkManager
- Navigation Compose
- Vico 또는 MPAndroidChart 계열 차트 라이브러리 검토

### 운영

- Docker Compose 기반 로컬 개발
- GitHub Actions 기반 빌드·테스트
- 초기에는 단일 Spring Boot 애플리케이션(모듈러 모놀리스)
- 객체 저장소: 가져오기 원본과 백업 파일을 보관할 경우 S3 호환 저장소
- Firebase Cloud Messaging: 예산·반복 거래 알림

## 2. 아키텍처 원칙

- 초기에는 마이크로서비스 대신 배포와 트랜잭션 관리가 쉬운 모듈러 모놀리스를 사용한다.
- 도메인별 패키지를 나누고 컨트롤러-서비스-도메인-저장소 의존성을 명확히 한다.
- 금액은 부동소수점이 아닌 `Long` 원 단위 또는 `BigDecimal`로 저장한다.
- 거래 원장을 사실의 기준으로 두고 통계는 원장에서 재생성 가능해야 한다.
- 가져오기 원본과 최종 거래를 분리해 추적성과 병합 취소를 보장한다.

## 3. 백엔드 모듈 구조

```text
com.example.moneybook
├─ auth
├─ member
├─ ledger
│  ├─ transaction
│  ├─ category
│  └─ paymentmethod
├─ budget
├─ recurring
├─ importdata
├─ analytics
├─ group
├─ settlement
├─ notification
└─ common
```

각 모듈은 가능하면 다음 구조를 갖는다.

```text
api        HTTP 요청/응답 DTO와 Controller
application 유스케이스와 트랜잭션 경계
domain     엔티티, 값 객체, 도메인 규칙
infra      JPA 저장소, 외부 시스템 어댑터
```

## 4. 핵심 데이터 모델

| 테이블 | 주요 필드 |
|---|---|
| members | id, email, password_hash, nickname, timezone, currency, status |
| ledgers | id, owner_type, owner_id, name, currency |
| categories | id, ledger_id, type, name, icon, color, parent_id, is_default, active |
| payment_methods | id, ledger_id, type, name, balance, linked_account_id, billing_day, cycle_start_day, active |
| transactions | id, ledger_id, type, amount, occurred_at, category_id, payment_method_id, merchant, memo, source, version, deleted_at |
| transfers | transaction_id, from_payment_method_id, to_payment_method_id, fee_amount |
| transaction_sources | id, transaction_id, source_type, external_key, raw_payload_hash, raw_payload |
| budgets | id, ledger_id, year_month, category_id, amount, alert_thresholds |
| recurring_rules | id, ledger_id, type, schedule, template_payload, next_run_at, mode, active |
| import_jobs | id, ledger_id, file_name, status, total_count, success_count, error_count |
| import_rows | id, job_id, raw_data, parsed_data, status, duplicate_score, matched_transaction_id |
| merchant_rules | id, ledger_id, keyword, match_type, category_id, priority |
| groups | id, ledger_id, name, invite_code_hash |
| group_members | group_id, member_id, role, status |
| settlements | id, group_id, title, payer_id, amount, status |
| settlement_shares | settlement_id, member_id, share_amount, paid_at |
| audit_logs | id, actor_id, ledger_id, action, target_type, target_id, before_data, after_data, created_at |

### 권장 제약 조건

- `transactions.amount > 0`
- 이체의 출금·입금 결제수단은 서로 다름
- `transaction_sources(source_type, external_key)` 고유 제약
- 반복 생성 키 `(recurring_rule_id, occurrence_date)` 고유 제약
- 그룹 멤버 `(group_id, member_id)` 고유 제약
- 낙관적 잠금을 위한 `version` 컬럼

## 5. 거래 집계 규칙

| 유형 | 월 수입 | 월 지출 | 자산 반영 |
|---|---:|---:|---|
| 수입 | 포함 | 제외 | 대상 결제수단 증가 |
| 지출 | 제외 | 포함 | 현금/계좌/체크카드 감소, 신용카드 사용액 증가 |
| 이체 | 제외 | 제외 | 출금 감소, 입금 증가 |
| 이체 수수료 | 제외 | 포함 | 출금 수단 추가 감소 |

거래 생성·수정·삭제와 결제수단 잔액 변경은 하나의 데이터베이스 트랜잭션에서 처리한다. 단, 잔액을 거래 원장으로 매번 계산할지 스냅샷으로 유지할지는 다음 중 하나로 고정한다.

- MVP 권장: 거래 원장을 기준으로 집계하고 결제수단에 보정 시작 잔액을 저장한다.
- 성능 확장: 월별 잔액 스냅샷을 만들되 원장에서 재생성 가능하게 한다.

## 6. API 초안

모든 경로는 `/api/v1`을 기준으로 한다.

### 인증

| Method | Endpoint | 설명 |
|---|---|---|
| POST | `/auth/signup` | 회원가입 |
| POST | `/auth/login` | 로그인 |
| POST | `/auth/refresh` | 토큰 재발급 |
| POST | `/auth/logout` | Refresh Token 폐기 |

### 거래

| Method | Endpoint | 설명 |
|---|---|---|
| POST | `/ledgers/{ledgerId}/transactions` | 수입/지출 등록 |
| POST | `/ledgers/{ledgerId}/transfers` | 이체 등록 |
| GET | `/ledgers/{ledgerId}/transactions` | 검색·필터·페이지 조회 |
| GET | `/transactions/{id}` | 상세 조회 |
| PATCH | `/transactions/{id}` | 수정 |
| DELETE | `/transactions/{id}` | 소프트 삭제 |
| GET | `/ledgers/{ledgerId}/calendar?month=YYYY-MM` | 날짜별 합계 |
| GET | `/ledgers/{ledgerId}/summary?month=YYYY-MM` | 월 요약 |

### 기준 정보

| Method | Endpoint | 설명 |
|---|---|---|
| GET/POST | `/ledgers/{ledgerId}/categories` | 카테고리 조회/등록 |
| PATCH/DELETE | `/categories/{id}` | 카테고리 수정/비활성화 |
| GET/POST | `/ledgers/{ledgerId}/payment-methods` | 결제수단 조회/등록 |
| PATCH/DELETE | `/payment-methods/{id}` | 결제수단 수정/숨김 |

### 예산·분석

| Method | Endpoint | 설명 |
|---|---|---|
| PUT | `/ledgers/{ledgerId}/budgets/{yearMonth}` | 월 예산 저장 |
| GET | `/ledgers/{ledgerId}/budgets/{yearMonth}/status` | 예산 소진율 |
| GET | `/ledgers/{ledgerId}/analytics/categories` | 카테고리 비중 |
| GET | `/ledgers/{ledgerId}/analytics/trend` | 월별 추이 |
| GET | `/ledgers/{ledgerId}/analytics/patterns` | 요일/시간대 패턴 |

### 자동화·확장

| Method | Endpoint | 설명 |
|---|---|---|
| CRUD | `/ledgers/{ledgerId}/recurring-rules` | 반복 규칙 관리 |
| POST | `/ledgers/{ledgerId}/imports` | 파일 가져오기 작업 생성 |
| GET | `/imports/{jobId}` | 작업 상태·미리보기 |
| POST | `/imports/{jobId}/commit` | 선택 행 확정 |
| POST | `/ledgers/{ledgerId}/inbox` | Android 수집 원본 등록 |
| CRUD | `/ledgers/{ledgerId}/merchant-rules` | 자동 분류 규칙 |
| POST | `/groups` | 공유 가계부 생성 |
| POST | `/groups/{groupId}/invitations` | 초대 생성 |
| CRUD | `/groups/{groupId}/settlements` | 정산 관리 |

목록 API는 커서 또는 페이지 기반 페이지네이션을 사용하며, 날짜 범위·유형·카테고리·결제수단·검색어·정렬을 쿼리 파라미터로 받는다.

## 7. Android 앱 구조

```text
app
core:model
core:network
core:database
core:designsystem
core:common
feature:auth
feature:home
feature:transaction
feature:calendar
feature:analytics
feature:budget
feature:settings
feature:importdata
feature:group
```

- 서버 응답은 Repository에서 Room 엔티티와 화면 모델로 변환한다.
- 사용자가 작성한 데이터는 먼저 로컬에 저장하고 `syncState`로 동기화 상태를 표시한다.
- WorkManager가 네트워크 복구 시 미전송 작업을 재시도한다.
- 서버의 `version` 값을 사용해 충돌을 감지한다.
- 알림 접근 서비스는 원문을 로컬에서 파싱하고 필요한 필드만 서버로 전송하도록 개인정보 최소화를 우선한다.

## 8. 오프라인 동기화

### 영수증 OCR과 지출 확정

- Android에서 촬영 또는 사진 선택 후 기기 내 한글·숫자 OCR을 실행한다. 가맹점, 결제 일시, 최종 결제금액, 결제수단 후보와 필드별 확인 필요 여부를 로컬 초안에 저장한다.
- 최종 결제금액 후보를 소계, 부가세, 받은 금액, 거스름돈과 구분한다. 모호한 필드는 사용자에게 확인을 요청한다. 현금영수증 발급 문구만으로 현금 결제를 확정하지 않는다.
- 확정 시 기존 지출 등록 API에 `source=RECEIPT`, 현금 지갑 ID, 클라이언트 UUID를 전달한다. 서버는 원장 접근 권한과 결제수단을 검증하고 기존 지출 집계 규칙으로 처리한다. 같은 UUID로 재시도해도 한 건만 저장한다.
- 저장 전 같은 원장의 금액·일시·정규화 가맹점·결제수단으로 중복 후보를 조회한다. 사용자가 기존 거래를 선택하면 해당 거래의 수집 출처에 영수증 추출 정보를 연결한다. 거래 금액과 잔액은 그대로 유지한다.
- 2차 출시에서는 사진 원본을 서버로 보내지 않는다. 기존 거래에는 사용자가 확인한 추출 정보만 연결하고 촬영 임시 파일은 검토 완료 또는 취소 시 정리한다.

각 로컬 변경은 UUID와 다음 상태 중 하나를 가진다.

```text
PENDING_CREATE → SYNCED
PENDING_UPDATE → SYNCED
PENDING_DELETE → 제거
FAILED → 사용자 재시도/수정
CONFLICT → 서버/로컬 버전 비교
```

생성 API는 클라이언트 UUID를 멱등 키로 받아 네트워크 재시도 중 중복 생성을 막는다.

## 9. 보안·개인정보

- Spring Security에서 매 요청마다 원장 멤버십과 역할을 검증한다.
- JWT에는 최소 식별자만 넣고 민감 정보는 포함하지 않는다.
- Refresh Token은 해시 형태로 저장하고 기기별 폐기를 지원한다.
- 업로드 파일의 확장자, MIME, 크기, 수식 셀을 검증한다.
- CSV/Excel 내보내기에서 수식 삽입 공격을 막기 위해 `=`, `+`, `-`, `@` 시작 텍스트를 이스케이프한다.
- Android 로그와 분석 도구에 메모, 가맹점 원문, 금액을 기본 전송하지 않는다.
- 앱 잠금은 생체 인증 또는 기기 자격 증명을 선택적으로 지원한다.

## 10. 테스트 전략

- 영수증 OCR에서는 현금·카드·혼합 결제, 흐린 사진, 소계·거스름돈 오인식, 필수 값 누락을 검증한다.
- 현금 지출 저장·수정·삭제 후 지갑 잔액과 월 지출이 일치하는지 확인한다. 재전송과 기존 거래 연결 시 지출이 중복 생성되지 않는지도 검증한다.

### Backend

- 이체/카드 결제/수정·삭제의 잔액 규칙 단위 테스트
- 권한과 원장 격리 통합 테스트
- Testcontainers를 이용한 PostgreSQL 저장소 테스트
- 파일 파서별 Golden File 테스트
- 중복 판정 경계값 테스트
- OpenAPI 계약 테스트

### Android

- ViewModel 상태 전이 테스트
- Room 마이그레이션 테스트
- Compose UI 핵심 흐름 테스트
- 오프라인 큐와 재시도 테스트
- 알림 문구 파서의 금융사별 Fixture 테스트

### 반드시 포함할 시나리오

1. 이체가 월 수입/지출에 포함되지 않는다.
2. 거래 수정·삭제 후 잔액과 예산이 정확히 복구된다.
3. 다른 사용자의 거래 ID로 접근할 수 없다.
4. 동일 멱등 키 재전송 시 거래가 한 건만 존재한다.
5. 파일과 알림에서 수집한 같은 거래가 병합 가능하다.

## 11. 관측성과 운영

- 구조화 로그와 요청 추적 ID
- 인증 실패, 가져오기 실패, 반복 작업 실패 메트릭
- 비즈니스 지표와 개인정보 로그 분리
- 데이터베이스 자동 백업과 복구 훈련
- Flyway 마이그레이션은 운영 배포 전에 별도 검증

## 12. 초기 프로젝트 생성 권장값

### Spring Initializr

- Project: Gradle Kotlin 또는 Gradle Groovy
- Language: Java
- Java: 21
- Dependencies: Spring Web, Validation, Security, Data JPA, PostgreSQL Driver, Flyway, Actuator

### Android Studio

- Empty Activity
- Kotlin
- Minimum SDK: Android 8.0(API 26) 이상을 우선 검토
- UI: Jetpack Compose
- Gradle: Version Catalog 사용

정확한 Spring Boot/Android Gradle Plugin 라이브러리 버전은 프로젝트 생성 시점의 공식 안정 버전을 확인해 고정한다.
