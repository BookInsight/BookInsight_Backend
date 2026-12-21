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
- 추천 순위와 확인된 근거로 대표 경쟁 도서를 선정하고 AI로 기획 수정 제안을 만든다.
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

1. `analyses/intake/AnalysisIntakeController.java`에서 `POST /api/v1/analyses`를 접수한다. `AnalysisInput`이 입력을 검증하고 `AnalysisIntakeService`가 큐 한도를 확인한 뒤 대기 작업과 토큰 해시를 저장한다. 대기·실행 중인 유효 작업이 한도에 도달하면 `503 Service Unavailable`을 반환한다.
2. API와 같은 Spring Boot 프로세스에서 `analyses/recommendation/RecommendationWorker.java`가 스케줄러로 대기 작업을 한 건씩 처리한다. `RecommendationQueryText`에서 임베딩에 넣을 텍스트를 만들고, `RecommendationCatalog`에서 유사도를 계산한다. `RecommendationJobStore`가 결과와 작업 상태를 함께 저장한다.
3. `GET /api/v1/analyses/{id}`는 토큰을 검증한 뒤 후보를 조회한다. 책 표지는 카탈로그 보강 때 저장한 URL을 사용한다.

기획안 모드는 `summary`만 필수다. 워커는 요약과 출판 목적을 벡터로 비교하고, 제목·요약의 핵심어를 도서명·주제·수집 키워드와 비교해 후보 순위를 조정한다. 가제와 도서명이 일치하거나 핵심어 두 개 이상이 일치하면서 그중 하나가 도서명에 있으면 최소 코사인 유사도 아래의 도서도 후보에 들어갈 수 있다. 응답의 `similarity`는 코사인 값이고, `recommendation_reason`은 도서명, 주제, 키워드 중 확인한 일치 항목 또는 임베딩 검색 근거를 담는다. 후보 목록 화면은 별도 `description` 값으로 책소개를 표시한다. 원고 모드는 기존 기본 정보와 원고 요약을 받아 코사인 유사도로 정렬한다.

후보의 ISBN과 작업 토큰을 `GET /api/v1/analyses/{id}/books/{isbn}/detail-link`에 보내면 카카오에서 같은 ISBN의 상세 페이지를 찾는다. 상세 페이지 주소를 확보하면 `url`을 반환하고, 조회 결과에 주소가 없으면 HTTP 204를 반환한다. 최근 조회 결과는 카탈로그에서 재사용한다.

`PUT /api/v1/analyses/{id}/selection/`에 `selected_isbns` 배열과 작업 토큰을 보내면 출간 검토 보고서를 접수한다. 같은 선택은 재요청할 수 있으며, 선택을 바꾸려면 새 작업에서 비교 도서를 고른다. 기존 상태 조회 API에서 `completed`의 `report.data`로 직접 비교 도서, 대출 수요, 기획 수정 제안, 정가 분포를 받는다.

시장 분석 워커는 선택 ISBN 중 대출·책소개가 부족한 도서를 `DATA4LIBRARY_API_KEY`, 정가·책소개가 부족한 도서를 `KAKAO_REST_API_KEY`로 보강한다. 목차가 비어 있으면 국립중앙도서관 ISBN 서지를 조회하고 ISBN이 정확히 일치하는 응답에서 목차를 저장한다. ISBN 서지에는 `NLK_ISBN_API_KEY`를 사용하며 비어 있으면 `NLK_API_KEY`를 사용한다. 인용한 텍스트가 저장된 출처의 텍스트와 일치하면 보고서에 출처와 수집 시각을 담는다.

보고서는 선택 도서의 출처별 책소개와 목차를 기획안 제목·요약·독자층·목적·예상 목차·차별점과 문장 단위로 대조한다. AI나 업무처럼 범위가 넓은 단어만 겹치는 경우에는 주제 일치 근거로 표시하지 않는다. 같은 문맥에서 구체적인 표현이 함께 확인된 경우 기획안 문구와 도서 원문을 나란히 보여준다. 독자층·목적·차별점의 전체 문구 일치는 별도로 확인한다.

`GMS_API_KEY`가 있으면 GPT-6 Luna(`gpt-6-luna`)가 Responses API의 `model`과 `input`으로 기획 수정 제안을 생성한다. `input`에 JSON 응답 지시와 기획안 요약·비교 도서 발췌를 담는다. 근거 ISBN과 원문 인용이 일치하는 제안만 저장한다. 로컬에서 보고서 LLM을 끄려면 `GMS_MARKET_REPORT_MODEL`을 빈 값으로 지정한다. 수요 지표와 정가 통계는 데이터로 계산한다. 외부 자료를 확보하지 못한 경우 저장된 자료와 관측 범위를 사용한다.

## 대출 비교군

Flyway V7의 `book_market_topic` 뷰는 도서명과 국립중앙도서관 수집 검색어를 근거로 ISBN을 SQL·데이터 분석, 생성형 AI 활용에 연결한다. 한 도서가 두 분야에 속할 수 있다. 선택 도서 전체에 공통인 분야에서 출간연도가 선택 도서 중 하나와 ±1년인 도서의 대출을 조회한다. 비교군에서 선택 ISBN을 제외한다.

한국 시간 기준 최근 완료된 세 종료월을 최신순으로 평가한다. 같은 12개월 전체가 관측된 선택 도서 3권과 비교군 5권 이상을 확보한 가장 최근 기간으로 권당 대출 중앙값을 비교한다. 이전 기간을 사용한 경우 보고서에서 적용한 기간과 이유를 보여준다. 세 기간 모두 표본이 부족하거나 공통 분야가 없으면 직전 완료 월까지의 대출 현황을 보여주고 수요 판단을 보류한다.

같은 탭에서 새로고침하면 접수 정보로 분석 상태를 다시 조회한다. 탭 세션에는 분석 ID, 조회용 토큰, 만료 시각, 제목만 보관한다. 분석에 사용한 요약과 원고 본문은 브라우저 세션에 저장하지 않는다.

## 카탈로그 정기 보강

정기 배치는 위 두 분야의 도서를 분야·출간연도별로 나누어 대출을 수집하고, 목차가 비어 있는 ISBN의 ISBN 서지를 확인한다. MySQL에 배치 실행권과 ISBN·출처별 마지막 결과 및 다음 조회 가능 시각을 저장한다. 정상 대출 관측과 대출 자료 없음은 7일, 목차 미제공은 30일 후 다시 조회할 수 있다. 일시적인 조회 오류는 1시간 이후 다음 배치에서 다시 시도할 수 있다. 실행 시간에는 설정한 권수 한도가 적용된다.

| 환경 변수 | 기본값 | 동작 |
| --- | --- | --- |
| `BOOKSCOPE_CATALOG_MAINTENANCE_ENABLED` | `false` | API 프로세스에서 정기 배치 실행 |
| `BOOKSCOPE_CATALOG_MAINTENANCE_CRON` | `0 15 2 * * *` | 한국 시간 매일 02시 15분 |
| `BOOKSCOPE_CATALOG_LOAN_REFRESH_LIMIT` | `20` | 회차별 도서관정보나루 조회 대상 상한 |
| `BOOKSCOPE_CATALOG_TOC_REFRESH_LIMIT` | `20` | 회차별 국립중앙도서관 ISBN 서지 조회 대상 상한 |
| `BOOKSCOPE_CATALOG_AUTO_EMBED_ENABLED` | `false` | 보강 후 GMS 도서 임베딩 갱신 |
| `BOOKSCOPE_CATALOG_EMBED_REFRESH_LIMIT` | `20` | 회차별 임베딩 갱신 대상 상한 |

대출과 목차 상한에 `0`을 설정하면 해당 수집을 건너뛴다. 임베딩을 활성화하면 기존 수동 `catalog-embed` 명령과 같은 갱신 로직을 사용한다. 도서명·주제·책소개로 구성한 검색 텍스트의 해시가 바뀌었거나 벡터가 비어 있는 ISBN을 갱신한다. 목차는 비교 보고서의 원문 근거로 사용한다. GMS 키를 소비하는 자동 임베딩 옵션은 개발자가 호출 예산을 정한 뒤 활성화한다.

현재 DB에서 처리 후보를 확인하고 싶으면 빌드한 JAR을 다음과 같이 실행한다. `--catalog.dry-run=true`에서는 외부 API를 호출하지 않는다. 이 옵션을 빼면 설정한 키와 권수 한도로 한 차례 실행한다.

```powershell
java -jar target/book-insight-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=catalog-maintenance --catalog.dry-run=true
```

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

MyBatis SQL은 `src/main/resources/mapper`의 `analyses`, `catalog`에 있다. Flyway 마이그레이션은 `src/main/resources/db/migration`에 있다. 로컬에서는 작업 디렉터리를 상위 프로젝트 루트 또는 이 백엔드 디렉터리로 지정하면 Spring Boot가 루트 `.env`를 읽는다. 운영체제나 STS 실행 구성에서 지정한 환경변수가 우선한다.
