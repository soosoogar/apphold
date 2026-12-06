# 모아가계부

Spring Boot 백엔드와 Android 네이티브 앱으로 만드는 개인·공유 가계부 프로젝트입니다.

## 문서

- [서비스 기획서](docs/PRODUCT_SPEC.md)
- [기술 설계서](docs/TECHNICAL_DESIGN.md)
- [개발 로드맵](docs/ROADMAP.md)

> 프로젝트명 `모아가계부`는 임시 이름이며 개발 전 변경할 수 있습니다.

## 완료한 작업

- Spring Boot REST API, PostgreSQL 연결 및 Flyway 마이그레이션.
- Android 회원가입·로그인과 사용자별 개인 원장, 기본 카테고리.
- 앱의 카테고리·결제수단·수입 및 지출 등록, 홈의 월 요약과 최근 거래 조회. 백엔드는 기준정보 숨김과 거래 소프트 삭제도 지원합니다.
- 영수증 촬영과 사진 선택, 기기 내 한글 OCR, 가맹점·결제 일시·금액·결제수단 검토 및 수정.
- 현금 영수증 저장과 현금 지갑 잔액 차감. 동일한 저장 요청을 재전송해도 지출은 한 번만 반영됩니다.
- 기존 카드 거래의 중복 후보 확인, 영수증 연결 또는 별도 지출 저장. 기존 거래에 연결하면 월 지출 합계가 유지됩니다.
- 앱의 결제수단별 잔액·신용카드 사용액 목록, 거래 상세의 연결된 영수증 조회.
- 카테고리와 결제수단 이름 편집, 체크카드 연결 계좌 설정·변경. 체크카드 지출은 연결 계좌에서 차감되며, 과거 거래는 수정·삭제를 위해 결제 당시의 차감 계좌를 유지합니다.
- 이전·다음 달 캘린더, 날짜별 수입·지출 합계와 선택일 거래 내역. 한국 시간 기준으로 날짜를 구분하며 이체 원금은 합계에서 제외하고 수수료는 지출로 반영합니다.
- 가맹점·메모 검색, 기간·유형·카테고리·결제수단 복합 필터, 날짜·금액 정렬과 페이지 단위 조회.
- 월 전체·카테고리별 예산 설정과 수정, 사용액·소진율·경고 기준 표시. 예산 사용액에서 이체 원금과 수수료를 제외합니다.
- 카테고리별 지출 비중, 전월 대비, 6·12개월 지출 추이와 요일·시간대 평균. 월 지출 통계에는 이체 수수료를 포함합니다.
- 주간·월간·연간 또는 일 간격 반복 거래 등록, 종료일·일시정지·재개, 서버 자동 등록과 앱 내 확인 후 등록. 같은 규칙의 같은 회차는 한 건만 기록합니다.
- 반복 규칙 편집·삭제. 기존에 생성된 거래는 보존하며, 첫 회차가 등록된 규칙은 다음 실행일과 최초 시작일을 유지합니다.
- 월 예산의 경고 기준 도달·초과 알림과 반복 거래 하루 전 알림. 서버가 이벤트를 중복 없이 저장하고, Firebase 설정이 있으면 FCM으로 전송하도록 연결했습니다.
- 앱의 수입·지출 수정과 이체 등록·수정. 수정 시 기존 거래의 잔액 반영을 되돌리고 새 값을 적용합니다.
- 이체 원금은 월 수입·지출에서 제외하고 수수료만 지출에 포함합니다. 현금·계좌에서 현금·계좌로 이체하거나 신용카드 사용액을 상환할 수 있습니다.

### PostgreSQL 연동 검증

2026-12-06에 Android 에뮬레이터를 PostgreSQL 16.15에 연결된 Spring Boot 서버에 붙여 확인했습니다. 앱에서 현금 영수증 5,500원을 저장해 테스트 지갑이 20,000원에서 14,500원으로 줄었고, 7,100원 카드 영수증을 기존 카드 거래에 연결했습니다. PostgreSQL과 백엔드를 모두 재시작한 뒤 앱에서 재로그인해 거래 2건과 월 지출 12,600원을 확인했습니다. 현금 잔액 14,500원은 API와 DB에서, 영수증 2건과 기존 카드 거래 연결은 DB에서 확인했습니다.

조회 검증에서는 캘린더에서 12월 6일 거래 4건과 7일 거래 1건을 각각 확인했습니다. 가맹점·메모 검색으로 조회한 3건에 기간·유형·카테고리·결제수단 필터를 적용해 1건으로 좁힐 수 있었습니다.

## 해야 할 작업

- 다양한 실제 영수증 사진에 대한 OCR 검증, 카드 알림·파일 가져오기 연동.
- 오프라인 동기화, 공유 가계부·정산·백업. 세부 순서는 개발 로드맵을 참고하세요.

## 로컬 실행

필요 도구는 JDK 21, Maven 3.9+, Android Studio(JDK 17 포함), Docker Desktop입니다.

```powershell
docker compose up -d
cd backend
mvn spring-boot:run
```

Android Studio에서 저장소 루트를 연 뒤 `android` 실행 구성을 선택합니다. 에뮬레이터는 기본값인 `http://10.0.2.2:8080`으로 API에 연결됩니다. 실제 기기에서는 [android/build.gradle.kts](android/build.gradle.kts)의 `API_BASE_URL`을 개발 PC의 LAN 주소로 바꿔야 합니다.

다른 포트에서 백엔드를 실행하면 저장소 루트에서 `.\gradlew.bat -PmoneybookApiPort=18081 :android:assembleDebug`처럼 포트를 지정해 APK를 빌드할 수 있습니다.

백엔드 테스트는 다음 명령으로 실행합니다.

```powershell
cd backend
mvn test
```

개발용 HTTP 접속 허용(`usesCleartextTraffic`)은 로컬 연결을 위한 설정입니다. 운영 빌드에서는 HTTPS 주소를 사용하고 이 옵션을 제거하세요.

### 푸시 알림 설정

- Firebase에 Android 패키지 `com.example.moneybook`을 등록하고 FCM API를 활성화합니다. Android 빌드에 Firebase 앱 설정의 값으로 `-PFCM_APP_ID`, `-PFCM_API_KEY`, `-PFCM_PROJECT_ID`, `-PFCM_SENDER_ID`를 전달합니다.
- 서버는 `--app.fcm.project-id=<프로젝트 ID>`와 Google Application Default Credentials를 사용합니다. 로컬 서버는 자격 증명 파일 경로를 `GOOGLE_APPLICATION_CREDENTIALS`로 지정할 수 있습니다. 자격 증명 파일은 저장소에 추가하지 않습니다.
- 앱의 **예산·통계 → 알림 허용**에서 수신을 허용합니다. Firebase 값 없이 빌드한 디버그 앱은 앱이 화면에 있을 때 로컬 백엔드에서 알림 이벤트를 조회합니다.

PostgreSQL 연결 에뮬레이터에서 디버그 경로로 예산 경고와 반복 거래 예정 알림이 Android 알림창에 표시되는지 확인했습니다. 반복 규칙 편집·삭제 후에도 기존에 생성된 900원 거래는 유지됐습니다.

#### 실제 FCM 백그라운드 검증

테스트용 Firebase 프로젝트와 PostgreSQL 16.15에 연결한 Android 에뮬레이터에서 FCM HTTP v1 전송과 백그라운드 수신을 확인했습니다. 홈 버튼으로 앱을 백그라운드에 보낸 뒤 테스트 원장에서 아래 두 알림을 발생시켰습니다.

- 예산 경고: 월 예산 10,000원 중 8,500원을 사용해 경고 기준 80%를 넘겼습니다.
- 반복 거래 예정: 한국 시간 기준 다음 날 실행될 반복 규칙을 등록했습니다.

앱을 다시 열기 전에 Android 알림창에서 두 알림을 확인했고, PostgreSQL의 `push_deliveries`에서도 두 유형의 FCM 전송 성공 기록을 대조했습니다.

재현 절차

1. Firebase 콘솔에서 `com.example.moneybook` Android 앱을 등록하고 Cloud Messaging API를 활성화합니다. 앱 설정의 `google-services.json`을 로컬에 내려받습니다. `mobilesdk_app_id`, `current_key`, `project_id`, `project_number`가 각각 `FCM_APP_ID`, `FCM_API_KEY`, `FCM_PROJECT_ID`, `FCM_SENDER_ID`에 해당합니다. 현재 빌드는 이 Gradle 속성으로 설정을 읽습니다.
2. 같은 프로젝트에서 FCM 전송 권한이 있는 서버 ADC를 설정합니다. 서비스 계정 파일을 사용하는 경우 `GOOGLE_APPLICATION_CREDENTIALS`에 로컬 파일 경로를 지정하고, 프로젝트 ID를 서버에 전달합니다. 계정 키와 기기 등록 토큰은 저장소나 채팅에 남기지 않습니다.
3. Firebase 설정을 포함해 APK를 빌드하고, PostgreSQL 백엔드에 로그인해 알림을 허용합니다. 서버의 `push_devices`에서 해당 원장의 기기 등록 여부를 확인합니다. 기존 이벤트를 재발송하지 않으므로 기기 등록 이후 새 테스트 이벤트를 만듭니다.
4. 홈 버튼으로 앱을 백그라운드로 보냅니다. 테스트 원장에서 예산 경고 기준을 넘기고 한국 시간 기준 내일 실행될 반복 규칙을 만듭니다. 앱을 다시 열기 전에 알림창에 두 알림이 나타나는지 확인하고, PostgreSQL의 `planning_alerts`, `push_deliveries`와 대조합니다.

[Firebase Android 시작 가이드](https://firebase.google.com/docs/cloud-messaging/android/get-started) · [FCM HTTP v1 서버 인증](https://firebase.google.com/docs/cloud-messaging/send/v1-api)
