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
- 지정한 Android 앱의 카드 승인 알림과 카드 명세서 CSV를 건별로 검토하고, 기존 카드 거래에 연결하거나 새 지출로 저장합니다. 거래 상세에서 연결 자료의 출처를 확인할 수 있습니다.
- 영수증 OCR에서 사진 방향과 대비를 보정해 다시 읽고, 날짜에 요일·초가 포함된 표기와 별도 열에 인쇄된 합계 금액을 처리합니다.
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

### 실물 영수증 OCR 및 카드 가져오기 검증

- 공개된 한글 실물 영수증 사진을 에뮬레이터의 사진 선택으로 열어 기기 내 OCR을 실행했습니다. 영업 안내 문구를 가맹점 후보에서 제외한 뒤에는 상호 줄(`상호:동 대 문마트`)이 검토 화면에 들어왔습니다. 결제 일시와 금액은 빈칸으로 남아 수동 입력이 필요했습니다. [검증 사진과 저작자 Woodarelaisku](https://commons.wikimedia.org/wiki/File:SK_Korea_tour_%E9%A6%96%E7%88%BE_supermarket_official_receipt_computer_print_out_in_Korean_language_only_July-2013.JPG) · [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/)
- PostgreSQL 16.15에 연결한 에뮬레이터에서 테스트 CSV의 정상 행 1건(5,500원)을 저장했고, 금액이 0인 행 1건은 건너뛰었습니다. Android에서 만든 테스트 승인 알림도 가맹점과 금액 7,100원을 읽어 저장했습니다. 재로그인한 앱에서 두 지출의 합계 12,600원을 확인했고, 거래 상세 API에서 출처 `CSV_IMPORT`, `CARD_ALERT`를 각각 확인했습니다.
- 2026-12-07에 KB국민카드와 신한카드의 공개 승인 문구 구조를 Android 테스트 알림으로 재현했습니다. 에뮬레이터에서 거래 일시, 가맹점과 승인 금액(5,500원과 7,100원)을 자동으로 입력했고 누적 금액은 제외했습니다. 앱에서 검토·저장한 뒤 PostgreSQL 백엔드의 거래 상세에서 `CARD_ALERT` 출처를 확인했습니다. [KB국민카드 문구 예시](https://spenti.app/kr/blog/bank-notifications-to-expenses/) · [신한카드 문구 예시](https://blog.gglab.app/tag/%ED%95%A8%EA%BB%98%EC%93%B0%EB%8A%94%EA%B0%80%EA%B3%84%EB%B6%80)
- 같은 날 첨부된 첫 실물 영수증 사진에서 인쇄 일시(12월 3일 19:01)와 총주문금액(15,500원)이 자동으로 입력됐습니다. 가맹점은 검토 화면에서 테스트 이름으로 수정했고, 저장 후 PostgreSQL 백엔드의 거래 상세에서 같은 일시·금액과 `RECEIPT` 출처를 확인했습니다. 세 번째 사진에서는 일시(12월 4일 12:00)가 자동 입력됐고 금액은 수동 확인이 필요했습니다.

### 카드 거래 가져오기

- 홈의 **카드 거래 가져오기**에서 CSV를 선택합니다. 헤더는 `거래일시,가맹점,금액` 또는 `date,merchant,amount`를 사용할 수 있습니다. 예시 행은 `2026-12-07 10:30,테스트 가맹점,"5,500"`입니다. UTF-8·MS949, 파일당 1MB·500행까지 지원합니다.
- 카드 알림은 카드 앱 패키지 이름을 지정하고 Android 설정에서 모아가계부의 알림 접근을 허용합니다. 별도 가맹점 줄이 있는 문구와 KB국민·신한 공개 예시의 한 줄 승인 형식(승인 금액, 일시불 또는 할부, 월/일 시각, 가맹점, 누적액)을 읽습니다. 날짜가 없는 가맹점 표기형 알림은 알림 수신 시각을 사용합니다. 가져온 건을 열어 결제수단과 카테고리를 선택하고 중복 후보를 확인한 뒤 저장합니다. [신한 공개 문구 예시](https://blog.gglab.app/tag/%ED%95%A8%EA%BB%98%EC%93%B0%EB%8A%94%EA%B0%80%EA%B3%84%EB%B6%80)

### KB Pay·신한 SOL페이 실제 승인 푸시 검증

2026-12-07 기준 PostgreSQL에 연결된 백엔드에서 기존 형식 재현 테스트 거래(5,500원, 7,100원)의 `CARD_ALERT` 출처를 다시 확인했습니다. 현재 Android API 36 에뮬레이터에서는 Play 스토어가 KB Pay를 기기 비호환으로 표시했고, 신한 SOL페이는 캐시 정리 후에도 공간 부족으로 설치가 중단됐습니다. 실제 카드사 푸시 수신과 저장은 검증 대기 상태입니다.

1. Google Play에서 [KB Pay](https://play.google.com/store/apps/details?id=com.kbcard.cxh.appcard)와 [신한 SOL페이](https://play.google.com/store/apps/details?id=com.shcard.smartpay)를 설치할 수 있는 Android 기기를 준비합니다. 카드 명의자가 해당 앱에서 로그인과 본인 인증을 완료하고, 카드사용알림 수신 채널을 앱 푸시로 선택합니다. Android 앱 알림도 허용합니다. [KB국민카드 안내](https://mkbpay.kbcard.com/SVC/DVIEW/MSBMCXHIASVC0026?guide=a) · [신한카드 안내](https://www.shinhancard.com/pconts/html/benefit/event/1232173_2239.html)
2. 카드 앱과 모아가계부를 같은 기기에서 실행합니다. PostgreSQL에 연결된 백엔드에 로그인하고 **카드 거래 가져오기**에서 알림 접근 권한을 허용합니다. 수집 앱은 한 번에 하나씩 지정합니다. KB Pay는 `com.kbcard.cxh.appcard`, 신한 SOL페이는 `com.shcard.smartpay`입니다. [앱 패키지 목록](https://developer.kcp.co.kr/code/app)
3. 카드 명의자의 다음 정상 결제 후 Android에서 실제 발신 앱을 확인합니다. 모아가계부의 검토 화면에서 승인 일시·가맹점·금액을 대조하고, 결제수단·카테고리를 선택해 기존 거래 연결 또는 새 지출 저장을 완료합니다. 거래 상세에서 일시·금액과 `CARD_ALERT` 출처를 확인합니다. 검증 화면을 공유할 때는 카드번호와 이름을 가립니다.

## 해야 할 작업

- 다양한 영수증에서 OCR 정확도 검증과 개선, 카드사 앱에서 직접 발송한 푸시 수신 검증과 추가 형식 지원.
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
