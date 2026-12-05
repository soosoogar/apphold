# 모아가계부

Spring Boot 백엔드와 Android 네이티브 앱으로 만드는 개인·공유 가계부 프로젝트입니다.

## 문서

- [서비스 기획서](docs/PRODUCT_SPEC.md)
- [기술 설계서](docs/TECHNICAL_DESIGN.md)
- [개발 로드맵](docs/ROADMAP.md)

## 권장 구현 순서

1. 거래·카테고리·결제수단 CRUD
2. 일별·월별·캘린더 조회
3. 예산·통계·반복 거래
4. CSV/XLSX 가져오기와 중복 병합
5. Android 알림/SMS 수집
6. 공유 가계부·정산·백업

> 프로젝트명 `모아가계부`는 임시 이름이며 개발 전 변경할 수 있습니다.

## 구현된 첫 스프린트

- Spring Boot 3 / Java 21 REST API (`backend`)
- JWT 회원가입·로그인과 사용자별 개인 원장 격리
- 기본 카테고리 Seed, 카테고리·결제수단 등록/조회/숨김
- 수입·지출 등록/조회/삭제, 결제수단 잔액 및 월 요약 반영
- Jetpack Compose Android 앱 (`android`)
- 앱의 로그인·회원가입, 홈 요약, 카테고리·결제수단·수입/지출 등록

## 로컬 실행

필요 도구는 JDK 21, Maven 3.9+, Android Studio(JDK 17 포함), Docker Desktop입니다.

```powershell
docker compose up -d
cd backend
mvn spring-boot:run
```

Android Studio에서 저장소 루트를 연 뒤 `android` 실행 구성을 선택합니다. 에뮬레이터는 기본값인 `http://10.0.2.2:8080`으로 API에 연결됩니다. 실제 기기에서는 [android/build.gradle.kts](android/build.gradle.kts)의 `API_BASE_URL`을 개발 PC의 LAN 주소로 바꿔야 합니다.

백엔드 테스트는 다음 명령으로 실행합니다.

```powershell
cd backend
mvn test
```

개발용 HTTP 접속 허용(`usesCleartextTraffic`)은 로컬 연결을 위한 설정입니다. 운영 빌드에서는 HTTPS 주소를 사용하고 이 옵션을 제거하세요.
