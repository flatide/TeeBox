# TeeBoxClient 사용 매뉴얼 (한국어)

`client/com/flatide/teebox/client/TeeBoxClient.java` 는 다른 프로그램에 **임베드**해서 ProperTee TeeBox 서버를 호출하기 위한 클라이언트입니다. 이 문서는 이 클라이언트를 가져다 쓰는 개발자를 위한 가이드입니다.

> 서버(`/api/*`) 전체 스펙은 `docs/API-EXAMPLES.md`, `swagger.yaml` 을, 운영은 `docs/OPERATIONS-GUIDE.ko.md` 를 참고하세요. 이 문서는 **클라이언트 라이브러리** 관점만 다룹니다.

---

## 1. 특징

- **단일 파일 · 무의존성(zero-dependency)**: `TeeBoxClient.java` 하나만 복사하면 됩니다. JDK 외 라이브러리(Gson/Jackson 등) 불필요 — `HttpURLConnection` + 내장 미니 JSON 코덱만 사용합니다. 호스트 프로젝트의 JSON 라이브러리와 충돌하지 않습니다.
- **Java 7 호환**: 람다/스트림/`java.time` 미사용. 레거시 서버에 임베드 가능합니다. 소스는 `--release 8` 게이트로 검증하고, 배포 jar 는 JDK 8 toolchain 으로 **Java 7 bytecode(major 51)** 컴파일됩니다 → Java 7 JVM 에서 로드 가능.
- **범위**: 스크립트 등록/수정, 실행, 추적. 폐쇄망(trusted internal network) 전제라 **기본 인증 없음**.

---

## 2. 도입 방법

두 가지 중 편한 방식을 고르세요.

### 방법 A — 소스 임베드

1. `client/com/flatide/teebox/client/TeeBoxClient.java` 를 호스트 프로젝트로 복사합니다. **패키지 경로(`com/flatide/teebox/client/`)를 유지**하세요.
2. 별도 빌드 설정·의존성 추가가 필요 없습니다. 그대로 컴파일됩니다.
3. import 후 사용:

```java
import com.flatide.teebox.client.TeeBoxClient;
```

> Java 7 호스트도 **방법 B(jar)** 를 그대로 쓸 수 있습니다(jar 가 bytecode 51). 방법 A 는 빌드 환경에 JDK 8 을 두기 어렵거나, 호스트의 컴파일러로 직접 통제하고 싶을 때 선택하면 됩니다.

### 방법 B — 미리 빌드된 jar 사용 (소스 임베드가 부담스러울 때)

TeeBox 저장소에서 jar 를 빌드합니다.

```bash
./gradlew clientJar          # → build/libs/teebox-client-<버전>.jar  (예: teebox-client-1.51.2.jar)
./gradlew clientSourcesJar   # (선택) IDE 소스 첨부용 sources jar
```

- 생성된 jar 는 **무의존성**(JDK만 사용)이라 호스트의 JSON 라이브러리와 충돌하지 않습니다.
- 바이트코드는 **Java 7(major 51)** 이라 **Java 7 이상 호스트**에서 그대로 로드됩니다.

> **빌드 환경 참고**: 최신 JDK(17+)는 bytecode 7 을 생성할 수 없으므로, `clientJar` 는 **JDK 8 toolchain** 으로 `-source/-target 7` 컴파일합니다. 빌드 머신에 JDK 8 이 detect 되어야 합니다 — Gradle 이 설치된 JDK 8 을 자동 인식하며, 인식이 안 되면 `org.gradle.java.installations.paths` 로 경로를 지정하면 됩니다(예: `~/.gradle/gradle.properties`). JDK 8 이 없는 일반 빌드(`./gradlew build`)는 영향받지 않습니다.

호스트 빌드에 jar 를 추가하는 예:

```groovy
// Gradle
dependencies {
    implementation files('libs/teebox-client-1.51.2.jar')
}
```

```xml
<!-- Maven (로컬 설치 후) -->
<dependency>
  <groupId>com.flatide</groupId>
  <artifactId>teebox-client</artifactId>
  <version>1.51.2</version>
</dependency>
```

어느 방식이든 사용 코드는 동일합니다:

```java
import com.flatide.teebox.client.TeeBoxClient;
```

---

## 3. 빠른 시작

```java
import com.flatide.teebox.client.TeeBoxClient;
import java.util.LinkedHashMap;
import java.util.Map;

TeeBoxClient teebox = new TeeBoxClient("http://teebox-host:18080");

// 1) 스크립트 등록 + 활성화 (버전 생략 → 서버가 "1", "2" ... 자동 증가)
teebox.registerScript("calc_sum", "return {\"sum\": a + b}\n", true);

// 2) 입력값(props)과 함께 실행하고 끝날 때까지 대기 (짧은 스크립트에 적합)
Map<String, Object> props = new LinkedHashMap<String, Object>();
props.put("a", 40);
props.put("b", 2);
Map<String, Object> result = teebox.runAndWait("calc_sum", null, props, 30000L);

Map<?, ?> data = (Map<?, ?>) result.get("resultData");
Object sum = data.get("sum");   // 42.0  (숫자는 Double 로 파싱됨에 유의)
```

---

## 4. 클라이언트 생성 & 설정

### 생성자

```java
TeeBoxClient teebox = new TeeBoxClient("http://teebox-host:18080");
```

- `baseUrl` 은 필수입니다(`null`/빈 문자열이면 `IllegalArgumentException`). 끝의 `/` 는 자동으로 제거됩니다.

### 타임아웃 (체이닝 가능)

| 메서드 | 기본값 | 설명 |
|--------|--------|------|
| `setConnectTimeoutMs(int)` | 5000 | TCP 연결 타임아웃(ms) |
| `setReadTimeoutMs(int)` | 15000 | 응답 읽기 타임아웃(ms) |

```java
teebox.setConnectTimeoutMs(3000).setReadTimeoutMs(20000);
```

> ⚠️ 폴링 헬퍼(`runAndWait`, `waitForRunTerminal`, `waitForPublished`)의 전체 대기 시간은 메서드 인자 `timeoutMs` 로 별도 지정합니다. `readTimeoutMs` 는 **개별 HTTP 호출 1건**의 타임아웃입니다.

### 스레드 사용

설정값(타임아웃·토큰)은 동기화되지 않은 일반 가변 필드입니다. **인스턴스를 공유하기 전에 생성 시점에 한 번만 설정**하세요. 설정이 끝난 뒤에는 여러 스레드에서 동시에 요청해도 안전합니다(요청마다 자체 커넥션을 열고 per-request 상태를 갖지 않음). 단, in-flight 요청과 setter 를 동시에 호출하는 것은 보장되지 않습니다.

---

## 5. 인증 (선택)

폐쇄망 기본 배포는 인증이 없습니다. 운영자가 토큰을 설정한 경우에만 지정하면 됩니다.

- 공용(shared) 토큰 하나로 충분한 경우:

```java
teebox.setBearerToken("shared-token");
```

- 운영자가 네임스페이스별 토큰을 나눠 둔 경우(서버의 `clientApiToken`/`publisherApiToken`/`adminApiToken`):

```java
teebox.setClientApiToken("client-secret")
      .setPublisherApiToken("publisher-secret")
      .setAdminApiToken("admin-secret");
```

**토큰 해석 규칙**: 요청 경로에 맞는 네임스페이스 토큰을 먼저 사용하고, 없으면 `setBearerToken` 의 공용 토큰으로 폴백합니다(서버의 `apiToken` 폴백과 동일).

| 호출 경로 | 사용 토큰 | 폴백 |
|-----------|-----------|------|
| `/api/client/*` (실행/추적) | `clientApiToken` | `bearerToken` |
| `/api/publisher/*` (스크립트 관리) | `publisherApiToken` | `bearerToken` |
| `/api/admin/*` | `adminApiToken` | `bearerToken` |

---

## 6. 스크립트 관리

### 6.1 버전 정책 (중요)

- **버전 생략 시 자동 증가**: 정규형 양의 정수 버전 식별자 `"1"`, `"2"`, … 가 자동 부여됩니다. 명시 버전도 같은 형식만 허용하며 `"v1"`, `"latest"`, `"0"`, `"01"`은 거부합니다. 삭제된 번호가 재사용되지 않도록 영속적인 high-water mark를 사용합니다.
- **활성(active) 버전 개념**: 실행 시 버전을 생략하면 **가장 최신 버전이 아니라 "활성" 버전**이 실행됩니다. 새 버전을 추가해도 `activate=true` 로 활성화하기 전까지는 기존 활성 버전이 계속 서비스됩니다(스테이징/롤백 용도).
- **alias는 스크립트 단위 메타데이터**: 선택적인 표시명 `alias`는 모든 버전이 공유합니다. 호출과 run에서는 계속 `scriptId`로 스크립트를 식별합니다.

### 6.2 등록 (register)

```java
// (A) 버전 자동 증가 + 활성화
Map<String, Object> detail = teebox.registerScript("calc_sum", source, true);
// 부여된 버전은 detail.get("activeVersion") (활성 시) 또는 versions 목록의 최신 항목

// (B) 버전 명시
teebox.registerScript("calc_sum", "1", source, true);

// (C) 버전 description과 스크립트 단위 alias까지 지정
teebox.registerScriptWithAlias(
    "calc_sum", "1", source, "합계 계산", "합계 계산기", true);
```

### 6.3 버전 추가 (= 업데이트)

```java
// 버전 자동 증가
teebox.addScriptVersion("calc_sum", newSource, true);   // 다음 정수 버전, 즉시 활성화

// 버전 명시
teebox.addScriptVersion("calc_sum", "2", newSource, true);

// 버전 추가와 공유 script alias 변경을 한 요청으로 처리
teebox.addScriptVersionWithAlias(
    "calc_sum", newSource, "새 합계 계산기", false);

// 명시 버전 + description + 공유 alias
teebox.addScriptVersionWithAlias(
    "calc_sum", "3", newSource, "세 번째 버전", "합계 계산기 v3", false);
```

### 6.4 활성 버전 변경

```java
teebox.activateScriptVersion("calc_sum", "1");
```

> **`registerScript` / `addScriptVersion` / `activateScriptVersion` 의 응답**은 모두 **`getScript` 와 동일한 전체 script detail** 객체입니다(아래 §6.5 예시 참고). 자동 부여된 버전과 현재 활성 버전은 응답의 `activeVersion` 과 `versions[]` 에서 바로 확인할 수 있습니다.
>
> ```java
> Map<String, Object> detail = teebox.addScriptVersion("calc_sum", newSource, true);
> String assigned = (String) detail.get("activeVersion");   // 예: "2" (자동 증가)
> ```

### 6.5 조회

```java
List<Object> scripts = teebox.listScripts();          // 전체 스크립트 목록
Map<String, Object> one = teebox.getScript("calc_sum"); // 상세(versions/active/settings)
String src = teebox.getScriptContent("calc_sum");        // 활성 버전 소스
String srcV1 = teebox.getScriptContent("calc_sum", "1"); // 특정 버전 소스

// 활성 버전만: versions[] 가 활성 버전 1개로 축소됨 (그 외 필드는 동일)
List<Object> activeScripts = teebox.listActiveScripts();
Map<String, Object> oneActive = teebox.getActiveScript("calc_sum");
```

> `getScriptContent(...)` 는 **소스 문자열만** 돌려줍니다(서버는 `{scriptId, version, content}` 를 보내지만 클라이언트가 `content` 만 추출). 예: `"return {\"ok\": true, \"sum\": a + b}\n"`.
>
> **`getActiveScript` / `listActiveScripts`** 는 `getScript` / `listScripts` 와 같지만, 각 스크립트의 `versions[]` 를 **활성 버전 1개로 축소**해서 돌려줍니다(클라이언트 측 필터링, `activeVersion`·설정 등 나머지 필드는 그대로). 활성 버전이 없으면 `versions` 는 빈 배열.

#### `getScript(scriptId)` 응답 예시

```jsonc
{
  "scriptId": "calc_sum",
  "alias": "합계 계산기",       // 선택적인 스크립트 단위 표시명
  "activeVersion": "1",         // 실행 시 버전 생략하면 이 버전이 돌아감
  "createdAt": 1781670773694,   // epoch ms (Java 에선 Double)
  "updatedAt": 1781670773741,
  "maxConcurrentRuns": 4,       // 0 = 무제한(기본)
  "immediate": false,           // true = 글로벌 큐 우회 즉시 실행
  "duplicateRunPolicy": "reject", // 이전 runId를 보낸 중복 요청의 처리 방식
  "deletedAt": 0,               // 0 = 미삭제, >0 = soft-delete 시각
  "versions": [                 // 최신 버전이 앞쪽
    {
      "version": "2",
      "description": "",
      "sha256": "3dd7c382...",  // 버전 콘텐츠 해시
      "createdAt": 1781670773729,
      "active": false
    },
    {
      "version": "1",
      "description": "두 수의 합",
      "sha256": "8def0777...",
      "createdAt": 1781670773694,
      "active": true            // = activeVersion
    }
  ]
}
```

```java
String active = (String) one.get("activeVersion");
List<?> versions = (List<?>) one.get("versions");
```

#### `listScripts()` 응답 예시

`getScript` 와 동일한 객체의 **배열**입니다.

```jsonc
[
  { "scriptId": "calc_sum", "activeVersion": "1", "maxConcurrentRuns": 4, "versions": [ /* ... */ ], "...": "..." },
  { "scriptId": "greeter",  "activeVersion": "1", "maxConcurrentRuns": 0, "versions": [ /* ... */ ], "...": "..." }
]
```

```java
for (Object item : teebox.listScripts()) {
    Map<?, ?> s = (Map<?, ?>) item;
    System.out.println(s.get("scriptId") + " @ " + s.get("activeVersion"));
}
```

---

### 6.6 입력 정의

각 버전에 `props`를 설명하는 선택적 `inputSchema`를 저장할 수 있습니다. JSON Schema의
`type`, `properties`, `required`, `description`, `enum`, `default`, `items` 등을 사용합니다.
조회·안내용 메타데이터이므로 Run/Debug 실행 시 필수값·타입을 강제하거나 기본값을 주입하지 않습니다.
저장 시 주요 키워드의 형태만 검사하며 나머지 키워드도 보존합니다. 전체 JSON Schema 검증이나
외부 참조 해석은 수행하지 않습니다. 루트는 객체이고 `type`을 지정하면 `object`여야 하며,
크기는 65536자, 중첩은 32단계로 제한합니다.

```java
Map<String, Object> file = new LinkedHashMap<String, Object>();
file.put("type", "string");
file.put("description", "처리할 파일");
Map<String, Object> properties = new LinkedHashMap<String, Object>();
properties.put("filePath", file);
Map<String, Object> schema = new LinkedHashMap<String, Object>();
schema.put("type", "object");
schema.put("properties", properties);
schema.put("required", java.util.Arrays.asList("filePath"));

teebox.registerScriptWithInputs("process_files", source, schema, true);
teebox.addScriptVersionWithInputs("process_files", nextSource, schema, false);
teebox.updateScriptInputs("process_files", "2", schema); // 메타데이터만 수정
List<Object> catalog = teebox.listScriptCatalog();        // clientApiToken 사용
Map<String, Object> inputs = teebox.getScriptInputs("process_files"); // active 버전
Map<String, Object> v2 = teebox.getScriptInputs("process_files", "2");
teebox.deleteScriptInputs("process_files", "2");
```

목록은 삭제되지 않은 스크립트의 `scriptId`, 선택적 `alias`/`activeVersion`, 활성 버전의
`hasInputSchema`를 반환합니다. 입력 조회 응답은 `scriptId`, 선택적 `alias`, 실제 `version`,
`hasInputSchema`, 정의가 있을 때의 `inputSchema`입니다. 미정의는 `hasInputSchema=false`이고
`inputSchema`가 생략됩니다. `{}`는 정의된 무제약 스키마입니다. 조회에서 버전을 생략하거나
비우면 최신이 아닌 **active**를 선택합니다. 활성 버전이 없으면 409, 스크립트/버전이 없거나
스크립트가 삭제되었으면 404입니다. 조회한 버전으로 실행하려면 응답의 `version`을 제출하세요.

수정 API는 publisher 토큰을 사용합니다. 기존 `POST /api/publisher/scripts` 및
`POST .../{id}/versions`에 `inputSchema`를 함께 보낼 수 있습니다. 새 버전에서 생략/null이면
미정의로 등록하며 다른 버전에서 자동 상속하지 않습니다. 클라이언트의 전체
`registerScriptWithInputs` / `addScriptVersionWithInputs` 오버로드는
`(scriptId, version, content, description, alias, inputSchema, activate, outputRules)`를 받습니다.
null 버전은 자동 증가하며 기존 오버로드도 그대로 동작합니다.

Admin UI의 Inputs는 선택한 소스 버전에 속합니다. Save inputs는 정의만, Save와
Save as new version은 소스와 현재 정의를 함께 저장합니다. 빈 JSON은 정의를 제거합니다.
기존 소스 저장 호출에서 필드를 생략하면 기존 정의를 유지하고, 스크립트 복제는 모든 정의를
복사합니다. Run Props 안내는 Run의 버전 선택을, Debug Props 안내는 에디터 정의를 따릅니다.
소유자/admin만 수정할 수 있고 monitor는 조회만 가능합니다.

큰 정수나 고정밀 숫자가 있는 정의는 브라우저 반올림을 방지하기 위해 JSON 편집기만 사용합니다.

## 7. 실행 & 추적

### 7.1 실행 모델 (동기 vs 비동기)

TeeBox 서버는 **비동기**입니다.

- `submitRun(...)` 은 즉시 반환하고 `runId` 를 줍니다(상태 `QUEUED`, 또는 스크립트별 동시 실행 제한에 걸리면 `PENDING`). **이 시점에 스크립트는 아직 실행 전입니다.**
- 결과는 `runId` 로 폴링해서 얻습니다. 이 클라이언트의 대기 헬퍼는 모두 **클라이언트 측 폴링**이라, 타임아웃이나 연결 끊김이 발생해도 **서버의 실행은 중단되지 않습니다** — 같은 `runId` 로 다시 폴링하면 됩니다.
- 종료 상태(terminal): `COMPLETED` / `FAILED` / `SERVER_RESTARTED` / `CANCELLED` (1.16.0+, `cancelRun` 또는 실행 타임아웃).

### 7.2 제출

```java
// 버전 생략 → 활성 버전 실행
Map<String, Object> submitted = teebox.submitRun("calc_sum", props);
String runId = (String) submitted.get("runId");

// 버전 명시
teebox.submitRun("calc_sum", "1", props);

// run 종료 webhook 콜백과 함께 제출(폴링 대신)
teebox.submitRun("nightly_export", null, props, "https://app.internal/teebox/callback");

// 제출자 id 와 함께 제출 — run 에 기록되어 운영자에게 표시됨
teebox.submitRun("nightly_export", null, props, null, "journey.kim");
// 폴링/스트리밍 헬퍼도 마지막 인자로 받음
teebox.runAndWait("calc_sum", null, props, 30000L, "journey.kim");
teebox.runAndStream("export_pdf", null, props, out, 60000L, "batch-svc");
```

> **제출자 id(선택)**: 5-인자 `submitRun(scriptId, version, props, callbackUrl, userId)`(그리고 `runAndWait(..., timeoutMs, userId)` / `runAndStream(..., timeoutMs, userId)` 오버로드)는 **`userId`** 를 붙입니다 — **`X-TeeBox-User`** 요청 헤더로 전송되고 TeeBox 가 run 에 `submittedBy` 로 기록합니다. admin **Runs 목록**("By" 컬럼)과 **run 상세 페이지**("Submitted By")에서 운영자에게 표시되고, run 상태/요약/결과 응답에 `submittedBy` 로 반환됩니다. `userId` 는 **null 허용**(`null` = 익명, 헤더 미전송)이며, **표시/감사용 메타데이터일 뿐 인증이 아닙니다**(API 접근 제어는 여전히 토큰이 담당; 서버가 값을 정제하고 128자로 제한). 서버는 호출자 IP(`submittedFrom`, 상세 페이지에 운영자에게 표시)도 별도로 기록하며 이는 클라이언트가 보내지 않습니다. 제출자 id 만 쓰고 webhook 은 원치 않으면 `callbackUrl = null` 로 넘기세요.

> **Webhook 콜백(선택)**: 4-인자 `submitRun(scriptId, version, props, callbackUrl)` 은 **run 종료 시 TeeBox 가 `callbackUrl` 로 JSON 요약을 POST** 하도록 요청합니다 — 2xx 받을 때까지 내구적으로 재시도하므로 폴링이 필요 없고, 수신 서버가 잠깐 다운돼도 복구 후 받습니다. 서버에 webhook 이 활성화되어 있고 URL host 가 allowlist 에 있어야 하며, 아니면 예외(HTTP 400)입니다. POST 본문은 `{event, runId, scriptId, version, status, endedAt, errorMessage, resultSummary, published}` 이고 `X-TeeBox-Delivery: <runId>` 헤더가 붙습니다 — 전달은 at-least-once 이므로 **수신자를 `runId` 기준 멱등**하게 만드세요. 서버 설정은 운영 가이드 "Run 종료 Webhook" 참고.

> **스크립트 안에서 props 접근**: 제출한 `props` 의 각 키는 스크립트에서 **개별 변수**로 바로 읽힙니다(예: `props={"a":40,"b":2}` → `a`, `b`). 추가로 입력 전체는 예약 객체 **`_PROPS`** 로 한 번에 접근할 수 있습니다 — `PRINT(_PROPS)`, `JSON_FORMAT(_PROPS)`(전체 덤프/디버깅), `KEYS(_PROPS)`(순회), `_PROPS.a`(개별), `return {"echo": _PROPS}`(그대로 전달). 함수/`multi` 내부에서는 `::_PROPS` 를 쓰세요.
>
> **시스템 변수 `_SYS`**: TeeBox 는 각 run 마다 예약 객체 **`_SYS = {runId, scriptId, version}`** 을 주입합니다. 스크립트에서 자신의 run id 등을 알 수 있습니다 — `_SYS.runId`, `_SYS.scriptId`, `_SYS.version`(함수 내부에서는 `::_SYS.runId`). `_SYS` 는 전역 변수로 주입되며 **`_PROPS` 에는 포함되지 않습니다**(사용자 입력만). 예: `PRINT("내 runId:", _SYS.runId)`.

#### 같은 작업의 중복 제출 방지 (1.51.0)

클라이언트는 작업별로 마지막에 접수된 `runId`를 보관합니다. 예를 들어 주문별로 같은 스크립트를 실행한다면 주문마다 별도로 보관합니다. 첫 요청에서는 헤더를 생략하고, 같은 주문의 다음 요청에 `X-TeeBox-Previous-Run-Id`로 보냅니다. 새 요청이 HTTP 202로 접수되면 반환된 `runId`로 갱신합니다.

```java
Map<String, Object> next = teebox.submitRun("order_export", null, props, null, null, previousRunId);
String nextRunId = (String) next.get("runId");
```

| 이전 실행 상태 | 기본값 `reject` | `cancel` |
|---|---|---|
| 알 수 없는 ID 또는 보관 기간이 지나 삭제된 실행 | HTTP 202, 독립 실행 | HTTP 202, 독립 실행 |
| `PENDING`, `QUEUED`, `RUNNING` | HTTP 409. 이전 실행을 계속합니다. | HTTP 202. 이전 실행에 취소를 요청하고 종료된 뒤 새 실행을 시작합니다. |
| 종료, 후속 실행 없음 | HTTP 202 | HTTP 202 |
| 이미 후속 실행이 접수됨 | HTTP 409와 `successorRunId` | HTTP 409와 `successorRunId` |

교체 시 대기 기준은 TeeBox의 run 종료 시점입니다. 기존 실행이 시작한 `SHELL` 프로세스의 정리는 비동기로 계속될 수 있습니다.

응답을 받기 전에 연결이 끊겼더라도 TeeBox에 이전 실행이 보관되어 있으면 같은 ID로 재시도해 접수된 후속 실행을 찾을 수 있습니다. Java 클라이언트에서는 `TeeBoxClient.PreviousRunConflictException.getSuccessorRunId()`로 그 ID를 확인합니다. 이전 실행이 진행 중이어서 거절된 경우에는 이 값이 `null`이고 `getPreviousRunStatus()`에 상태가 담깁니다.

TeeBox에 해당 ID의 기록이 없으면 헤더를 생략했을 때처럼 같은 ID로 보낸 요청도 각각 독립 실행으로 접수합니다. TeeBox 1.51.0과 1.51.1 배포본에서는 이 경우 HTTP 400을 반환했습니다. 보관 중인 실행을 지정할 때는 스크립트 버전과 입력은 달라도 됩니다. 다른 스크립트의 보관 중인 실행이나 디버그 실행을 지정하면 HTTP 400입니다. 운영자는 스크립트 상세의 **Execution Settings** 또는 Publisher API의 `duplicateRunPolicy`에서 정책을 설정합니다.

#### `submitRun(...)` 응답 예시 (HTTP 202, 제출 직후)

```jsonc
{
  "runId": "run-20260617-133304-465-cf31a07b92e4",  // 이후 추적에 쓰는 키
  "scriptId": "calc_sum",
  "version": "1",                // 실제로 선택된 버전(활성 버전)
  "status": "QUEUED",            // 또는 동시 실행 제한 시 PENDING — 아직 실행 전
  "submittedBy": "journey.kim",  // 넘긴 userId (익명이면 null/부재)
  "createdAt": 1781670784465,
  "hasExplicitReturn": false
}
```

> 제출 시점에는 `startedAt`/`endedAt`/`resultSummary` 가 아직 없습니다(실행 전).
>
> `runId` 는 불투명한(opaque) 문자열입니다: 파싱하거나 길이를 가정하지 말고 받은 그대로 저장·전달하세요.
> 1.43.0 서버부터 난수 부분이 길어졌습니다(36자, 이전에는 최대 28자).

### 7.3 상태/결과 조회

```java
Map<String, Object> summary = teebox.getRun(runId);              // 전체 요약(published 포함)
Map<String, Object> status  = teebox.getRunStatus(runId);        // 상태만
Map<String, Object> result  = teebox.getRunResult(runId);        // 결과(종료 후)
Map<String, Object> tasks   = teebox.getRunTasksSummary(runId);  // 태스크 상태별 개수
List<Object> runs = teebox.listScriptRuns("calc_sum");           // 스크립트의 실행 목록
List<String> out  = teebox.getRunStdoutLines(runId);             // 스크립트 PRINT 출력(줄 목록)
List<String> err  = teebox.getRunStderrLines(runId);             // 스크립트 stderr(줄 목록)
List<String> tout = teebox.getRunTaskStdoutLines(runId);         // 외부 SHELL 태스크 stdout(줄 목록)
List<String> terr = teebox.getRunTaskStderrLines(runId);         // 외부 SHELL 태스크 stderr(줄 목록)
```

> **대용량 결과 스트리밍 (`STREAM_FILE`)**: 6MB JSON 같은 큰 파일을 `READ_LINES`+`JOIN`+`JSON_PARSE` 후 리턴하면 스크립트 엔진 힙에 전체가 여러 번 복제되어 메모리·속도 문제가 생깁니다. 대신 스크립트에서 **`return STREAM_FILE("/path/to/big.json", "application/json")`** 로 디스크립터만 리턴하면, TeeBox가 그 파일을 **응답으로 직접 스트리밍**(파싱·전체버퍼 없음)합니다. 클라이언트는 `streamRunResult` 로 받습니다:
>
> ```java
> // 결과를 파일/스트림으로 받기 (엔진·클라이언트 모두 전체를 메모리에 올리지 않음)
> java.io.OutputStream sink = new java.io.FileOutputStream("result.json");
> try { teebox.streamRunResult(runId, sink); } finally { sink.close(); }
> ```
>
> - `getRunResult(runId)` 는 스트림 결과의 경우 `resultData = {stream:true, contentType, size}` (서버 경로는 숨김)를 돌려주므로 스트림 대상임을 알 수 있습니다. 실제 바이트는 `streamRunResult` 로 받으세요.
> - `STREAM_FILE` 경로는 **허용 루트 내**(`propertee.teebox.streamRoots`, 기본 `dataDir`)여야 합니다. 밖이면 스크립트가 실패합니다.
> - 참조 방식이라 **파일은 결과 조회 전까지 존재**해야 합니다(TeeBox가 복사·소유하지 않음). 디스크립터 자체는 run 이 purge 될 때까지 조회 가능합니다(1.15.1 이상 서버; 구버전은 아카이브 시점(~24h)에 사라졌음).

> **stdout/stderr 조회**: 한 실행에는 **따로 캡처되는 두 출력 스트림**이 있고, `getRunStdout(runId)` 한 번 호출로 둘 다 받습니다. **실행 중(RUNNING)에도 조회 가능**하고 종료 후에도 남아 있습니다.
> - **스크립트 `PRINT(...)` 출력** → `lines` / `lineCount` (또는 `getRunStdoutLines(runId)`). 서버가 **최근 `MAX_LOG_LINES`(기본 200줄)만 보관하는 ring buffer**라 아주 긴 출력은 끝부분만 남습니다.
> - **외부 `SHELL` 태스크 출력** → `taskLines` / `taskLineCount` (또는 `getRunTaskStdoutLines(runId)`). 실행의 태스크들을 spawn 순서로 병합합니다. 보통 스크립트당 `SHELL` 하나이므로 이는 곧 그 명령의 출력이며 **`runId` 만으로 조회**됩니다. 각 태스크는 기본적으로 마지막 **200줄**로 tail되고, `getRunStdout(runId, maxTaskLines)` / `getRunTaskStdoutLines(runId, maxTaskLines)` 로 조정합니다(`<= 0` = 라인 캡 없음). `taskLinesTruncated` 는 캡으로 잘렸는지, `taskCount` 와 `tasks` breakdown 은 태스크가 둘 이상일 때 줄의 출처를 구분해 줍니다. *(1.2.0 추가; `lines`/`lineCount` 는 그대로라 기존 코드는 계속 동작.)*
>
> `getRunStdout` 응답 형태(`getRunStderr` 는 `"stream": "stderr"` 로 동일):
>
> ```jsonc
> {
>   "runId": "run-...", "scriptId": "printer", "version": "1",
>   "status": "COMPLETED",      // 또는 RUNNING 등
>   "stream": "stdout",
>   "lines": ["line one", "line two 42", "done"],   // 스크립트 PRINT 출력
>   "lineCount": 3,
>   "taskLines": ["job 12345 started", "done"],     // 병합된 SHELL 태스크 출력
>   "taskLineCount": 2,
>   "taskLinesTruncated": false,                    // 200줄(또는 ?taskLines=N) 캡으로 줄이 잘리면 true
>   "taskCount": 1,
>   "tasks": [                                      // 태스크별 breakdown (태스크 다수일 때 줄 출처 구분)
>     { "taskId": "task-...", "command": "echo job 12345 started; ...",
>       "status": "completed", "exitCode": 0, "lineCount": 2 }
>   ]
> }
> ```

#### `getRun(runId)` 응답 예시 (종료 후)

```jsonc
{
  "runId": "run-20260617-133304-465-cf31a07b92e4",
  "scriptId": "calc_sum",
  "version": "1",
  "status": "COMPLETED",            // QUEUED/PENDING/RUNNING/COMPLETED/FAILED/SERVER_RESTARTED/CANCELLED
  "submittedBy": "journey.kim",     // 제출 시 넘긴 userId (익명이면 null/부재)
  "createdAt": 1781670784465,       // 제출 시각
  "startedAt": 1781670784470,       // 실행 시작(시작 전이면 없음)
  "endedAt": 1781670784481,         // 종료(종료 전이면 없음)
  "hasExplicitReturn": true,        // 스크립트가 return 으로 값을 냈는지
  "resultSummary": "{ \"ok\": true, \"sum\": 42 }"  // 결과 요약 문자열(최대 300자)
}
```

> `getRun` 의 `resultSummary` 는 **요약 문자열**입니다. 구조화된 결과(`resultData`)는 `getRunResult(runId)` 로 받으세요(아래). `outputRules` 로 게시된 값이 있으면 `published` 맵 필드가 추가됩니다.

#### `getRunStatus(runId)` 응답 예시

`getRun` 과 거의 같지만 **`resultSummary` 가 없습니다**(상태/타임스탬프 위주, 폴링에 가벼움). 아직 시작/종료 전이면 `startedAt`/`endedAt` 가 빠집니다.

```jsonc
// 실행 중(RUNNING) — endedAt 없음
{
  "runId": "run-20260617-220708-141-f3391c5d08ab",
  "scriptId": "slow",
  "version": "1",
  "status": "RUNNING",
  "submittedBy": "journey.kim",
  "createdAt": 1781701628141,
  "startedAt": 1781701628142,
  "hasExplicitReturn": false
}

// 종료 후(COMPLETED)
{
  "runId": "run-20260617-134906-277-71494be2d6f0",
  "scriptId": "calc_sum",
  "version": "1",
  "status": "COMPLETED",
  "submittedBy": "journey.kim",
  "createdAt": 1781671746278,
  "startedAt": 1781671746282,
  "endedAt": 1781671746293,
  "hasExplicitReturn": true
}
```

```java
String s = String.valueOf(teebox.getRunStatus(runId).get("status")); // "RUNNING" / "COMPLETED" ...
```

#### `getRunResult(runId)` 응답 예시

```jsonc
{
  "runId": "run-20260617-133304-465-cf31a07b92e4",
  "scriptId": "calc_sum",
  "version": "1",
  "status": "COMPLETED",
  "hasExplicitReturn": true,
  "resultData": { "ok": true, "sum": 42 },  // 실제 구조화 결과 (클라이언트 Map 에서 sum 은 Double 42.0)
  "result": {                                // 1.9.0+: run 결과 봉투(envelope) — 바로 아래 절 참고
    "status": "done", "ok": true,
    "value": { "ok": true, "sum": 42 }
  }
}
```

> **JSON에 없는 수**: JSON에는 Infinity와 NaN이 없고, 엔진 0.45.0(스펙 v0.36.0)부터는 스크립트가
> 이런 수를 만들 수 없습니다: `return TO_NUMBER("1e308") * 10`처럼 수의 범위를 넘는 계산은 run 을
> `FAILED`로 끝내고, `errorMessage`는
> `Runtime Error at line 1:7: Number overflow: the result is too large to represent`입니다. (전에는
> 결과에 Infinity가 들어가 `The result is Infinity, which JSON cannot represent`로 실패했습니다.)
> 입력도 마찬가지입니다: `1e999`처럼 범위를 넘는 `props` 수는 400으로 거절되고 run 은 만들어지지
> 않습니다 — `props.x is Infinity (a number out of range), which JSON cannot represent`.

> **결과 보존 기간(서버 측)**: 종료된 run 의 `resultData` 는 run 이 **완전 삭제(purge)될 때까지**
> 조회할 수 있습니다(서버 기본 7일, `runArchiveRetentionMs`). **1.15.1 미만 서버**에서는
> 아카이브 시점(기본 24시간, `runRetentionMs`)에 `resultData` 가 삭제되고 300자 `resultSummary`
> 만 남았으므로, 구버전 서버 상대로는 하루 안에 결과를 가져오세요. 아카이브 시 캡처된
> stdout/stderr 가 마지막 50/20줄로 잘리고 스레드 상세가 사라지는 것은 지금도 동일하므로,
> 전체 로그가 필요하면 run 이 신선할 때 조회하세요.

#### 실행 결과 봉투(envelope) — `getRunEnvelope(runId)` 케이스별 예시

`getRunResult` 응답의 `result` 필드(1.9.0+)는 **run 전체를 ProperTee Result 하나로 본 뷰**입니다 —
`multi` 수집 항목과 같은 `{status, ok, value}` 한 가지 모양(run = "thread #0")이라, 성공/실패/실행 중
어떤 결말이든 클라이언트 분기는 항상 둘뿐입니다:

```java
Map<String, Object> env = teebox.getRunEnvelope(runId);   // = getRunResult(runId).get("result")
if (Boolean.TRUE.equals(env.get("ok"))) {
    use(env.get("value"));      // 스크립트가 반환한 값
} else {
    handle(env.get("value"));   // 에러 메시지 문자열, 또는 실행 중이면 {}
}
```

케이스별 `result` 값 (데모 `demo/teebox/06_run_envelope.tee` / `07_null_roundtrip.tee` 로 라이브 검증):

**1) `COMPLETED` — 값 반환 (일반 성공)**

```jsonc
{ "status": "done", "ok": true,
  "value": { "job": "envelope-demo", "shell_ok": true, "answer": 42 } }
```

**2) `COMPLETED` — 스크립트가 `ERR(...)` Result 를 데이터로 반환**

```jsonc
{ "status": "done", "ok": true,                    // run 자체는 성공했으므로 ok:true
  "value": { "status": "error", "ok": false,       // 스크립트가 만든 내부 Result = 구조화된 에러 "데이터"
             "value": { "reason": "upstream said no", "code": 503 } } }
```

> TeeBox 는 값의 모양을 검사하지 않습니다 — 스크립트가 의도적으로 Result 를 반환하면 `value` 안에
> 그대로 중첩됩니다(이중 포장이 정상). 내부 `ok:false` 가 run 의 실패로 오인될 일은 없습니다.

**3) `FAILED` — `FAIL(...)` 또는 런타임 에러**

> `onerror do ... end` 핸들러(스펙 v0.37.0, v0.40.0부터 한 단어)가 있는 스크립트도 `FAILED`로 끝나지만, 핸들러가
> 돌려준 값이 run의 `resultData`가 됩니다(`return`이 없으면 `{}`) — `errorMessage`와 함께. 예:
> `return {"failed": true, "step": done}`. 에러 줄은 핸들러 출력보다 먼저 run의 stderr 로그에
> 남습니다. 에러 전에 요청된 취소는 핸들러 없이 run을 `CANCELLED`로 끝내고, 핸들러 실행 중에
> 요청된 취소는 핸들러를 끝내되 run은 `FAILED`로 남습니다. 에러 위치의 열은 엔진 0.46.0부터
> 1부터 셉니다.

```jsonc
{ "status": "error", "ok": false,
  "value": "Runtime Error at line 37:5: upstream unreachable: giving up" }   // 1.9.1+: line:col 포함 (열은 엔진 0.46.0부터 1부터)
```

**4) 아직 종료 전 (`QUEUED`/`PENDING`/`RUNNING`)**

```jsonc
{ "status": "running", "ok": false, "value": {} }
```

**5) `SERVER_RESTARTED` — 실행 중 서버가 재시작되어 결과 유실**

```jsonc
{ "status": "error", "ok": false, "value": "server restarted" }
```

**6) `CANCELLED` — `cancelRun`/어드민 취소, 또는 실행 타임아웃 초과 (1.16.0+)**

```jsonc
{ "status": "error", "ok": false,
  "value": "Cancelled by admin" }   // 또는 "Cancelled: run exceeded timeout (N ms)"
```

**7) 값 없는 run — `return` 도 `result` 전역도 없음**

```jsonc
{ "status": "done", "ok": true, "value": {} }   // {} = ProperTee 의 "값 없음"(absence)
```

**8) 값에 `null` 포함 (1.10.0/1.10.1)**

```jsonc
{ "status": "done", "ok": true,
  "value": { "coupon": null, "n": 1 } }   // null 은 {} 로 뭉개지거나 키가 사라지지 않고 그대로,
                                          // 서버 재시작 후에도 byte-identical
```

> 클라이언트 Map 에서는 JSON `null` 이 Java `null` 로 나타납니다 — 키는 유지되므로
> `containsKey("coupon")` 은 `true`, `get("coupon")` 은 `null` 입니다. `{}`(absence, 빈 Map)와
> 구분됩니다.
>
> 1.50.0(스펙 v0.41.0)부터 스크립트 안에서는 `null` 과 `{}` 가 같은 값입니다 — 거기서는
> `null == {}` 가 `true` 이고, 쓰이는 모양만 다릅니다. 결과에는 스크립트나 데이터가 쓴 모양
> 그대로 실리므로, 클라이언트 쪽에서 이 경우와 7번 경우는 달라지지 않습니다.

**9) `STREAM_FILE` 결과** — `value` 에는 redact 된 디스크립터(`{stream:true, contentType, size}`)가
실립니다. 실제 바이트는 `streamRunResult` 로 받으세요.

> 봉투는 `getRunResult` 응답에만 실립니다(추가 필드, 기존 필드 무변경). 관리자 `RunInfo` 표면과
> webhook 페이로드에는 의도적으로 싣지 않습니다.

> **트러블슈팅 — "결과가 이중으로 중첩되어 보여요"** (`resultData` 안에 다시
> `{status, ok, value}` 가 있거나, 심지어 `{runId, resultData, result}` 객체 전체가 들어 있는
> 경우): 스크립트가 **빌트인 Result 를 UNWRAP 하지 않고 그대로 반환**한 것입니다.
> `JSON_PARSE`, `SHELL`, `HTTP_*` 같은 빌트인은 값이 아니라 Result(`{status, ok, value}`)를
> 반환하므로, `return JSON_PARSE(text)` 는 그 Result 가 run 의 데이터로 저장되고 run 봉투가
> 한 번 더 감쌉니다(위 케이스 2 — TeeBox 는 값 내부를 들여다보지 않는 설계). 반환 전에
> UNWRAP 하세요:
>
> ```
> return UNWRAP(JSON_PARSE(text))   // 파싱된 값; 파싱 실패는 이 지점에서 run 을 FAILED 처리
> ```
>
> `SHELL` 도 마찬가지이고(`return {"out": UNWRAP(s)}`), run 을 체이닝할 때는 가져온 run 결과
> 응답에서 **필요한 조각만** 반환하세요(예: `body.resultData`) — 응답 객체 전체를 반환하면
> 바로 `resultData` 안의 `resultData` 모양이 됩니다.

#### `getRunTasksSummary(runId)` 응답 예시

해당 run 의 태스크를 상태별로 집계합니다.

```jsonc
{
  "runId": "run-20260617-222351-196-9c86e15a3d72",
  "total": 1,
  "running": 0,
  "completed": 1,
  "failed": 0,
  "killed": 0,
  "other": 0     // 위 분류에 안 드는 상태(QUEUED 등)
}
```

#### `listScriptRuns(scriptId)` 응답 예시

해당 스크립트의 실행들을 **배열**로 돌려줍니다(각 항목은 `getRun` 요약과 동일한 형태).

```jsonc
[
  {
    "runId": "run-20260617-222351-196-9c86e15a3d72",
    "scriptId": "task_job",
    "version": "1",
    "status": "COMPLETED",
    "createdAt": 1781702631196,
    "startedAt": 1781702631201,
    "endedAt": 1781702631241,
    "hasExplicitReturn": true,
    "resultSummary": "{ \"ok\": true }"
  }
]
```

### 7.4 종료까지 대기

```java
// (A) 상태 payload 를 받고 싶을 때
Map<String, Object> terminalStatus = teebox.waitForRunTerminal(runId, 30000L);

// (B) "제출 + 대기 + 결과 반환" 한 번에 (짧은/immediate 스크립트에 적합)
Map<String, Object> result = teebox.runAndWait("calc_sum", null, props, 30000L);
Map<?, ?> data = (Map<?, ?>) result.get("resultData");

// (C) 파일 스트리밍 스크립트(STREAM_FILE 리턴)용: "제출 + 대기 + 스트림" 한 번에
java.io.OutputStream sink = new java.io.FileOutputStream("result.json");
try { teebox.runAndStream("streamer", null, props, sink, 60000L); } finally { sink.close(); }
```

- `waitForRunTerminal` 은 50ms→1s 백오프로 폴링하며, 종료 상태가 되면 **상태 payload**(`getRunStatus` 와 동일한 형태)를 반환합니다. `timeoutMs` 초과 시 `IOException`(메시지에 `runId` 포함 → 재폴링 가능).
- `runAndWait` 는 제출→대기→결과 조회까지 수행하고 **결과 payload**(`getRunResult` 와 동일한 형태, `resultData` 포함)를 반환합니다. 실행이 `COMPLETED` 가 아니면 `IOException`(서버 `errorMessage` 포함)을 던집니다.
- **`runAndStream`** 은 `STREAM_FILE` 을 리턴하는 **파일 스트리밍 스크립트 전용** — 제출→대기→`streamRunResult`(스트리밍)까지 한 번에 수행하고 기록 바이트 수를 반환합니다(엔진·응답·클라이언트 어디서도 전체를 메모리에 안 올림). 제출 **이후** 실패(비-`COMPLETED`·타임아웃·비스트림 결과 409)는 **`RunStreamException`** 으로 던지며, **`getRunId()`** 로 runId 를 꺼낼 수 있습니다(메시지 파싱 불필요). 클라이언트 타임아웃이 나도 run 은 서버에서 계속되므로 그 runId 로 `streamRunResult` 재조회 가능. `runAndWait` 의 스트리밍 버전.

```java
try {
    teebox.runAndStream("streamer", null, props, sink, 60000L);
} catch (TeeBoxClient.RunStreamException e) {
    String runId = e.getRunId();   // 나중에 teebox.streamRunResult(runId, sink) 로 재시도 가능
}
```

---

## 8. 출력 캡처 (긴 작업의 ID 등을 중간에 받기)

스크립트가 stdout 으로 출력하는 값(예: 백그라운드 잡 ID)을 정규식으로 캡처해 `published` 맵에 노출시키고, 클라이언트가 그 값을 기다릴 수 있습니다.

### 8.1 outputRule 생성

```java
import java.util.List;
import java.util.ArrayList;

List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();

// 간단형: stdout 에서 pattern 의 첫 매치(캡처 그룹 1)를 jobId 로 게시
rules.add(TeeBoxClient.outputRule("jobId", "JOB_ID=(\\S+)"));

// 전체 지정형: outputRule(publishKey, pattern, stream, captureGroup, taskIndex, maxCaptures)
// maxCaptures 가 유일한 캡처 knob: 1 = 첫 매치만, 0 = 무제한 — 8.4 참고
rules.add(TeeBoxClient.outputRule("progress", "progress:\\s*(\\d+)", "stdout", 1, 0, 0));
```

| 파라미터 | 의미 | 기본값(간단형) |
|----------|------|----------------|
| `publishKey` | `published` 맵에 게시될 키 | (필수) |
| `pattern` | 정규식 | (필수) |
| `stream` | `stdout` / `stderr` | `stdout` |
| `captureGroup` | 사용할 캡처 그룹 번호 | `1` |
| `taskIndex` | 감시할 task 를 run 내 `SHELL()` 실행 순서로 지정: `0` = 첫 번째, `1` = 두 번째, … (TeeBox >= 1.18.0; 8.4 참고) | `0` |
| `maxCaptures` | 캡처할 매치 개수: `1` = 첫 매치만, `0` = 무제한(task 종료까지 전부), `N` = 최대 N개 (8.4 참고) | `1` |

> 1.18 이전의 `firstOnly` boolean 은 빌더에서 제거됐습니다 — `maxCaptures` 와 의미가 중복이었습니다(`true` ≡ `1`, `false` ≡ `0`). 1.18.0+ 서버는 raw JSON 의 `firstOnly` 를 deprecated 별칭으로 계속 받아줍니다.

### 8.2 규칙과 함께 등록

```java
teebox.registerScript("long_job", source, true, rules);
// alias와 rule도 한 요청으로 보낼 수 있습니다:
teebox.registerScriptWithAlias("long_job", source, "장기 작업", true, rules);
// 또는 버전 추가 시:
teebox.addScriptVersionWithAlias("long_job", source, "장기 작업 v2", true, rules);
```

### 8.3 게시된 값 대기

```java
String runId = (String) teebox.submitRun("long_job", props).get("runId");

// 스크립트가 실행 도중 jobId 를 출력하면 그 값을 받아옴 (실행은 계속됨)
Object jobId = teebox.waitForPublished(runId, "jobId", 60000L);  // 예: "abc123" (캡처된 문자열)
```

- `waitForPublished` 는 `getRun` 의 `published` 맵을 폴링해, 키가 게시되면 **그 값(보통 캡처된 문자열)** 을 반환합니다(반환해도 실행은 멈추지 않음). 실행이 키를 게시하지 못한 채 종료되거나 `timeoutMs` 초과 시 `IOException`.

### 8.4 `maxCaptures` 로 반복 캡처 (TeeBox >= 1.18.0)

기본 규칙(`maxCaptures = 1`)은 첫 매치에서 멈춥니다. 값이 **반복해서** 나오는 경우 — 진행률 퍼센트, 주기적으로 출력되는 항목 ID 등 — 는 `maxCaptures` 를 `0`(무제한: task 종료까지 전부) 또는 `N`(최대 N개)으로 지정하세요:

```java
// "item: <id>" 라인을 전부 캡처 (무제한), run 의 첫 task 대상 (taskIndex 0)
rules.add(TeeBoxClient.outputRule("item", "item:\\s*(\\S+)", "stdout", 1, 0, 0));

// run 의 두 번째 task (taskIndex 1) 에서 진행률을 최대 100개까지 캡처
rules.add(TeeBoxClient.outputRule("progress", "progress:\\s*(\\d+)", "stdout", 1, 1, 100));
```

모든 키는 같은 네 개 엔트리로 게시됩니다 — 키 자체는 항상 **최신 값**(maxCaptures=1 규칙이면 유일한 값)을 담으므로 `waitForPublished` 는 모든 규칙에 동작합니다:

```jsonc
"published": {
  "item": "a5",                          // 마지막(최신) 캡처 값
  "item.values": ["a1","a2","a3","a4","a5"], // 캡처 전체 리스트, 순서 보존 (maxCaptures 로 상한)
  "item.count": 5,                       // 누적 캡처 수
  "item.detectedAt": 1781702632309       // 마지막 캡처 시각
}
```

**`taskIndex` 로 task 지정 (TeeBox >= 1.18.0).** 규칙은 run 내 **`SHELL()` 실행 순서**로 대상 task 를 고릅니다: `taskIndex: 0`(기본값) = 첫 번째 task, `1` = 두 번째, … — 스크립트 수정이 필요 없습니다:

```
r1 = SHELL("do_setup.sh")    // taskIndex 0
r2 = SHELL("do_work.sh")     // taskIndex 1  ← taskIndex: 1 규칙이 이 task 를 감시
```

성공적으로 실행된 task 만 index 를 소비합니다. 주의: `multi`/`thread` 로 SHELL 이 **병렬 실행**되면 생성 순서가 스케줄링에 좌우되므로, 순서 기반 지정은 순차 `SHELL()` 호출에서만 결정적입니다.

**캡처가 쌓이기를 대기:**

```java
// 최소 3개 캡처될 때까지 대기 후 현재까지의 리스트 반환
List<Object> items = teebox.waitForPublishedCount(runId, "item", 3, 60000L);
```

`waitForPublishedCount` 는 `published` 의 `<key>.count` 를 폴링해 `minCount` 에 도달하면 `<key>.values` 를 반환합니다. run 이 먼저 종료되거나 `timeoutMs` 초과 시 `IOException`.

> 참고: 1.18.0 미만 서버는 `taskIndex` 를 무시하고 legacy 형태(`key.values`/`key.count` 없음)로 게시하며, 1.17.0 미만은 첫 매치만 캡처합니다 — 반복 캡처 규칙은 1.18.0+ 서버가 필요합니다.

---

## 9. 반환값 형태 & 예외

### 반환 타입

내장 JSON 코덱이 응답을 다음 타입으로 매핑합니다.

| JSON | Java |
|------|------|
| object | `Map<String, Object>` (`LinkedHashMap`, 입력 순서 유지) |
| array | `List<Object>` |
| string | `String` |
| number | `Double` ← **정수처럼 보여도 `Double`** (예: `42` → `42.0`) |
| true/false | `Boolean` |
| null | `null` |

> 숫자를 정수로 다루려면 `((Number) v).intValue()` / `.longValue()` 로 변환하세요.

### 예외

| 예외 | 발생 상황 |
|------|-----------|
| `IllegalArgumentException` | 필수 인자 누락(`scriptId`/`content`/`runId` 등), 잘못된 `baseUrl` |
| `IOException` | HTTP 상태 불일치(메시지에 `메서드 경로 -> HTTP 코드: 본문`), 네트워크 오류, 대기 타임아웃, 비-`COMPLETED` 종료(`runAndWait`) |
| `InterruptedException` | 대기 헬퍼(`runAndWait`/`waitForRunTerminal`/`waitForPublished`)가 `Thread.sleep` 중 인터럽트됨. **단 `runAndStream` 은 예외** — 인터럽트도 `RunStreamException` 으로 감싸(인터럽트 플래그 복원, cause 는 `InterruptedException`) `InterruptedException` 을 직접 던지지 않음 |
| `RunStreamException` (extends `IOException`) | `runAndStream` 이 **submit 이후** 모든 실패(타임아웃·비-`COMPLETED`·비스트림 409·인터럽트)에 던짐. `getRunId()` 로 runId 회수 가능 |

```java
try {
    Map<String, Object> result = teebox.runAndWait("calc_sum", null, props, 30000L);
} catch (IOException e) {
    // HTTP 오류 / 실패 종료 / 타임아웃 — e.getMessage() 에 진단 정보
} catch (InterruptedException e) {
    Thread.currentThread().interrupt();
}
```

---

## 10. 전체 메서드 레퍼런스

전체 public 메서드 목록입니다. 자세한 응답 형태·예시는 본문 §4~§9 참고.

### 생성자
| 메서드 | 설명 |
|--------|------|
| `new TeeBoxClient(String baseUrl)` | 클라이언트 생성. `baseUrl` 필수(빈 값이면 `IllegalArgumentException`), 끝의 `/` 자동 제거 |

### 설정 (체이닝 가능, `TeeBoxClient` 반환) — §4·§5
| 메서드 | 설명 |
|--------|------|
| `setConnectTimeoutMs(int)` | TCP 연결 타임아웃(ms, 기본 5000) |
| `setReadTimeoutMs(int)` | 응답 읽기 타임아웃(ms, 기본 15000) |
| `setBearerToken(String)` | 모든 네임스페이스 공용 토큰(폴백) |
| `setClientApiToken(String)` | `/api/client` 전용 토큰 |
| `setPublisherApiToken(String)` | `/api/publisher` 전용 토큰 |
| `setAdminApiToken(String)` | `/api/admin` 전용 토큰 |

### 스크립트 — §6
| 메서드 | 반환 | 설명 |
|--------|------|------|
| `registerScript(scriptId, content, activate)` | `Map` | 등록 + 버전 자동 증가 |
| `registerScript(scriptId, content, activate, outputRules)` | `Map` | 자동 증가 + 출력 캡처 규칙 |
| `registerScript(scriptId, version, content, activate)` | `Map` | 버전 명시 등록 |
| `registerScriptWithAlias(scriptId, content, alias, activate)` | `Map` | 자동 증가 + 스크립트 단위 alias 설정 |
| `registerScriptWithAlias(scriptId, content, alias, activate, outputRules)` | `Map` | 자동 증가 + alias + 출력 캡처 규칙 |
| `registerScriptWithAlias(scriptId, version, content, description, alias, activate)` | `Map` | 버전 description + 스크립트 단위 alias 지정 |
| `registerScript(scriptId, version, content, description, labels, activate)` | `Map` | Deprecated 호환 오버로드; `labels`는 무시됨 |
| `addScriptVersion(scriptId, content, activate)` | `Map` | 버전 추가(자동 증가) |
| `addScriptVersion(scriptId, content, activate, outputRules)` | `Map` | 자동 증가 + 출력 규칙 |
| `addScriptVersion(scriptId, version, content, activate)` | `Map` | 버전 명시 추가 |
| `addScriptVersionWithAlias(scriptId, content, alias, activate)` | `Map` | 자동 증가 + 스크립트 단위 alias 변경 |
| `addScriptVersionWithAlias(scriptId, content, alias, activate, outputRules)` | `Map` | 자동 증가 + alias + 출력 규칙 |
| `addScriptVersionWithAlias(scriptId, version, content, description, alias, activate)` | `Map` | 명시 버전 + description + 스크립트 단위 alias 변경 |
| `activateScriptVersion(scriptId, version)` | `Map` | 활성 버전 변경 |
| `updateScriptSettings(scriptId, maxConcurrentRuns, immediate, alias)` | `Map` | 실행 설정을 교체하고 스크립트 단위 alias 설정/삭제 |
| `updateScriptSettings(scriptId, maxConcurrentRuns, immediate, alias, duplicateRunPolicy)` | `Map` | 스크립트의 중복 요청 정책을 함께 설정. `null`이면 기존 정책 유지 |
| `listScripts()` | `List<Object>` | 전체 스크립트 목록 |
| `listScriptCatalog()` | `List<Object>` | Client 토큰 카탈로그: scriptId, alias, activeVersion, hasInputSchema |
| `getScriptInputs(scriptId)` / `getScriptInputs(scriptId, version)` | `Map` | Client 토큰으로 입력 정의 조회; 버전 생략 시 active 선택 |
| `updateScriptInputs(scriptId, version, inputSchema)` | `Map` | Publisher 토큰으로 버전의 입력 정의 교체 |
| `deleteScriptInputs(scriptId, version)` | `Map` | 버전·소스는 유지하고 입력 정의만 제거 |
| `registerScriptWithInputs(scriptId, content, inputSchema, activate)` | `Map` | 소스와 입력 정의 함께 등록; 전체 오버로드는 version, description, alias, outputRules도 지정 |
| `addScriptVersionWithInputs(scriptId, content, inputSchema, activate)` | `Map` | 입력 정의가 있는 버전 추가; 등록과 동일한 전체 오버로드 제공 |
| `listActiveScripts()` | `List<Object>` | 목록(각 스크립트 `versions[]`를 활성 버전만으로 축소) |
| `getScript(scriptId)` | `Map` | 스크립트 상세(versions/active/settings) |
| `getActiveScript(scriptId)` | `Map` | 상세(`versions[]`를 활성 버전만으로 축소) |
| `getScriptContent(scriptId)` | `String` | 활성 버전 소스 |
| `getScriptContent(scriptId, version)` | `String` | 특정 버전 소스 |
| `static outputRule(publishKey, pattern)` | `Map` | 출력 캡처 규칙 빌더(stdout 첫 매치, 그룹 1, 첫 task) |
| `static outputRule(publishKey, pattern, stream, captureGroup, taskIndex, maxCaptures)` | `Map` | 전체 지정형 규칙 빌더 — `taskIndex` 는 `SHELL()` 실행 순서로 task 지정(0 = 첫 번째); `maxCaptures` 가 캡처 knob(1 = 첫 매치만, 0 = 무제한, N = 최대 N개). §8.4 참고. taskIndex/반복 캡처는 TeeBox >= 1.18.0 필요 |

### 실행 / 추적 — §7·§8
| 메서드 | 반환 | 설명 |
|--------|------|------|
| `submitRun(scriptId, props)` | `Map`(`runId`) | 활성 버전 실행 제출(비동기, 202) |
| `submitRun(scriptId, version, props)` | `Map`(`runId`) | 버전 지정 제출 |
| `submitRun(scriptId, version, props, callbackUrl)` | `Map`(`runId`) | 제출 + run 종료 webhook 을 `callbackUrl` 로 POST 요청(서버에 webhook 활성화 + host allowlist 필요, 아니면 HTTP 400). §7.2 참고 |
| `submitRun(scriptId, version, props, callbackUrl, userId)` | `Map`(`runId`) | **제출자 id**(`userId`, null 허용)까지 받는 전체 형태. `X-TeeBox-User` 헤더로 전송되며 TeeBox 가 run 에 기록 — admin Runs 화면에 표시되고 run 상태/요약 응답에 `submittedBy` 로 반환됩니다. 표시/감사용이며 인증이 아닙니다. `runAndWait(..., timeoutMs, userId)` / `runAndStream(..., timeoutMs, userId)` 오버로드도 제출 시 함께 전달 |
| `submitRun(scriptId, version, props, callbackUrl, userId, previousRunId)` | `Map`(`runId`) | 같은 작업의 이전 실행 ID를 헤더로 전송. `runAndWait`, `runAndStream`도 `userId` 다음에 `previousRunId`를 받음 |
| `getRun(runId)` | `Map` | 전체 요약(`published`·`resultSummary` 포함) |
| `getRunStatus(runId)` | `Map` | 상태/타임스탬프만(가벼운 폴링용) |
| `getRunResult(runId)` | `Map` | 결과(`resultData` + 봉투 `result`). 스트림 결과면 redact된 디스크립터 |
| `getRunEnvelope(runId)` | `Map` | run 결과 봉투 — 항상 `{status, ok, value}` 한 모양(§7.3 케이스별 예시). `getRunResult(runId).get("result")` 와 동일 |
| `getRunTasksSummary(runId)` | `Map` | 태스크 상태별 개수 |
| `listScriptRuns(scriptId)` | `List<Object>` | 해당 스크립트의 실행 목록 |
| `getRunStdout(runId)` `[, maxTaskLines]` | `Map` | 캡처된 stdout: 스크립트 `PRINT`(`lines`/`lineCount`) **+ 병합된 `SHELL` 태스크 출력**(`taskLines`/`taskLineCount`, `taskLinesTruncated`, `taskCount`, `tasks`). RUNNING 중에도 조회. 선택 `maxTaskLines` 로 각 태스크 tail 캡(`<= 0` = 캡 없음; 기본 200) |
| `getRunStderr(runId)` `[, maxTaskLines]` | `Map` | 캡처된 stderr(동일 형태) |
| `getRunStdoutLines(runId)` | `List<String>` | 스크립트 `PRINT` stdout 줄 목록만 |
| `getRunStderrLines(runId)` | `List<String>` | 스크립트 `PRINT` stderr 줄 목록만 |
| `getRunTaskStdoutLines(runId)` `[, maxTaskLines]` | `List<String>` | 병합된 `SHELL` 태스크 stdout 줄 목록(`runId` 만으로) |
| `getRunTaskStderrLines(runId)` `[, maxTaskLines]` | `List<String>` | 병합된 `SHELL` 태스크 stderr 줄 목록 |
| `streamRunResult(runId, OutputStream)` | `long`(바이트) | `STREAM_FILE` 결과를 OutputStream으로 스트리밍(대용량용; 호출자가 stream을 닫음). 스트림 결과 아니면 `IOException`(409) |
| `cancelRun(runId)` | `Map`(상태) | 취소 요청(202 — 비동기). `waitForRunTerminal`로 `CANCELLED`(먼저 끝났으면 `COMPLETED`)까지 폴링. 없는 run → 404, 이미 터미널 → 409, 둘 다 `IOException`. TeeBox >= 1.16.0 필요 |
| `waitForRunTerminal(runId, timeoutMs)` | `Map`(상태) | 종료까지 클라이언트 측 폴링(50ms→1s 백오프). 초과 시 `IOException` |
| `runAndWait(scriptId, version, props, timeoutMs)` `[, userId]` | `Map`(결과) | 제출→대기→결과. 비-`COMPLETED`/타임아웃 시 `IOException`. 마지막 `userId`(null 허용) = `X-TeeBox-User` 제출자 id |
| `runAndStream(scriptId, version, props, OutputStream, timeoutMs)` `[, userId]` | `long`(바이트) | `STREAM_FILE` 스크립트 전용: 제출→대기→스트림 한 번에. submit 이후 실패는 `RunStreamException`(`getRunId()`로 runId 회수). 마지막 `userId`(null 허용) = `X-TeeBox-User` 제출자 id |
| `waitForPublished(runId, key, timeoutMs)` | `Object` | `published[key]` 가 나타날 때까지 폴링해 그 값 반환(§8) |
| `waitForPublishedCount(runId, key, minCount, timeoutMs)` | `List<Object>` | `published[key.count]` 가 `minCount` 에 도달할 때까지 폴링 후 `published[key.values]` 반환(§8.4). run 이 먼저 종료되거나 타임아웃 시 `IOException`. TeeBox >= 1.18.0 필요 |

### JSON 유틸 (선택)
| 메서드 | 반환 | 설명 |
|--------|------|------|
| `static TeeBoxClient.Json.parse(String)` | `Object` | JSON 문자열 → `Map`/`List`/`String`/`Double`/`Boolean`/`null` |
| `static TeeBoxClient.Json.write(Object)` | `String` | 값 → JSON 문자열(`Map`/`List`/`Number`/`Boolean` 등) |

```java
// JSON 유틸 사용 예 (내장 코덱이라 별도 라이브러리 불필요)
Object parsed = TeeBoxClient.Json.parse("{\"a\":1,\"b\":[2,3]}");
String json   = TeeBoxClient.Json.write(parsed);   // {"a":1,"b":[2,3]}
```

### 예외
| 예외 | 발생 |
|------|------|
| `IllegalArgumentException` | 필수 인자 누락 / 잘못된 `baseUrl` |
| `IOException` | HTTP 상태 불일치(메시지에 `메서드 경로 -> HTTP 코드: 본문`), 네트워크 오류, 대기 타임아웃, 비-`COMPLETED` 종료 |
| `RunStreamException`(extends `IOException`) | `runAndStream` 의 submit 이후 실패. `getRunId()` 제공 |
| `InterruptedException` | `runAndWait`/`waitForRunTerminal`/`waitForPublished` 가 `Thread.sleep` 중 인터럽트(단 `runAndStream` 은 `RunStreamException` 으로 감쌈) |

---

## 11. 엔드투엔드 예제 — 긴 작업 추적

```java
import com.flatide.teebox.client.TeeBoxClient;
import java.util.*;

TeeBoxClient teebox = new TeeBoxClient("http://teebox-host:18080");

// stdout 의 "JOB_ID=xxxx" 를 jobId 로 게시하는 출력 규칙
List<Map<String, Object>> rules = new ArrayList<Map<String, Object>>();
rules.add(TeeBoxClient.outputRule("jobId", "JOB_ID=(\\S+)"));

// 등록 + 활성화 (자동 버전)
teebox.registerScript("batch", batchSource, true, rules);

// 실행 제출 (비동기)
Map<String, Object> props = new LinkedHashMap<String, Object>();
props.put("target", "/data/in");
String runId = (String) teebox.submitRun("batch", props).get("runId");

try {
    // 실행 중간에 jobId 확보 (실행은 계속 진행)
    Object jobId = teebox.waitForPublished(runId, "jobId", 60000L);
    System.out.println("started job: " + jobId);

    // 최종 종료까지 대기
    Map<String, Object> status = teebox.waitForRunTerminal(runId, 600000L);
    if ("COMPLETED".equals(String.valueOf(status.get("status")))) {
        Map<String, Object> result = teebox.getRunResult(runId);
        System.out.println("result: " + result.get("resultData"));
    } else {
        System.out.println("run ended: " + status.get("status"));
    }
} catch (IOException e) {
    // HTTP/타임아웃 오류
} catch (InterruptedException e) {
    Thread.currentThread().interrupt();
}
```

---

## 12. 주의사항 요약

- **숫자는 `Double`** 로 들어옵니다. 정수 변환 필요.
- **버전 생략 실행 = 활성 버전** (최신 아님).
- 대기 헬퍼의 타임아웃은 **클라이언트 측**일 뿐, 서버 실행을 멈추지 않습니다. 같은 `runId` 로 재폴링하세요.
- **run 데이터에는 서버 측 수명이 있습니다**: 결과는 run 이 purge 될 때까지(기본 7일) 조회 가능하고, 캡처된 stdout/stderr 는 아카이브 시점(기본 24시간)에 마지막 50/20줄로 잘립니다. 1.15.1 미만 서버는 아카이브 시 결과 자체도 삭제했으므로 하루 안에 가져오세요.
- 스크립트/버전의 **삭제·복제·복구·실행 설정 변경**은 운영자 작업(publisher API / 관리 UI)으로, 이 클라이언트의 범위 밖입니다.
- 프로세스 중단(kill)은 클라이언트 범위 밖입니다 — TeeBox 관리 UI/`/api/admin/...` 또는 admin API 를 사용하세요.
- 파일을 직접 수정할 경우 **Java 7 호환**(람다/스트림/`java.time` 금지)을 유지하세요.

---

## 13. 알아두면 좋은 서버 동작 (access 로그 & 버전)

아래는 **서버 측** 동작으로 클라이언트 API는 아니지만, TeeBox 서버를 운영·연동할 때 유용합니다. (전체 운영은 `docs/OPERATIONS-GUIDE.ko.md` 참고.)

- **모든 API 호출이 서버에 access 로그로 남습니다** (1.3.0부터). 서버가 요청당 한 줄을 `access` 로거에 기록합니다 — method·path(+query)·client IP(`X-Forwarded-For` 우선)·응답 status·소요 ms — 예: `GET /api/client/runs/run-x/status from 10.0.0.9 -> 200 (3ms)`. 클라이언트 호출을 서버 로그와 대조할 때 유용합니다. 요청/응답 **본문은 로깅하지 않습니다**(API 토큰·스크립트 소스·대용량 페이로드가 섞일 수 있어서). 운영자는 `log4j2.xml`에서 독립적으로 조정/무음화할 수 있습니다(`<Logger name="access" level="WARN"/>`).
- **서버가 자신의 버전을 표시합니다** (1.3.0부터): 시작 배너(`TeeBox <version> listening on ...`), admin UI 상단(`TeeBox v<version>`), 그리고 `GET /api/admin/system`의 `teeboxVersion`(admin 토큰). 이는 **서버** 버전으로, 임베드하는 **클라이언트 jar** 버전(`teebox-client-<version>.jar`)과 별개입니다 — 둘은 독립적으로 버전이 매겨지며 일치할 필요가 없습니다.
