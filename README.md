# BookInsight_Backend

스노우북(BookInsight)은 예비 작가가 공공 도서 데이터와 AI를 활용해 출간기획서의 시장 경쟁력을 검토하고 차별화 방향을 찾도록 돕는 서비스다. 백엔드는 출간기획서 분석 요청을 처리하고, React 프론트엔드에 결과를 JSON으로 제공한다.

## 기술 스택

| 기술 | 용도 |
| --- | --- |
| Java 21 · Maven | 백엔드 로직 구현과 빌드 |
| Spring Boot | 서버 구성 및 Spring MVC 기반 REST API 제공 |
| MyBatis | SQL 매핑 및 데이터 조회·저장 |
| MySQL | 도서 데이터와 분석 작업 상태 저장 |

## 서비스 목표

- 출간기획서를 받아 유사 도서를 추천하고 추천 근거를 제공한다.
- 유사 도서의 기간별 출간 종수, 도서관 대출 지표, 정가를 집계하고 집계 대상과 출처를 제공한다.
- AI로 대표 경쟁 도서를 선정하고 기존 도서의 콘텐츠와 출간기획서를 비교한다.
- 분석 작업을 백그라운드에서 수행하고, 작업 상태와 결과를 조회할 수 있도록 한다. 확보한 결과를 바탕으로 기획 개선 보고서를 생성한다.

## 백엔드 구현 원칙

기능별 패키지 안에서 요청이 컨트롤러에서 서비스와 MyBatis 매퍼로 이어지는 흐름을 유지한다. REST API는 응답 DTO를 반환하고, 화면 렌더링은 React가 담당한다.

| 구성 | 책임 |
| --- | --- |
| `Controller` | URL, 요청 매핑, 요청 DTO 검증, HTTP 상태 코드와 응답 DTO를 담당한다. |
| `Service` | 서비스 규칙, 작업 실행 순서, 트랜잭션 범위, 외부 API 호출 조율을 담당한다. 워커도 같은 서비스를 호출한다. |
| `Mapper` | MyBatis로 조회와 저장을 수행한다. 도서 통계 SQL과 작업 상태 갱신을 맡는다. |
| 모델과 DTO | 모델은 서비스에서 다루는 데이터를 표현한다. DTO는 JSON 요청·응답에 필요한 필드를 명시한다. |

새 코드는 처음 읽는 주니어 개발자가 각 클래스의 역할과 데이터 흐름을 따라갈 수 있도록 이름을 붙인다. 기존 구조를 재사용하고, 구현체가 하나뿐인 기능에는 필요할 때 인터페이스나 추가 계층을 도입한다. 외부 API 호출과 집계 규칙의 주석에는 코드만으로 파악하기 어려운 결정의 이유를 남긴다.

## 코드 읽는 순서

1. `analyses/intake/AnalysisIntakeController.java`에서 `POST /api/v1/analyses`를 접수한다. `AnalysisInput`이 입력을 검증하고 `AnalysisIntakeService`가 대기 작업과 토큰 해시를 저장한다.
2. `analyses/recommendation/RecommendationWorker.java`가 대기 작업을 가져간다. `RecommendationQueryText`에서 임베딩에 넣을 텍스트를 만들고, `RecommendationCatalog`에서 유사도를 계산한다. `RecommendationJobStore`가 결과와 작업 상태를 함께 저장한다.
3. `GET /api/v1/analyses/{id}`는 토큰을 검증한 뒤 후보를 조회한다. 책 표지는 카탈로그 보강 때 저장한 URL을 사용한다.

Java 패키지는 `src/main/java/com/bookinsight` 아래에 있다.

```text
analyses/
  intake/          요청 검증, 접수, 상태 및 후보 조회
  recommendation/  작업 실행권, 검색어 구성, 유사도 계산, 결과 저장
catalog/
  ingestion/       국립중앙도서관 데이터 수집과 적재
  enrichment/      정보나루 관측값·표지 URL 보강, 정가 적재
  embedding/       도서 임베딩 생성과 공용 GMS 클라이언트
  model/           ISBN 검사와 카탈로그 스냅샷 형식
  persistence/     도서, 관측값, 임베딩 SQL 매퍼 인터페이스
support/           토큰과 임베딩 변경 감지에 사용하는 SHA-256 계산
```

MyBatis SQL은 `src/main/resources/mapper`의 `analyses`, `catalog`에 있다. Flyway 마이그레이션은 `src/main/resources/db/migration`에 있다. MySQL 접속 정보와 외부 API 키는 환경 변수로 관리한다.

## 카탈로그에 표지 저장하기

카탈로그를 적재한 뒤 MySQL 설정과 `DATA4LIBRARY_API_KEY`를 환경 변수에 지정하고, 백엔드 저장소 루트에서 기존 보강 명령을 실행한다.

```sh
mvn package
java -jar target/book-insight-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=catalog-enrich --catalog.limit=1500
```

책소개, 대출 지표, 표지 URL을 저장하고 표지 조회 기록이 없는 기존 도서도 보강한다. 추천 API는 DB에 저장된 표지 URL을 반환한다.
