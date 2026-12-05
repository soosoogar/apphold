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

### PostgreSQL 연동 검증

2026-12-06에 Android 에뮬레이터를 PostgreSQL 16.15에 연결된 Spring Boot 서버에 붙여 확인했습니다. 앱에서 현금 영수증 5,500원을 저장해 테스트 지갑이 20,000원에서 14,500원으로 줄었고, 7,100원 카드 영수증을 기존 카드 거래에 연결했습니다. PostgreSQL과 백엔드를 모두 재시작한 뒤 앱에서 재로그인해 거래 2건과 월 지출 12,600원을 확인했습니다. 현금 잔액 14,500원은 API와 DB에서, 영수증 2건과 기존 카드 거래 연결은 DB에서 확인했습니다.

## 해야 할 작업

- 앱에서 결제수단별 실제 잔액과 거래에 연결된 영수증을 다시 볼 수 있는 상세 화면.
- 거래 수정, 이체와 수수료 처리, 카테고리·결제수단 편집 화면.
- 일별·캘린더 조회, 검색·필터, 예산·통계·반복 거래.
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
