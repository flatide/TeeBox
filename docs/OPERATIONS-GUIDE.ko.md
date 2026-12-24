# TeeBox 운영 가이드

## 1. 배포

### 빌드

```bash
cd propertee-teebox && ./gradlew teeBoxZip
# -> build/distributions/propertee-teebox-dist.zip
```

`./gradlew check`는 JUnit 테스트와 관리 UI 스크립트 테스트(`jsTest`, Node 18 이상)를 실행한다.
`node`가 PATH에 없으면 `jsTest`는 경고를 남기고 건너뛴다.

### 설치

```bash
unzip propertee-teebox-dist.zip -d /opt/teebox
```

기본 GitHub 배포 zip에는 Java runtime이 포함되지 않는다. 배포 서버에서 Linux x86_64 Java 25 runtime archive를 별도로 받아 `/opt/teebox/runtime/` 아래에 풀어서 `runtime/bin/java`가 존재하도록 준비해야 한다.

디렉터리 구조:
```
/opt/teebox/
  bin/run-teebox.sh      # 실행 스크립트
  conf/teebox.properties # 설정 파일
  lib/propertee-teebox.jar
  runtime/bin/java       # 별도 설치한 Java 25 runtime
```

### 설정

`conf/teebox.properties`:
```properties
propertee.teebox.bind=127.0.0.1
propertee.teebox.port=18080
propertee.teebox.dataDir=/var/lib/teebox
propertee.teebox.maxRuns=64
```

| 속성 | 기본값 | 설명 |
|------|--------|------|
| `bind` | `127.0.0.1` | 바인드 주소 |
| `port` | `18080` | 리스닝 포트 |
| `dataDir` | (필수) | 데이터 디렉터리 (`runs`, `tasks`, `script-registry`, `users`) |
| `maxRuns` | `64` | 동시 실행 가능한 최대 run 수 |
| `shellHosts` | 비어 있음 | `SHELL_HOST`에서 사용할 수 있는 워커 이름 목록(쉼표로 구분) |
| `shellWorkerToken.<host>` | 없음 | 등록된 호스트마다 필수인 Bearer 토큰. 값은 서로 달라야 하며 빈 값은 허용되지 않음 |
| `shellWorkerTimeoutMs` | `30s` | 작업 대기 중에는 대상 호스트의 활동, 인수 후에는 해당 작업의 상태 보고를 기다리는 최대 시간 |
| `apiToken` | 없음 | client, publisher, admin API의 기본 Bearer 토큰 |
| `clientApiToken` | 없음 | `/api/client` 전용 토큰 |
| `publisherApiToken` | 없음 | `/api/publisher` 전용 토큰 |
| `adminApiToken` | 없음 | `/api/admin` 전용 토큰 |
| `adminUser` | 없음 | 관리 UI 부트스트랩 로그인: 사용자 명단이 비어 있을 때 이 관리자를 시드. 아래 "관리 UI 로그인" 참고 |
| `adminPassword` | 없음 | `adminUser` 의 초기 비밀번호(선택 — 미설정 시 해당 관리자의 첫 로그인 때 설정) |
| `streamRoots` | `dataDir` | `STREAM_FILE` 결과의 허용 루트 (`File.pathSeparator` 로 구분된 디렉토리 목록; Linux/macOS `:`, Windows `;`). 스트리밍 파일 경로는 이 중 하나의 하위로 canonicalize 되어야 함. §3 참고. |
| `webhookEnabled` | `false` | run 종료 webhook 전달 활성화(opt-in). 꺼져 있으면 `callback` 이 실린 submit 은 HTTP 400 으로 거절. §3 참고. |
| `webhookUrlAllowlist` | 없음 | 콜백 URL 의 **콤마 구분** `host[:port]` allowlist (활성화 시 필수 — 미설정이면 모든 콜백 거절). `host` 항목은 임의 포트 허용, `host:port` 는 정확히 일치. |
| `webhookTimeoutMs` | `10000` | webhook 전달 per-POST connect/read 타임아웃(ms). |

**duration / 보존 기간 설정**은 `teebox.properties` 또는 JVM `-D` 옵션으로 지정할 수 있습니다
(예: `JAVA_OPTS="-Dpropertee.teebox.runRetentionMs=48h"`). 빈 값이 아닌 `-D`가 파일보다
우선하며, 둘 다 없으면 기본값을 사용합니다. **변경 후 재시작이 필요**하며 실제 적용값은 기동
로그에 출력됩니다. 1.35.0까지의 구버전은 파일에 적힌 이 설정들을 무시했습니다.

| 속성 | 기본값 | 설명 |
|-----------------|--------|------|
| `propertee.teebox.runRetentionMs` | `24h` | run 종료 후 archive까지의 기간 |
| `propertee.teebox.runArchiveRetentionMs` | `7d` | run 종료 후 purge까지의 총기간 (archive 이후 추가 기간이 아님) |
| `propertee.teebox.maintenanceIntervalMs` | `1m` | 백그라운드 유지보수 주기 |
| `propertee.teebox.scriptRetentionMs` | `7d` | soft-delete 된 스크립트 보관 -> purge |
| `propertee.task.retentionMs` | `24h` | task 종료 후 archive까지의 기간 |
| `propertee.task.archiveRetentionMs` | `7d` | task 종료 후 purge까지의 총기간 |

duration 형식: 숫자만 쓰면 ms, suffix 는 `ms`, `s`, `m`, `h`, `d` (예: `500ms`, `30s`, `1m`, `24h`, `7d`).
음수 보존 기간은 해당 archive/purge 작업을 비활성화하고, `0`은 다음 스윕부터 처리 대상이
됩니다. `maintenanceIntervalMs`는 양수여야 합니다. 잘못된 형식이나 오버플로는 설정 이름을
명시한 기동 오류로 처리하며, 이때 archive에 의한 데이터 제거는 시작하지 않습니다.

Purge는 **archived인 run/task만 대상**입니다. 예를 들어 `runRetentionMs=-1`과
`runArchiveRetentionMs=30d`를 함께 설정하면 미아카이브 run은 30일 후 삭제되지 않고
계속 보존됩니다. 기존 archived 항목은 여전히 purge될 수 있으며, task 설정도 동일합니다.
디스크 용량 계획에 주의하세요. Webhook 활성화 시 run archive 또는 purge 중 하나라도
비활성화하면 재시작 시 중복 전송을 막기 위해 전달 기록(tombstone)도 계속 보존합니다.
그 외 tombstone 보존 기간은 `max(runRetentionMs, runArchiveRetentionMs)`에
`max(24h, 2 × maintenanceIntervalMs)`를 더하며, 곱셈·덧셈 모두 `Long.MAX_VALUE`에서
포화시킵니다. 이 여유는 archive와 후속 purge의 정상 주기 지연을 반영하지만, 무한한
유지보수 장애나 스케줄러 지연까지 보장하지 않으므로 수신자는 멱등 처리를 유지해야 합니다.

`propertee.teebox.logDir`(기본 `logs`)은 여전히 **JVM 시스템 프로퍼티 전용**입니다. §7 참고.

환경 변수:
- `PROPERTEE_TEEBOX_CONFIG` - 설정 파일 경로 (기본: `conf/teebox.properties`)
- `JAVA_HOME` - Java 설치 경로
- `JAVA_OPTS` - JVM 옵션 (`-Xmx`, `-D` 등). 시스템 프로퍼티는 설정 파일보다 우선

TeeBox 동작에 영향을 주는 JVM 설정 두 가지:

- **화면 없는 그리기(headless)** (1.44.0+). `THUMBNAIL`은 화면 없이 그립니다. `JAVA_OPTS`로
  `java.awt.headless`를 주지 않으면 TeeBox가 직접 `true`로 설정합니다. 이전 버전은 JDK의 판단에
  맡겼고, JDK는 서버를 시작한 셸의 `DISPLAY` 변수로 판단합니다 — 접속할 수 없는 `DISPLAY`가 설정된
  채로(X 포워딩 터미널 등) 시작하면 재시작할 때까지 모든 `THUMBNAIL`이
  `Could not initialize class java.awt.GraphicsEnvironment$LocalGE`로 실패합니다. 그런 버전에서는
  `DISPLAY` 없이 시작하거나 `JAVA_OPTS="-Djava.awt.headless=true"`를 주십시오.
- **스레드 스택 크기.** `-Xss`는 JVM 기본값(Linux x64에서 1 MB) 이상으로 두십시오. 스크립트는 함수
  호출을 64단계까지 겹칠 수 있는데(엔진 0.47.0, TeeBox 1.44.0+), 스택이 더 작으면 블록 안쪽 깊이
  쓰인 호출이 그 한계보다 먼저 Java 스택을 넘겨, run이 한계 메시지 대신 `Unknown error`로
  실패합니다.

### 관리 UI 로그인 (멀티유저)

`/admin` HTML UI 는 **API Bearer 토큰과 독립된** 쿠키/세션 로그인을 갖습니다:

- **명단이 없으면 완전 개방.** 사용자 명단이 없고(시드할 `adminUser` 도 없으면) 관리 UI 는
  로그인 없이 열립니다 — 폐쇄망 기본값입니다. client, publisher, admin API도 유효한 토큰이
  설정되지 않으면 인증 없이 접근할 수 있습니다. 신뢰 네트워크 밖에 공개하기 전에 접근 범위를 점검하세요.
- **명단** — `dataDir/users/users.json`, `{"username": ..., "role": "admin"|"monitor"|"user"}` JSON 배열.
  관리 UI(아래)에서 관리하거나 파일을 직접 편집합니다. 로그인 시마다 새로 읽으므로 수동 편집도
  재시작 없이 반영됩니다. `adminUser`(+선택 `adminPassword`)를 설정하면 명단이 비어 있을 때
  기동 시 관리자 1명이 시드됩니다.
- **세션 만료** — 마지막 활동이 서버에 전달된 후 **8시간**이 지나면 다시 로그인해야 합니다.
  페이지 이동이나 저장 시 서버 세션과 브라우저 쿠키가 함께 갱신됩니다. 저장하지 않고 편집하는
  동안에도 키 입력, 클릭, 마우스 휠 등의 활동을 페이지당 분당 최대 한 번 서버에 알립니다.
  자동 새로고침과 디버거 상태 조회만으로는 세션이 연장되지 않습니다.
- **비밀번호** — TeeBox가 관리하는 `dataDir/users/credentials.json` 에 PBKDF2 해시로 저장(평문
  미보관). 관리자가 사용자별로 선택합니다: 추가/초기화 시 **초기(임시) 비밀번호를 지정**(즉시
  기록 — 타인이 계정을 선점할 수 없음)하거나, 비워 두면 사용자가 **첫 로그인 때** 직접
  설정합니다(주의: 그 첫 로그인 전까지는 username 을 아는 누구든 계정을 선점할 수 있으니, 완전
  신뢰망이 아니라면 초기 비밀번호 지정을 권장). 로그인한 사용자는 우상단 **Password** 버튼
  (`/admin/password`)으로 본인 비밀번호를 변경할 수 있습니다 — 변경 시 그 사용자의 다른 세션은
  로그아웃됩니다. **`credentials.json` 이 손상되면 모든 UI 로그인이 거부**(fail-closed)되며,
  운영자가 파일을 복구하거나 의도적으로 삭제(= 전체 첫-로그인 재설정)할 때까지 유지됩니다.
- **사용자 관리 UI** — **admin** 으로 로그인하면 **Users** 메뉴(`/admin/users`)가 보입니다:
  사용자 추가(역할 `user`/`monitor`/`admin`, 초기 비밀번호 선택 지정), 역할 변경, 비밀번호 초기화(임시
  비밀번호 선택 지정), 삭제. 역할 변경·초기화·삭제는 대상 사용자의 **살아있는 세션을 즉시
  종료**시킵니다(재로그인 필요). **마지막 남은 admin 은 삭제/강등할 수 없습니다.** 메뉴와
  라우트는 명단 모드에서만 존재합니다 — 개방 모드에는 관리할 사용자가 없습니다.
- **로그인이 막는 것** — **`/admin` UI 전체**, GET 페이지 포함(로그인 페이지만 접근 가능).
  스크립트 소스와 run/task 출력이 미인증 클라이언트에 노출되지 않습니다. `user` 역할은 본인이
  등록한 스크립트만 수정/실행할 수 있고, run 의 kill/cancel 및 디버깅은 **본인이 TeeBox UI 에서
  직접 실행한 run 만** 가능합니다. 또한 본인 Version Source(저장 전 에디터 버퍼 포함)를
  디버깅할 수 있습니다. API 로 제출된 run(origin `api`)은 본인 스크립트의 run 이라도 UI 에서
  admin 전용입니다. `monitor` 는 읽기 전용으로 소유자와 무관하게 일반 스크립트와 Run/Task를
  조회할 수 있지만 실행·수정할 수 없고 Debug 메뉴, 디버그 세션, debug-origin Run/Task도 볼 수
  없습니다. `admin` 은 전부 가능하며 스크립트 상세 화면에서 owner를 다른 등록 사용자에게 이전할
  수 있습니다. 이전 즉시 기존 owner의 해당 스크립트 권한은 회수되고 새 owner의 권한이
  적용됩니다. 단, `monitor`에게 이전해도 monitor 역할의 읽기 전용 제한이 우선합니다. 서버 shutdown,
  owner 이전은 admin 전용입니다.
  `/api/*` 네임스페이스는 영향 없음(토큰 기반, 소유권 검사 없음).

### 실행

```bash
./bin/run-teebox.sh
```

기동이 실패하면 프로세스는 **종료 코드 1** 로 끝나고, 이유를 `teebox.log` 와 stderr 에
`Start failed: …` 한 줄로 남깁니다(1.45.0+; 이전에는 이유가 stderr 에만 남고, 경우에 따라
리스너 없이 백그라운드 작업만 하는 프로세스가 남았습니다). 서비스 관리자에서는 이 종료 코드로
실패를 판단하면 됩니다. 기동을 거절하는 대표적인 경우:

- 포트가 이미 사용 중(`BindException`) — 데이터 디렉터리를 건드리기 전에 확인하므로 아무것도
  바뀌지 않습니다. 같은 포트로 두 서버를 동시에 기동하는 경우는 §6 "알려진 제약" 참고.
- dataDir 의 하위 디렉터리를 서버 사용자가 나열하거나 탐색할 수 없음 — §6 "dataDir 구조" 참고.
- 삭제할 수 없는 레거시 `index.json` — §6 "dataDir 구조" 참고.

### 의존성

- Linux x86_64 Java 25 runtime (`runtime/bin/java`) 또는 시스템 Java 25+
- `setsid` (util-linux) - task process group 격리에 필요. Linux에 기본 포함
- 개발 시 형제 저장소 `../propertee2-java` 필요 (composite build; ProperTee v2 런타임)

---

## 2. API 구조

HTTP API에는 네 개의 네임스페이스가 있습니다. 워커 요청은 호스트별 전용 Bearer 토큰으로 인증합니다.

| 네임스페이스 | 경로 | 용도 |
|-------------|------|------|
| Client | `/api/client` | Run 제출 및 결과 조회 |
| Publisher | `/api/publisher` | 스크립트 등록 및 버전 관리 |
| Admin | `/api/admin` | 시스템 조회, run/task 상세, kill |
| Worker | `/api/worker/{host}` | 셸 작업 인수, 상태 및 결과 보고, 취소 요청 수신 |

Admin HTML UI: `/admin`

전체 API 스펙: `swagger.yaml` (OpenAPI 3.0)

---

## 3. 스크립트 실행 흐름

```
Publisher API로 스크립트 등록 -> Client API로 run 제출 -> TeeBox가 실행 -> 결과 조회
```

1. **스크립트 등록**: `POST /api/publisher/scripts` (body: `scriptId`, `content`, 선택 `version` — 공란이면 `"1"`, `"2"`, … 자동 증가 — 및 `activate`). 버전은 정규형 양의 정수만 허용하며 `v1`, `latest`, `0`, `01` 같은 label은 거부합니다. 삭제된 번호를 다시 쓰지 않도록 high-water mark를 메타데이터에 보존합니다. 기존 스크립트에 버전 추가는 `POST /api/publisher/scripts/{scriptId}/versions`
2. **버전 활성화**: `POST /api/publisher/scripts/{scriptId}/activate` (body: `{"version": "..."}`). 기존 스크립트에 추가된 버전은 자동 활성화되지 않음 — 활성화는 명시적 단계(스테이징/롤백 용도)이며, 버전 생략 실행은 최신이 아니라 **활성** 버전을 실행
3. **Run 제출**: `POST /api/client/scripts/{scriptId}/runs` (202 + `runId` 반환; 비동기)
4. **결과 폴링**: `GET /api/client/runs/{runId}` (요약), `.../status`, `.../result`

운영 권장 패턴:
- job submit 스크립트는 job id를 확보하면 바로 종료
- job status polling은 별도 짧은 스크립트로 분리하고 외부 스케줄러나 cron에서 주기 호출
- 하나의 ProperTee run 안에서 background job 후 장시간 `wait` 하거나 polling loop를 유지하는 패턴은 비권장

### TeeBox의 ProperTee import

`import util.file as file`은 `util.file`을 TeeBox `scriptId`로 해석하고 Entry 실행 전에
active 숫자 버전을 고정합니다. `import util.file.2 as file`은 정확히 `"2"` 버전을 고정합니다.
Import된 스크립트는 root 함수만 노출하며 top-level statement는 실행하지 않고, 전역은 비공개입니다.
Import된 스크립트도 다른 스크립트를 import할 수 있습니다(스펙 v0.47.0). 각 스크립트 버전은 한 run에
하나뿐이라 import하는 모든 스크립트가 함께 쓰며, 서로 순환해서 import하는 스크립트는 run의 첫
statement 전에 거부됩니다. Run 상태·요약·결과 응답의 `imports[]`에는 직접이든 다른 스크립트를
거치든 run이 import한 모든 스크립트의 `scriptId`, `version`, 소스 `sha256`이 한 번씩 기록되므로 active
버전이 바뀐 뒤에도 의존성 snapshot을 감사할 수 있습니다.

기존 비숫자 버전은 자동 migration하지 않습니다. 업그레이드 전에 버전 디렉터리·파일과
`script.json` 참조를 정규형 양의 정수로 수동 변경해야 합니다. 신규 등록·활성화·편집·삭제·실행
경로는 `v1` 같은 label을 거부합니다.

해당 스크립트마다 다음 순서로 offline migration합니다.

1. TeeBox를 중지하고 `<data-dir>/script-registry`를 백업합니다.
2. 기존 version label마다 32-bit signed integer 범위의 서로 다른 정규형 양의 정수를 배정합니다.
   `<data-dir>/script-registry/<scriptId>/versions/<old-label>.tee`를 `<number>.tee`로 변경합니다.
3. 해당 script의 `script.json`에서 모든 `versions[].version`과 `activeVersion`을 같은 숫자로
   변경합니다. source 내용은 그대로이고 파일/version 식별자만 바꿨다면 source hash는 변경하지 않습니다.
4. `lastAllocatedVersion`을 배정한 가장 큰 숫자 이상으로 설정해 이후 자동 저장이 migration했거나
   과거에 삭제한 번호를 재사용하지 않게 합니다.
5. TeeBox를 시작하고 신규 run을 받기 전에 active source와 version 목록을 확인합니다. Import를 포함한
   대표 script의 실행이 성공할 때까지 백업을 보관합니다.

과거 run record의 기존 version label은 그대로 남아도 됩니다. 이는 감사 기록이며 새 실행의 version
resolve에는 사용하지 않습니다.

### Run 제출자 식별 (`X-TeeBox-User`)

run 제출 시 선택적으로 **`X-TeeBox-User`** 요청 헤더로 제출자를 식별할 수 있습니다
(`TeeBoxClient` 실행 메서드의 마지막 `userId` 인자로 전달; `null` = 익명, 헤더 미전송).
TeeBox는 값을 정제(제어문자 제거, trim, 128자 제한)해 run에 `submittedBy` 로 기록합니다.
admin UI에서 제출한 run은 로그인한 운영자의 username이 같은 필드에 기록됩니다.

표시 위치:
- admin **Runs 목록** — 전용 **By** 컬럼 (익명 run은 대시)
- admin **run 상세 페이지** — **Submitted By** 필드
- run JSON — 상태/요약/결과 응답의 `submittedBy`

TeeBox는 제출 시점의 **호출자 IP**도 기록합니다 (`submittedFrom`; `X-Forwarded-For` 가 있으면 첫 홉,
없으면 소켓 피어 — access log와 동일한 해석). run 상세 페이지(**From (IP)**)와 admin run 상세 JSON에
표시되며, **client-facing run 응답에는 노출되지 않습니다**.

이 값은 **표시/감사용 메타데이터**입니다 — 호출자가 넣는 값이며 인증되지 않습니다.
인가 판단에 사용하지 마세요. API 접근 제어는 여전히 Bearer 토큰이 담당합니다.

각 run 은 **origin** 도 기록합니다 — `ui`(TeeBox 관리 UI 제출) 또는 `api`(클라이언트 API 제출).
admin Runs 목록에서 제출자 옆 태그로, run 상세 페이지의 Origin 필드로, run 상태/요약/결과
JSON 의 `origin` 으로 표시되며, 위의 user 역할 kill/cancel 권한 판정에 사용됩니다.

### Runs 목록 필터 (admin UI)

`/admin/runs` 목록은 서버측 필터링을 지원합니다:
- **Include instant** 체크박스 — **기본 해제 = `immediate=true` 스크립트의 run("instant run")을 숨김**
  (고빈도 실행이 목록을 뒤덮는 것을 방지). 체크하면 포함되며, instant run 행에는 `instant` 태그가 붙습니다.
- **검색창** — 스크립트명 또는 run ID의 대소문자 무시 부분일치.
- **Status** 셀렉트·페이지네이션과 자유롭게 조합됩니다.

`GET /api/admin/runs` 도 같은 필터를 받습니다: `instant=exclude|only` (미지정 = 전체),
`q=<substring>`, 그리고 기존 `status`/`offset`/`limit`.

### 스크립트 목록 검색 (admin UI)

`/admin/scripts` 의 검색창은 Script ID 또는 Alias 의 대소문자 무시 부분일치로 목록을 좁힙니다.
등록된 스크립트와 삭제된 스크립트(복원 대기) 모두에 적용되며, 제목의 개수는 `(보이는 수 of 전체)`
로 바뀝니다. 일치하는 스크립트가 없으면 "No matching scripts" 를 표시하고, 삭제된 스크립트 중
일치하는 것이 없으면 그 카드를 숨깁니다. 페이지에 있는 목록을 브라우저에서 거르므로 서버에 따로
요청하지 않습니다. 검색어는 주소의 `?q=` 에 남아, 새로 고침하거나 스크립트 상세에서 뒤로 와도
같은 목록이 보이고 `/admin/scripts?q=calc` 같은 링크로 공유할 수 있습니다.

### 스크립트 소스 저장 (admin UI)

스크립트 상세의 **Save** (에디터에 열린 버전 덮어쓰기)와 Inputs 카드의 **Save inputs** 는 페이지를
다시 읽지 않고 저장합니다. 에디터의 내용·커서·실행 취소 기록과 스크롤 위치가 그대로이고, 결과는
화면 오른쪽 아래에 "Saved version N." 으로 잠시 표시됩니다. Versions 표의 Description·SHA-256 과
Updated 시각도 함께 바뀝니다. 저장이 거부되면(문법 오류, 권한, 로그인 만료 등) 이유를 빨간 알림으로
표시하고 에디터 내용은 그대로 남습니다. 로그인이 만료된 경우 다른 탭에서 다시 로그인한 뒤 다시
저장하면 됩니다. **Save as new version** 과 **Debug** 는 다른 버전·페이지로 가므로 지금처럼
페이지를 이동합니다. 저장되는 내용은 일반 폼 제출과 같은 바이트(줄바꿈 CRLF)라 SHA-256 도 같습니다.

### 스크립트 에디터 키 (admin UI)

스크립트 에디터(스크립트 상세와 디버그 화면)는 다음 키를 모든 운영체제에서 같게 처리합니다.

- **Home** 은 그 줄의 첫 글자(들여쓰기 뒤)로, 한 번 더 누르면 줄 맨 앞으로 갑니다. **End** 는 줄
  끝으로 갑니다. Ctrl(또는 Cmd)과 함께 누르면 소스 전체의 처음/끝으로 가고, Shift 를 함께 누르면
  선택 영역이 늘어납니다. 에디터가 읽기 전용일 때도 동작합니다. (macOS 에서는 이 키가 커서는 그대로
  두고 화면만 스크롤했습니다.)
- **Delete** 는 커서 뒤의 글자나 선택 영역을 지웁니다.
- **Insert** 는 겹쳐쓰기 모드를 켜고 끕니다. 겹쳐쓰기 모드에서는 오른쪽 위에 **OVR** 표시가 나오고
  커서가 노란색이 되며, 입력한 글자가 커서 뒤의 글자를 바꿉니다. 줄 끝이거나 선택 영역이 있으면
  그냥 입력됩니다. 입력기(한글 등 IME)로 입력한 글자는 겹쳐쓰기 모드에서도 끼워 넣어집니다.
  macOS에서도 PC 키보드의 Insert 키로 동작합니다(macOS는 이 키를 Help 키로 인식합니다). Apple
  키보드에는 Insert 키가 없습니다.
- **Tab** 은 들여쓰고 **Shift+Tab** 은 내어씁니다. 여러 줄을 선택했으면 그 줄마다 적용되고(빈 줄은
  그대로 둡니다) 줄들이 선택된 채로 남아 다시 누를 수 있습니다. 그렇지 않으면 Tab 은 공백 네 칸을
  입력하고 Shift+Tab 은 커서가 있는 줄을 내어씁니다. Shift+Tab 은 공백을 최대 네 칸, 또는 탭 하나를
  지웁니다.
- **Ctrl+/**(또는 **Cmd+/**)는 선택한 줄을, 선택이 없으면 커서가 있는 줄을 `//` 주석으로 만듭니다.
  비어 있지 않은 줄이 모두 이미 `//` 주석이면 반대로 주석을 풀고, 아니면 비어 있지 않은 줄마다 그
  줄들 가운데 가장 얕은 들여쓰기 위치에 `// ` 를 붙입니다.
- **Shift+Alt+F**(Mac 에서는 **Shift+Option+F**)는 코드를 정리합니다. 선택한 줄을, 선택이 없으면
  소스 전체를 블록 깊이에 맞춰 한 단계에 공백 네 칸씩 다시 들여쓰고 줄 끝 공백을 지웁니다. 블록은
  `then` / `do` 에서 열리고 `end` 에서 닫히며, `else`, `elseif`, `monitor` 는 그 블록과 같은 깊이에
  놓입니다. 여러 줄에 걸친 괄호 안의 줄은 한 단계 더 들어갑니다. 줄 안의 내용(단어 사이 띄어쓰기
  등)은 바꾸지 않고, 앞 줄에서 이어지는 문자열이나 `/* */` 주석의 줄도 그대로 둡니다. 선택한 줄은
  소스 전체에서의 위치에 맞게 들여씁니다. 수천 줄짜리 소스에서는 1~2초가 걸립니다. 브라우저가 실행
  취소 기록을 줄 단위로 남기기 때문입니다.
- **실행 취소**는 Ctrl+Z(또는 Cmd+Z), **다시 실행**은 Ctrl+Y, Ctrl+Shift+Z 또는 Cmd+Shift+Z 입니다.
  에디터가 직접 하는 편집(Tab / Shift+Tab, Enter 뒤 자동 들여쓰기, Ctrl+/ 주석 전환, 코드 정리,
  겹쳐쓰기, Delete, 함수 참조의 **Insert …()**)도 입력과 마찬가지로 한 단계씩 취소되며, 여러 줄을
  한 번에 바꾼 것도 한 단계입니다. 이 기록은 브라우저의
  것이라 **Save**(페이지 이동 없는 저장) 뒤에도 남지만 새로고침하면 사라집니다. 또 페이지 전체가 함께
  쓰므로, 에디터의 편집을 모두 취소한 뒤 더 취소하면 같은 페이지의 다른 입력란(Description 등)에서
  입력한 내용이 취소되고 커서도 그곳으로 옮겨 갑니다.

### 디버그 화면 배치 (admin UI)

디버그 화면에서 **Output** 과 **Debug State** 사이의 막대를 끌면 두 패널의 폭을 나눌 수 있습니다
(Tab 으로 막대에 포커스를 두고 좌우 화살표 키로도 움직입니다). 막대를 더블클릭하면 기본 2 : 1 로
돌아갑니다. Output 은 최소 240px, Debug State 는 최소 280px 를 유지합니다. 나눈 폭은 브라우저가
기억하므로 새로고침이나 **Restart**(새 디버그 페이지로 이동)를 해도 유지됩니다. 사용자별이 아니라
브라우저별로 기억합니다. 창 폭이 850px 보다 좁으면 두 패널이 위아래로 놓이고 막대는 숨겨집니다.
Locals·Globals·Function Returns 의 변수명은 한 줄로 표시되고 값 쪽이 줄바꿈됩니다. 이름이 아주 길면
패널이 가로로 스크롤되니, 막대로 Debug State 를 넓혀 보면 됩니다.

### 스크립트 입력 정의

스크립트 상세의 **Inputs** 카드에서 선택한 버전의 Props를 정의합니다. **Add parameter**로 행을
추가하고 이름·타입·필수 여부·설명과 **Default (JSON)**을 편집합니다. 기본값 칸을 비우면 해당
default를 지정하지 않거나 제거합니다.
빈 문자열은 `""`, 문자열은 `"hello"`처럼 쓰며 `0`, `false`, `null`, `[1,2]`, `{"enabled":true}` 등
JSON 값도 지정할 수 있습니다. 선택값·중첩 스키마 정의와 필드 편집기가 정확히 보존할 수 없는
고정밀 숫자는 **JSON Schema (advanced)**에서 편집합니다. 고정밀 기본값을 반올림하여 저장하지 않습니다.
잘못된 JSON은 칸을 벗어나거나 저장할 때 표시되며, 고치거나 비울 때까지 저장을 막습니다. 선택한 타입과
JSON 타입이 다른 기본값(예: string 입력의 `123`)은 힌트를 표시하지만 그대로 저장됩니다.
마지막 parameter를 제거하면 정의도 제거됩니다. 단, JSON Schema에 다른 키워드가 있으면 정의를
유지합니다. JSON Schema 내용을 비워도 정의가 제거됩니다.
**Save inputs**는 메타데이터만 저장합니다. 소스의 **Save**와 **Save as new version**도 현재 정의를
함께 저장하며, 스크립트 복제 시 모든 버전의 정의를 복사합니다. Admin과 소유자는 수정할 수 있고,
monitor와 다른 사용자는 조회만 할 수 있습니다.

정의는 선택 사항이며 버전별로 기존 `script.json`에 저장합니다(새 index/주기 I/O 없음).
Client 토큰으로 `GET /api/client/scripts`에서 목록을 찾고,
`GET /api/client/scripts/{scriptId}/inputs?version=1`로 정의를 조회합니다.
버전 생략 시 최신이 아닌 **active 버전**을 선택합니다. Publisher 토큰은
`/api/publisher/scripts/{scriptId}/versions/{version}/inputs`의 GET/PUT/DELETE 또는
버전 등록의 `inputSchema`를 사용합니다.

설명용 메타데이터이므로 실행 시 필수값·타입 검증이나 기본값 주입은 하지 않습니다(Debug도 동일).
Run/Debug Props도 자동으로 채우지 않습니다. **JSON Schema** 편집기를 비우면 전체 정의 제거를,
`{}`는 제약 없는 정의를 뜻합니다. 정의·기본값·예제는 Client 토큰으로도
조회되므로 비밀값을 넣지 마세요. 자세한 예시는 [클라이언트 가이드](TEEBOX-CLIENT-GUIDE.ko.md)를 참고하세요.

### 스크립트별 동시 실행 제어

> **참고:** 두 가지 별개의 동시 실행 제한이 있습니다:
> - **글로벌 제한** (서버 설정 `propertee.teebox.maxRuns`): 전체 스크립트의 총 동시 실행 수. 글로벌 스레드 풀이 관리합니다.
> - **스크립트별 제한** (스크립트 설정 `maxConcurrentRuns`): 특정 스크립트의 최대 동시 실행 수. 글로벌 제한과 독립적으로 적용됩니다.
>
> Immediate 스크립트는 글로벌 스레드 풀 큐를 완전히 우회하지만 (별도 무제한 스레드 풀 사용), 스크립트 자체의 동시 실행 제한은 적용됩니다.

스크립트별로 실행 설정을 구성할 수 있습니다:

- **maxConcurrentRuns**: 해당 스크립트의 최대 동시 실행 수 (0 = 무제한, 글로벌 제한 사용)
- **immediate**: true로 설정하면 글로벌 큐를 우회하여 별도 스레드 풀에서 실행. 스크립트별 동시 실행 한도(`maxConcurrentRuns`)는 동일하게 적용됩니다.
- **duplicateRunPolicy**는 클라이언트가 `X-TeeBox-Previous-Run-Id`로 지정한 실행이 아직 진행 중일 때 적용됩니다. 기본값 `reject`는 새 요청에 HTTP 409를 반환합니다. `cancel`은 지정한 실행에 취소를 요청하고 종료된 뒤 새 실행을 시작합니다. 지정한 ID가 없거나 보관 기간이 지나 삭제된 경우 두 정책 모두 새 요청을 독립 실행으로 접수합니다. 설정을 갱신할 때 이 필드를 생략하면 기존 정책을 유지합니다.

`immediate` 설정은 글로벌 큐만 우회하며 스크립트별 동시 실행 한도는 동일하게 적용됩니다. `immediate` 플래그는 사용할 executor만 결정하며, 동시 실행 제한 적용 여부에는 영향을 주지 않습니다.

| 설정 | Executor | 동시 실행 제한 |
|------|----------|----------------|
| `immediate=true, maxConcurrentRuns=0` | Immediate executor | 무제한 |
| `immediate=true, maxConcurrentRuns=3` | Immediate executor | 3개 초과 시 PENDING |
| `immediate=false, maxConcurrentRuns=3` | Global executor | 3개 초과 시 PENDING |
| `immediate=false, maxConcurrentRuns=0` | Global executor | 무제한 (글로벌 풀 제한) |

Admin UI (스크립트 상세 → Execution Settings) 또는 REST API로 설정:

```bash
# 최대 3개 동시 실행 설정
curl -X PUT http://host:18080/api/publisher/scripts/my-script/settings \
  -H 'Content-Type: application/json' \
  -d '{"maxConcurrentRuns": 3, "immediate": false, "duplicateRunPolicy": "reject"}'
```

중복 처리 정책만 바꾸려면 같은 주소로 `{"duplicateRunPolicy":"cancel"}`을 보내면 됩니다. 스크립트의 동시 실행 한도와 즉시 실행 설정은 유지됩니다.

스크립트별 제한 초과 시 새 run은 PENDING 상태로 대기하며, 이전 run 완료 시 자동으로 다음 run이 실행됩니다.

### Run 상태 생명 주기

Run은 다음 상태를 거칩니다:

| 상태 | 의미 |
|------|------|
| QUEUED | 글로벌 스레드 풀 큐에서 worker 대기 중 |
| PENDING | 스크립트별 실행 슬롯 또는 이전 실행의 종료를 기다리는 중 |
| RUNNING | 실행 중 |
| COMPLETED | 성공 완료 |
| FAILED | 에러로 종료 |
| SERVER_RESTARTED | 서버 재시작으로 중단됨 |

**일반적인 전이:**
- `QUEUED → RUNNING → COMPLETED/FAILED` — 정상 흐름
- `PENDING → QUEUED → RUNNING → COMPLETED/FAILED` — 스크립트 한도로 대기한 경우
- `RUNNING → SERVER_RESTARTED` — 실행 중 서버가 강제 종료된 경우

Dashboard의 Active Runs 섹션에는 QUEUED + PENDING + RUNNING이 표시됩니다. 상단 바의 "queued" 카운터는 QUEUED + PENDING 합산입니다.

### 태스크 출력 캡처

TeeBox는 태스크의 stdout/stderr에서 정규식 패턴을 감시하고 매치된 값을 run 메타데이터에 publish합니다. 스크립트 버전별로 output rule을 설정합니다.

**출력 규칙이 있는 스크립트 등록:**

```bash
curl -X POST http://host:18080/api/publisher/scripts \
  -H 'Content-Type: application/json' \
  -d '{
    "scriptId": "deploy",
    "version": "1",
    "content": "result = SHELL(\"./deploy.sh\")",
    "activate": true,
    "outputRules": [{
      "stream": "stdout",
      "pattern": "Job <(\\d+)> is submitted",
      "captureGroup": 1,
      "publishKey": "jobId",
      "maxCaptures": 1
    }]
  }'
```

**캡처된 값 조회:**

```bash
curl http://host:18080/api/client/runs/{runId}
# 응답에 포함: "published": {"jobId": "12345", "jobId.detectedAt": 1712345678000}
```

Admin UI의 스크립트 상세 페이지에서도 규칙을 설정할 수 있습니다.

**동작 방식:**
- 기본은 run에서 생성된 첫 번째 태스크만 감시 (보조 태스크의 오탐 방지). 규칙의 `taskIndex` 로 run 내 `SHELL()` 실행 순서 기준 태스크를 지정 — `0`(기본) = 첫 번째, `1` = 두 번째, … 스크립트 수정 불필요 (순서는 순차 SHELL 호출에서만 결정적; `multi`/`thread` 병렬 SHELL 은 스케줄링 순서)
- 태스크의 stdout.log 파일을 증분 읽기
- 설정 가능한 캡처 그룹으로 라인별 매칭
- `maxCaptures`(1.18.0+)가 유일한 캡처 knob: `1`(기본) = 첫 매치만, `0` = 무제한(태스크 종료까지 전부), `N` = 최대 N개. 모든 키는 `key`(최신 값), `key.values`(캡처 리스트), `key.count`, `key.detectedAt`(마지막 캡처 시각)으로 게시. 1.18 이전의 `firstOnly` boolean 은 deprecated 별칭으로 계속 허용(`true` → 1, maxCaptures 없는 `false` → 0)
- 캡처된 값은 즉시 저장되며 API와 Admin UI에서 확인 가능

### 대용량 결과 스트리밍 (STREAM_FILE)

6MB JSON 같은 큰 파일을 `READ_LINES` + `JOIN` + `JSON_PARSE` + `return` 으로 엔진에 읽어 리턴하면 전체 페이로드가 스크립트 엔진 힙에 여러 번 복제되고(이후 버퍼링된 JSON 응답에도 다시) 메모리·속도 문제가 생깁니다. 대신 스크립트가 파일을 참조하는 작은 **스트림 디스크립터**만 리턴하면, TeeBox 가 그 파일을 **응답으로 직접 스트리밍**(파싱·전체 버퍼링 없음, O(1) 힙)합니다.

**스크립트에서** — 파일을 머터리얼라이즈하지 말고 `STREAM_FILE(path[, contentType])` 리턴:

```
return STREAM_FILE("/var/lib/teebox/exports/report.json", "application/json")
```

**결과 받기:**

```bash
RUN_ID=...   # 제출 + 종료까지 폴링 후

# 일반 /result 는 경로가 가려진(redact) 디스크립터를 돌려줌(서버 경로 비노출)
curl http://host:18080/api/client/runs/$RUN_ID/result
# → { ..., "stream": true, "resultData": {"stream": true, "contentType": "application/json", "size": 7568901} }

# /result-stream 은 원본 바이트를 그대로 스트리밍 (Content-Type=디스크립터, Content-Length=size)
curl -s -o report.json http://host:18080/api/client/runs/$RUN_ID/result-stream
#   - 스트림 결과가 아니거나 파일이 없으면 HTTP 409
```

임베더블 클라이언트는 `streamRunResult(runId, OutputStream)` 와 한 번에 처리하는 `runAndStream(...)` 을 제공합니다.

**보안 — 허용 루트(반드시 이해):**
- 스트리밍 경로는 설정된 `propertee.teebox.streamRoots`(기본 `dataDir`) 중 하나의 하위로 canonicalize 되어야 합니다. 밖이면 스크립트가 명확한 에러로 실패합니다. `STREAM_FILE` 호출 시점과 스트리밍 직전 두 번 검증(TOCTOU 방지).
- `STREAM_FILE` 은 파일 바이트를 API 클라이언트에 노출하므로, `streamRoots` 는 **필요한 최소 디렉토리만** 지정하세요 — 임의 파일 유출을 막는 유일한 경계입니다.

```properties
# exports 디렉토리(+ 공유 마운트)에서만 스트리밍 허용
propertee.teebox.streamRoots=/var/lib/teebox/exports:/mnt/shared
```

**라이프사이클(참조만):** 디스크립터는 경로만 참조하며 TeeBox 가 파일을 복사·소유하지 않습니다. 파일은 결과 조회 전까지 존재해야 합니다. 디스크립터 자체는 다른 run 결과처럼 아카이브를 넘어 유지되므로(1.15.1+ — 이전 버전은 24h 후 아카이브 시 삭제) 스트림 결과는 **참조 파일이 존재하는 한 run 이 purge 될 때까지** 조회 가능합니다.

### Run 종료 Webhook (callback)

폴링 대신, 클라이언트가 **run 종료 시 TeeBox 가 통지를 POST** 하도록 요청할 수 있습니다. 재시도는 TeeBox 가 책임집니다: run 은 즉시 종료(슬롯 반납)되고, 전달은 디스크 outbox 에서 성공 또는 포기까지 내구적으로 재시도되므로 — 수신 서버가 잠깐 다운돼도 복구 후 콜백을 받습니다. `webhookEnabled=true` + `webhookUrlAllowlist` 로 opt-in.

`callback` 을 실어 제출(webhook 이 꺼져 있거나 URL host 가 allowlist 에 없으면 HTTP 400 거절):

```bash
curl -X POST http://host:18080/api/client/scripts/nightly_export/runs \
  -H 'Content-Type: application/json' \
  -d '{ "props": {}, "callback": { "url": "https://app.internal/teebox/callback" } }'
# -> 202 Accepted (run 은 큐잉되고, 종료 시 콜백 발사)
```

run 이 terminal 에 도달하면 TeeBox 가 해당 URL 로 JSON **SUMMARY** 를 POST:

```json
{ "event": "run.terminal", "runId": "...", "scriptId": "nightly_export", "version": "3",
  "status": "COMPLETED", "endedAt": 1750900000000,
  "errorMessage": null, "resultSummary": "...", "published": { } }
```
헤더: `X-TeeBox-Event: run.terminal`, `X-TeeBox-Delivery: <runId>`.

**전달 보증:**
- **at-least-once** — 수신자는 `X-TeeBox-Delivery`(runId) 키로 **멱등** 처리해야 함. 2xx ack 유실 시 재-POST.
- **재시도** — 비-2xx/전송 실패는 지수 backoff(base 5s, cap 10m)로 최대 12회 재시도 후 **DEAD**(더 이상 시도 안 함).
- **재시작 안전** — outbox 는 `${dataDir}/webhooks/` 에 영속. TeeBox 재시작 후 PENDING 전달 재개, reconcile 이 콜백을 못 받은 최근 terminal run(`SERVER_RESTARTED` 포함)을 재enqueue.
- **`status`** 는 run 의 terminal 상태(`COMPLETED`/`FAILED`/`SERVER_RESTARTED`) — 수신자에서 분기.

**보안(allowlist 가 경계):**
- TeeBox 가 임의 URL 로 POST 하므로 콜백 host 는 **반드시** `webhookUrlAllowlist`(콤마 구분 `host[:port]`)에 있어야 함. scheme 는 `http`/`https`. host 는 submit 시점 + 매 전달 직전 재검증 — allowlist 가 바뀌면 진행 중이던 비허용 host 전달은 즉시 종료(DEAD).

```properties
propertee.teebox.webhookEnabled=true
propertee.teebox.webhookUrlAllowlist=app.internal,app.internal:8443
```

> MVP 범위: payload 는 SUMMARY 고정. HMAC 서명·사용자 인증 헤더·per-script 기본 콜백은 아직 미구현. 더 엄격히 하려면 수신자가 동작 전 `GET /api/client/runs/{runId}` 로 runId 를 재확인하세요.

### 스크립트 삭제

스크립트는 soft-delete 방식으로 삭제되며 보존 기간 후 영구 삭제됩니다:

1. **삭제** (Admin UI "Delete" 또는 `DELETE /api/publisher/scripts/{id}`):
   - `deletedAt = now` 로 표시
   - 일반 목록에서 숨김
   - 실행 불가 (resolve 실패)
   - "Deleted Scripts" 섹션에 표시됨

2. **보존 기간** (기본 7일, `propertee.teebox.scriptRetentionMs` 로 설정):
   - 스크립트 데이터는 디스크에 유지
   - 이 기간 동안 복원 가능

3. **복원** (Admin UI "Restore" 또는 `POST /api/publisher/scripts/{id}/restore`):
   - `deletedAt` 초기화
   - 스크립트 활성화

4. **영구 삭제** (자동):
   - 백그라운드 maintenance (60초마다)가 보존 기간 경과한 스크립트를 영구 제거
   - 스크립트 디렉터리와 모든 버전 삭제

### 버전 삭제

개별 버전은 hard delete 됩니다 — Versions 테이블의 비활성 행 **Delete** 버튼, 또는
`DELETE /api/publisher/scripts/{id}/versions/{version}`:

- **active 버전은 보호됨** — 먼저 다른 버전을 활성화해야 합니다 (버전 지정 없는 클라이언트
  run의 대상이 사라지는 것 방지).
- 스크립트 삭제와 달리 soft-delete/복원 창이 없습니다: 버전 메타데이터와 저장된 내용이 즉시
  제거됩니다 (UI에서는 확인 대화상자를 거침).
- 삭제된 버전을 지정한 run 제출은 거부되며, active 버전 실행에는 영향이 없습니다.

### 스크립트 복제 (지원되는 "rename" 경로)

TeeBox는 의도적으로 in-place rename을 제공하지 않습니다 — 호출 계약(클라이언트가 스크립트
id로 제출)이 깨지고 실행 중 run과 경합하기 때문입니다. 이름을 바꾸려면 복제하세요:

1. **복제** — 스크립트 상세 페이지 하단의 **Duplicate Script** 카드, 또는
   `POST /api/publisher/scripts/{id}/duplicate` (`{"newScriptId": "..."}`). 모든 버전
   (내용 + 설명/sha256/output rules), 스크립트 alias, active 버전 선택, 실행 설정을 복사하며,
   복제본은 즉시 실행 가능합니다. Admin UI에서는 복제한 사용자가 복제본의 owner가 됩니다.
2. **호출자를 새 id로 전환.**
3. **트래픽이 옮겨진 뒤 구 스크립트 삭제.** run 히스토리는 원본에 남습니다 — 과거 run은
   옛 스크립트 id를 유지합니다.

대상 id 충돌, 미존재 소스, soft-delete된 소스는 명시적 에러로 거부됩니다.

---

## 4. 프로세스 관리

### Task 실행 구조

`SHELL()`은 기본적으로 TeeBox 호스트에서 실행됩니다. Unix에서 로컬 명령의 프로세스 구조는 다음과 같습니다.

```
TeeBox (Java)
  └── [setsid] /bin/sh -c …  (teebox-task)   ← task 의 PID, process group 리더
        └── /bin/sh command.sh               ← 명령을 실행하는 shell ($$)
              └── user command
```

- Linux/macOS에서는 `UnixTaskRunner`가 `/bin/sh` 기반으로 task를 실행
- task 의 프로세스(`teebox-task`)는 명령을 **별도의 shell** 로 실행하고, 그 shell 의 종료 상태를
  task 의 종료 코드로 기록합니다(1.45.0+). 명령 안의 `exit`, `exec`, `set -e` 에 의한 종료,
  파싱할 수 없는 줄은 명령의 shell 만 끝내므로 종료 코드가 남습니다. 시그널로 끝나면 128+시그널
  번호입니다. task 디렉터리의 `command.sh` 에는 주어진 명령만 들어 있습니다.
- task 의 프로세스는 TERM/INT/HUP 를 무시하고 명령의 shell 이 끝날 때까지 기다립니다. 종료 코드
  없이 프로세스가 사라지면 task 는 `lost` 로 기록되며, 출력은 그대로 남습니다.
- `setsid`가 있으면 별도 process group 격리를 시도
- Windows는 실제 외부 실행 대신 simulated task runner 사용
- task 엔진 하나를 **모든 동시 run이 공유**하며 수명은 서버가 소유합니다: run이 끝나도 엔진을
  닫지 않으므로(run마다 non-closing view 제공), 무관한 run의 종료가 다른 run의 진행 중
  `SHELL()` task에 영향을 주지 않습니다.

### 다른 호스트에서 SHELL 실행

Unix 워커가 코디네이터의 기존 HTTP 포트에 접속합니다. 워커 호스트에 수신 포트를 열 필요는 없습니다. 원격 실행은 기본적으로 꺼져 있습니다. 코디네이터의 `conf/teebox.properties`에 허용할 워커 이름을 등록하고 호스트마다 서로 다른 비어 있지 않은 토큰을 설정하세요.

```properties
propertee.teebox.shellHosts=node1,node2
propertee.teebox.shellWorkerToken.node1=<unique-secret-for-node1>
propertee.teebox.shellWorkerToken.node2=<unique-secret-for-node2>
propertee.teebox.shellWorkerTimeoutMs=30s
```

TeeBox는 기본적으로 루프백에서만 연결을 받습니다. HTTPS 리버스 프록시로 워커 API를 제공하는 구성을 권장합니다. 내부망 인터페이스에 직접 바인딩할 수도 있습니다. 포트를 개방할 때는 접근 가능한 네트워크를 제한하고 관리 UI와 client, publisher, admin API에도 인증을 설정하세요.

각 Unix 워커에 현재 TeeBox 번들과 Java 25를 설치하세요. 기존 파일 기반 워커는 교체해야 합니다. 코디네이터의 `dataDir`와 워커의 `java.io.tmpdir`는 각각 로컬 디스크에 둡니다. UID가 서로 달라도 되고 tasks 디렉터리를 공유할 필요가 없습니다. 명령 자체가 NFS의 파일을 사용하면 해당 명령은 여전히 NFS 지연의 영향을 받습니다.

워커 서비스의 환경 변수 `TEEBOX_SHELL_WORKER_TOKEN`에 해당 호스트의 토큰을 지정하고 일반 사용자로 워커를 포그라운드에서 실행하세요. 첫 번째 인수는 코디네이터 URL(프록시 사용 시 HTTPS 주소), 두 번째는 등록한 호스트 이름입니다. 세 번째 인수로 최대 동시 실행 수를 지정할 수 있습니다(기본 4).

```sh
bin/run-shell-worker.sh http://teebox.internal:18080 node1
```

```propertee
SHELL("hostname", SHELL_HOST("node1"))
SHELL(SHELL_HOST("node1", {"cwd":"/shared/work", "env":{"LABEL":"test"}, "timeout":5000}), "hostname")
```

워커는 `SHELL_HOST`로 지정합니다. 일반 옵션 맵의 `host` 키는 무시됩니다. TeeBox는 `env.TEEBOX_SHELL_HOST`와 `env.TEEBOX_SHELL_CWD`를 내부 전달용으로 예약하고 실행 전에 제거합니다. `cwd`는 워커에 있는 절대 경로를 지정합니다. TeeBox 서버에서는 이 경로를 조회하지 않습니다. 생략하면 워커의 기본 작업 디렉터리를 사용합니다. 명령은 워커의 환경을 상속하고 명시한 `env` 값을 적용합니다. 기존 명령 검사 규칙이 적용되며, 명령에 경로를 명시하면 워커에서 실행 파일의 존재 여부를 확인합니다. 반환값과 출력 규칙은 로컬 실행과 같습니다.

워커는 토큰이 의도치 않게 상속되지 않도록 자식 프로세스의 환경에서 `TEEBOX_SHELL_WORKER_TOKEN`을 제거합니다. 명령은 워커와 같은 UID로 실행되어 운영체제 권한을 공유합니다. 신뢰하는 스크립트만 실행하고 신뢰 범위가 다른 워커는 격리하세요.

워커는 `POST /api/worker/{host}/claim`으로 작업을 요청하며 한 요청에서 최대 약 2초 동안 기다립니다. 인수한 작업에서 새 출력이나 최종 결과가 나오면 `POST /api/worker/{host}/update`로 바로 보냅니다. 출력이 없는 동안에는 `min(1초, shellWorkerTimeoutMs / 4)` 간격으로 생존 신호를 보냅니다. 응답에서 취소 여부를 확인하며, 재전송 시 같은 작업 ID와 출력 오프셋을 사용합니다. Task API에서 워커 이름은 `shellHost`로 표시되며 `pid`와 `pgid`는 모두 0입니다.

대기 중인 작업의 타이머는 대기열에 들어간 시점부터 시작합니다. 같은 호스트 이름으로 등록된 워커 중 하나라도 유효한 작업 인수 요청을 보내거나 상태 보고가 승인되면 타이머가 갱신됩니다. 따라서 정상 동작 중인 워커가 모두 바쁘면 작업은 `shellWorkerTimeoutMs`(기본 30초)보다 오래 기다릴 수 있습니다. 인수된 뒤에는 해당 작업의 상태 보고가 승인될 때만 타이머가 갱신됩니다. 만료되면 TeeBox는 작업을 `LOST`로 기록합니다. 워커 대기를 포함해 run 전체의 실행 시간을 제한하려면 run 타임아웃을 설정하세요.

`SHELL`의 명령 타임아웃은 종료 시점을 보장하지 않습니다. 연결이 끊기면 워커가 프로세스 종료를 시도하지만, 명령이 계속 실행 중이거나 이미 끝났을 수 있습니다. TeeBox는 장애나 재시작 후 명령을 자동 재실행하지 않으며 로컬 호스트에서 대신 실행하지도 않습니다. 재요청 전에 워커에서 명령의 실행 여부와 처리 결과를 확인하세요.

### Task Kill

**반드시 TeeBox를 통해 kill해야 합니다.**

- Admin UI: task detail 페이지의 **Kill Task** 버튼
- Admin API: `POST /api/admin/tasks/{taskId}/kill`
- Run 전체 kill: `POST /api/admin/runs/{runId}/kill-tasks`
- Run의 스레드 하나 stop/kill (1.48.0, 스펙 v0.39.0): run 페이지 Threads 표의 **Stop** / **Kill** 버튼, 또는
  `POST /api/admin/runs/{runId}/threads/{threadId}/stop` (`/kill`). 스레드는 스크립트의 `STOP_THREAD` /
  `KILL_THREAD`처럼 끝납니다 — Stop은 `onstop` 블록을 실행한 뒤, Kill은 블록 없이 — 그 스레드의 SHELL
  명령은 kill되고, 실행은 계속됩니다.

TeeBox는 process group kill을 우선 시도하고, 필요 시 하위 프로세스 트리를 수집하여 개별 kill하는 fallback을 수행합니다.

### Shell에서 직접 kill (비권장)

프로세스 중단은 반드시 TeeBox UI 또는 Admin API를 사용해야 합니다. Shell에서 `kill <PID>`로 단일 프로세스만 종료하면 자식 프로세스가 orphan으로 남을 수 있으며, TeeBox의 lifecycle 관리와 불일치가 발생합니다.

1.45.0 부터 task 의 PID(`teebox-task`)에 보낸 TERM/INT/HUP 는 무시되어 아무 일도 일어나지 않습니다. `kill -9 <task PID>` 는 task 를 `lost` 로 만들지만 명령은 계속 실행됩니다.

---

## 5. 스크립트 작성 가이드

### 보안 제약

- TeeBox는 root로 실행되면 시작 실패
- `sudo`, `su` 명령은 차단
- 일반적인 shell 문법(`;`, `|`, `&&`, 리다이렉션 등)은 허용
- bare command 실행 허용
- 치명적인 시스템 파괴 명령은 차단 (`shutdown`, `reboot`, 위험한 `rm -rf`, `/dev/*` 대상 `dd` 등)
- 제어 문자 (`\n`, `\r`, `\0`) 차단
- 위험 환경 변수 (`LD_PRELOAD`, `DYLD_*`) 차단
- `ENV`, `FILE_*`, `READ_LINES`, `WRITE_*`, `MKDIR`, `LIST_DIR`, `LIST_DIR_NAMES`, `DELETE_FILE`은 TeeBox가 주입하는 `PlatformProvider`를 통해 host 환경에 접근

### Background 프로세스 주의사항

| 상황 | TeeBox kill 시 | 정상 종료 시 |
|------|---------------|-------------|
| foreground 명령 | 정리됨 | 정리됨 |
| `cmd &` (단순 background) | 대체로 정리 가능 | 남을 수 있음 |
| `setsid cmd &`, `nohup cmd &`, `disown` | 남을 가능성 큼 | 남음 |

**권장 사항:**

- background process가 task의 일부라면 반드시 `wait`로 회수할 것
- 스크립트 종료 전에 직접 정리해야 하는 background child는 명시적으로 종료할 것
- `setsid`, `nohup`, `disown`으로 분리한 프로세스는 TeeBox task lifecycle 밖으로 간주될 수 있음

### 예시: 올바른 background 사용

```sh
#!/bin/sh
# background 작업 시작
some_work &
WORKER_PID=$!

# 다른 작업
do_something_else

# 반드시 wait로 회수
wait $WORKER_PID
```

### 명령의 종료 코드와 `$$` (1.45.0+)

- `exit N` 은 명령을 끝내고 `N` 이 task 의 종료 코드가 됩니다(`SHELL()` 결과와 task 상세에서
  확인). 이전 버전에서는 `exit` 가 종료 코드를 기록하는 줄까지 건너뛰어, `exit 0` 도 종료 코드
  없는 task 로 남았습니다.
- 명령 안의 `$$` 는 명령을 실행하는 shell 의 PID 이며, task 의 PID 도 process group 번호도
  아닙니다. 따라서 `kill -- -$$` 로는 task 의 process group 에 신호가 가지 않습니다. 자신이
  띄운 background 프로세스는 `$!` 로 받아 둔 PID 로 직접 종료하세요.
- `kill -9 $PPID` 처럼 task 의 프로세스를 직접 끝내면 task 는 `lost` 가 됩니다.

### `SLEEP()` 동작 (ProperTee v2 런타임)

ProperTee v2 런타임(TeeBox 1.0.0+)에서 **`SLEEP(ms)` 는 위치와 무관하게 완전 협력적**입니다 —
최상위 문장이든, `loop`/`if`/함수 본문 중첩이든, `multi`/`monitor` 블록 안이든 동일합니다.
sleep 중인 fiber 만 그 자리에서 중단되고, 해당 run 의 다른 `multi` worker 와 `monitor` tick 은
계속 진행되며, 다른 run 에는 아무 영향이 없습니다. (중첩 `SLEEP` 이 blocking `Thread.sleep` 으로
처리되던 v1 런타임의 제약은 더 이상 적용되지 않습니다.)

운영 권장은 그대로 유효합니다: 주기 작업은 하나의 run 이 `loop … SLEEP(...)` 으로 오래 도는
대신 **짧은 스크립트를 외부 스케줄러/cron 으로 주기 호출**하세요 — 장수명 run 은 수명 내내
글로벌 `maxRuns` 풀의 슬롯 하나를 점유하고, 서버 재시작 시 진행 상황을 잃습니다
(`SERVER_RESTARTED`).

---

## 6. 데이터 관리

### Retention (보관 주기)

**Run:**
```
Active (0~24h) -> Archived (24h~7d) -> Purged (7d~)
```
- Active: 전체 로그 (stdout/stderr 최대 200줄), 스레드 정보, 입력 properties, 결과 유지
- Archived: 스레드 목록 제거, stdout 50줄/stderr 20줄로 축소. **run 결과(`resultData`)는 purge 까지 유지** (1.15.1+ — 이전 버전은 아카이브 시 삭제되어 300자 `resultSummary` 만 남았음). **입력 properties 는 메모리에서 run 파일(`runs/<runId>.json`)로 옮겨져 purge 까지 유지** (1.43.0+): run detail 페이지와 `GET /api/admin/runs/{runId}` 는 파일에서 읽어 보여주고, run 목록에서는 빈 값으로 나옴. 파일에서 입력값을 읽을 수 없으면 detail 은 입력값을 비워 두는 대신 그 사실을 표시함(API 는 `inputError` 필드, 1.45.0+). (이전 버전은 아카이브 시 입력값을 삭제했으므로, 그 버전이 아카이브한 run 에는 보여줄 입력값이 없음)
- Purged: 디스크에서 삭제 (입력값·결과 포함)

위 기간은 **종료 시각 기준** 기본값이며 archive 후 경과 시간이 아닙니다. 실행/대기 중인 run은
archive하지 않습니다. `propertee.teebox.runRetentionMs` / `runArchiveRetentionMs`를 파일
또는 `-D`로 지정합니다(§1 참고). 예를 들어 `14d` / `60d`는 종료 14일 후 archive, 종료 60일
후 purge이며 74일 후가 아닙니다. `endedAt`이 없으면 `createdAt`을 기준으로 합니다.
Run/task는 기동 시 한 번, 이후 `maintenanceIntervalMs`마다 스윕하며 새로 archive된 항목의
purge는 후속 스윕에서 수행합니다. 보존 기간을 늘려도 기존 archive를 되돌리거나 이미 축소된
로그(또는 이전 버전이 삭제한 입력값)를 복구하지는 않습니다.

**Task:**
- 동일한 retention 구조 (`propertee.task.retentionMs`, `propertee.task.archiveRetentionMs`),
  `endTime` 기준이며 종료 시각이 없으면 `startTime`을 사용합니다.

### dataDir 구조

```
dataDir/
  runs/            # run 상태 JSON 파일 (run 당 <runId>.json 하나)
  tasks/           # task 메타데이터, stdout/stderr 로그 (task 당 task-<id>/ 디렉터리)
  script-registry/ # 등록된 스크립트 버전
  users/           # 관리 UI 로그인 명단 + 비밀번호 해시 (§1 참고)
  webhooks/        # webhook 전달 outbox (webhookEnabled 시에만)
```

**index 파일은 사라졌습니다 (1.14+).** `runs/index.json` 과 `tasks/index.json` 은 더 이상
존재하지 않습니다 — run/task 목록은 인메모리 index 로 서빙되며, 기동 시 데이터 파일에서
재구축됩니다. 운영 시 유의점:

- 구버전이 남긴 레거시 `index.json` 은 **기동 시 자동 삭제**됩니다. 삭제가 불가능하면(권한 등)
  **TeeBox 는 해당 파일명을 명시하며 기동을 거부**합니다 — 수동으로 제거하세요. (오래된 index
  가 남으면, 이후 구버전으로 롤백했을 때 그 사이 기록된 run/task 가 목록에서 영구히 숨습니다.)
- 1.14 미만 버전으로의 롤백은 안전합니다: 구버전은 index 파일이 없으면 데이터 파일에서 새로
  재구축합니다.
- `runs/` 에 임의 파일을 두지 마세요 — 기동 시 모든 `*.json` 을 스캔합니다. 손상되었거나
  무관한 파일은 경고 후 건너뛰며(run 파일의 `runId` 는 파일명과 일치해야 함) 기동을 막지는
  않습니다. 건너뛴 파일은 서버가 덮어쓰지 않습니다.
- 서버 사용자는 `runs/`, `tasks/`, `script-registry/`, `webhooks/`, `users/` 를 나열하고
  탐색할 수 있어야 합니다(POSIX 에서 `r-x`, 저장하려면 쓰기 권한도). 그렇지 않으면 **기동을
  거부**하며, 메시지에 해당 디렉터리와 필요한 권한이 나옵니다(1.45.0+; 이전에는 빈 디렉터리로
  보고 기동해, 그 안의 run·task·스크립트가 없는 것처럼 동작했습니다). 디렉터리 자리에 파일이
  있어도 기동을 거부합니다.

### 알려진 제약과 운영 시 주의

아래는 드물게, 또는 운영 실수로만 생기는 상황입니다. 코드로 막지 않고 운영 규칙으로 둡니다.

**같은 dataDir 로 서버를 둘 띄우지 마세요.**

- 같은 포트: 기동 시 포트를 가장 먼저 확인합니다. 이미 서버가 떠 있으면 데이터에 손대지 않고
  `BindException` 으로 끝납니다. 이 확인은 **이미 떠 있는 서버**만 잡습니다. 같은 포트로 두
  서버를 동시에 기동하면 둘 다 확인을 통과해 복구 작업을 한 뒤 하나만 포트를 얻을 수 있습니다 —
  기동은 한 번에 하나씩 하세요(서비스 관리자나 배포 스크립트에서 직렬화).
- 다른 포트: 막지 못합니다. 두 번째 서버가 실행 중이던 run 을 `SERVER_RESTARTED` 로 저장하고,
  스윕(archive/purge)과 webhook 전송도 함께 수행합니다. 종료 중인 서버(리스너를 닫고 run 을
  기다리는 동안)가 있을 때 새로 띄우는 것도 같습니다 — 이전 프로세스가 끝난 뒤 기동하세요.

**dataDir 안의 파일은 서버만 쓰게 하세요** (수동 편집, 부분 복원, 소유자·권한 변경 금지).

- **run 파일**: 깨진 JSON 이나 `runId` 가 파일명과 다른 파일은 건너뛰지만, JSON 으로는 맞고
  내용이 어긋난 파일(예: `"threads": [null]`)은 그 run 의 조회가 실패하고 webhook 사용 시 기동이
  실패할 수 있습니다. 로그에 나온 파일을 dataDir 밖으로 옮기고 재기동하세요.
- **task 디렉터리**: `meta.json`/`archive.json` 에 task id 가 없거나(`{}`) 디렉터리명
  (`task-<id>`)과 다르면 기동이 실패하거나 다른 run 의 task 로 보일 수 있습니다. 해당 디렉터리를
  치우세요.
- **script-registry**: `script.json` 이 깨지면 스크립트 목록이 실패하고, 유지보수 주기에서
  스크립트 뒤에 오는 작업(세션 정리, webhook 재조정, 디버그 세션 정리)이 건너뛰어집니다.
  `script.json` 을 읽을 수 없거나 비어 있는 상태에서 그 스크립트에 버전을 등록하면 새 스크립트로
  취급되어 **버전 1 의 소스가 덮어써집니다.** 디렉터리명과 `scriptId` 가 다른 기록도 두지
  마세요(삭제 스윕이 그 디렉터리를 지울 수 있습니다). 백업에서 `script.json` 을 복원한 뒤
  사용하세요.
- **심볼릭 링크**: 디렉터리를 통째로 지우는 삭제(task purge, 스크립트 전체 삭제, 디버그
  Restart 의 task 정리)는 링크를 따라가지 않습니다. 링크만 지워지고 링크가 가리키는 대상은
  남습니다. task 디렉터리 자체를 링크로 바꿔 둔 경우, archive 전이면 그 task 는 archive 도
  purge 도 되지 않고 그대로 남고, archive 뒤라면 purge 때 링크만 지워집니다. 어느 쪽이든 옮겨 둔
  실제 디렉터리는 직접 정리해야 합니다. 그 밖의 읽기·쓰기는 링크를 따라갑니다 — 예를 들어 개별
  버전 삭제는 `versions/` 가 링크이면 링크 대상의 `<버전>.tee` 파일을 지웁니다. dataDir 안에
  링크를 두지 않는 것이 안전합니다.
- **실행 중 권한 변경**: 기동 시에는 `runs/`·`tasks/`·`script-registry/`·`webhooks/`·`users/` 를
  읽을 수 없으면 기동을 거부하지만, 실행 중에는 "없음"과 "읽을 수 없음"을 구분하지 못합니다.
  목록이 비어 보이거나, task 행이 재기동 때까지 사라지거나, 디버그 Restart 가 이전 task 를
  정리하지 못한 채 진행될 수 있습니다.

**관리 UI 로그인 (`users/`)**

- 로그인 없이 UI 가 열리는 것은 `users/` 디렉터리는 있고 그 안에 `users.json` 만 없을
  때뿐입니다. 실행 중 `users/` 를 읽을 수 없게 되거나 디렉터리 자체가 사라지면(dataDir 이동,
  마운트 해제) 로그인은 계속 요구되고 아무도 로그인할 수 없습니다(로그에 한 번 기록).
  디렉터리와 권한을 복구하세요.
- `users.json` 을 읽을 수 없거나(권한, 대상이 없는 심볼릭 링크) JSON 으로 읽히지 않으면(수동
  편집 실수) 아무도 로그인할 수 없고, 기동 시 관리자 시드도 그 파일을 덮어쓰지 않습니다 —
  권한이나 파일을 고치세요.
  읽히지만 유효한 사용자가 하나도 없는 명단(`[]`, 빈 파일)은 "빈 명단"으로 보아, `adminUser`
  설정이 있으면 기동 시 그 관리자 하나로 채워집니다.
- `credentials.json` 을 비우거나 지우면 모든 계정이 "첫 로그인 때 비밀번호 설정" 상태가
  됩니다. 의도한 초기화가 아니면 건드리지 마세요.

**디버그 Restart**

- 이전 시도의 task 디렉터리를 지울 수 없으면(권한, 잠긴 파일) Restart 는 거절됩니다. 그때까지
  지워진 task 의 기록·출력은 돌아오지 않습니다. 이전 run 은 메모리에 그대로 남고 run 파일도 이전
  내용으로 다시 저장되지만, 그 저장까지 실패하면 다음 저장 주기에 재시도됩니다. 그 전에 서버
  프로세스가 끝나면 디스크에는 새 시도의 빈 기록이 남아, 이전 결과가 보존된다고 보장할 수
  없습니다.
- Restart 처리 도중 서버가 멈추면, 재기동 후 그 디버그 run 이 `SERVER_RESTARTED` 상태로 이전
  시도의 task 를 보여줄 수 있습니다. 다시 Restart 하면 정리됩니다.

**Task kill**

- 재기동 후 복구된 task 를 kill 하면 프로세스 그룹 전체에 SIGTERM 을 보내고, 그룹이 비기를
  최대 1초 기다린 뒤에도 프로세스가 남아 있으면 SIGKILL 을 보냅니다. `setsid` 가 없는 환경(task 가
  자체 프로세스 그룹을 갖지 않음)에서는 SIGTERM 을 무시하는 자식이 남을 수 있습니다.
- 명령이 이미 끝난 뒤 background 로 남긴 프로세스는 task 가 추적하지 않습니다(§5 참고). 그런
  task 를 kill 하면 KILLED 로 기록되지만 남은 프로세스는 정리되지 않습니다.
- Windows 는 개발용이며 task 를 실제로 실행하지 않습니다(모의 task). 모의 task 의 PID 는 임의
  번호이고, 모의 task 의 kill 이나 정리는 OS 프로세스에 신호를 보내지 않습니다.

**값의 중첩 깊이**

- run 의 결과와 입력은 객체·배열 기준 **1000 단계**까지입니다(`JSON_PARSE` 가 읽는 깊이와 같음).
  결과가 더 깊으면 run 은 `The result is nested more than 1000 levels deep` 로 실패하고, 입력이
  더 깊으면 제출이 400 (`props is nested more than 1000 levels deep`) 으로 거절됩니다. 더 깊은
  값을 가진 run 파일은 기동 시 건너뜁니다.
- `JSON_PARSE` 가 돌려주는 Result 는 읽은 값을 한 단계 감쌉니다. 정확히 1000 단계인 문서를
  파싱했다면 Result 를 그대로 반환하지 말고 `value` 를 반환하세요.
- 스크립트 안에서 만드는 값에는 한도가 없습니다. 수천 단계로 중첩한 값이나 수천 항으로 이어진
  식은 엔진의 스택이 부족해져 원인 메시지 없이(`Unknown error`) 실패할 수 있습니다.

---

## 7. 모니터링

### Admin Dashboard

`http://<host>:<port>/admin` - 실시간 대시보드

- Active/Queued run 현황
- JVM 메모리, 디스크 사용량
- Auto-refresh (5초 간격, 토글 가능)

### Health Endpoint

```bash
curl http://127.0.0.1:18080/health
```

### Run Detail

run detail 페이지에서 확인 가능한 정보:
- **Script**: 스크립트 이름을 누르면 그 run 이 실행한 버전을 에디터에 연 스크립트 페이지로 이동
  (Runs 목록과 대시보드의 Script 열도 같음. 그 버전이 지워졌으면 기본 버전을 엶)
- **Script Output**: ProperTee `PRINT()` 출력
- **Script Errors**: `PRINT_ERR()` 출력
- **Task Output**: 각 task(외부 프로세스)의 stdout/stderr
- **Input Properties**: run에 전달된 입력값 (archive된 run도 파일에서 읽어 표시)
- 실행 중인 run은 auto-refresh로 출력이 실시간 추적됨

### 로깅

Log4j2 기반. 콘솔(stderr)과 파일에 동시 출력.

**로그 파일 위치**: `propertee.teebox.logDir` 시스템 프로퍼티로 설정 (기본: `logs/`)

```
logs/
  teebox.log              # 현재 로그
  teebox-2026-03-24-1.log.gz  # 롤링된 로그
```

**롤링 정책:**
- 50MB 또는 매일 롤링
- 최대 30개 파일 보관, 이후 자동 삭제

**설정 변경**: `conf/log4j2.xml` 편집, 또는 `PROPERTEE_TEEBOX_LOG4J` 환경 변수로 별도 설정 파일 지정.

**로그 형식:**
```
2026-03-24 10:30:15.123 [INFO ] [AUDIT] ALLOWED runId=run-abc command=/path/script.sh
2026-03-24 10:30:20.456 [ERROR] [RunManager] Run failed: run-abc -- RuntimeException: ...
```

**Access 로그:** 전용 `access` 로거가 **`/api/*` 요청당 한 줄**을 기록합니다 — 메서드,
경로(+쿼리), 클라이언트 IP(`X-Forwarded-For` 첫 홉 우선), 응답 상태, 소요 ms:

```
GET /api/client/runs?limit=10 from 127.0.0.1 -> 200 (4ms)
```

요청/응답 **본문은 기록하지 않습니다**(토큰·스크립트 소스·대용량 페이로드가 실릴 수 있음).
`/admin`, `/health`, `/` 는 access 로그 대상이 아닙니다. `log4j2.xml` 의
`<Logger name="access" level="..."/>` 로 독립적으로 조정/무음화할 수 있습니다.

**주요 로그 컴포넌트:**

| 컴포넌트 | 내용 |
|----------|------|
| `TeeBox` | 서버 시작/종료 |
| `access` | `/api/*` 요청당 한 줄 (위 참고) |
| `AUDIT` | Task 명령 허용/차단 |
| `API` | API 요청 에러 |
| `AdminUI` | Admin UI 에러 |
| `RunManager` | Run 실행 실패, flush/maintenance 에러 |
| `TaskEngine` | Task 라이프사이클 에러, 프로세스 그룹 kill 실패, 레거시 index 정리 |
| `RunStore` | Run store I/O 에러, 파싱 불가 run 파일 스킵, 레거시 index 정리 |

### 안전한 종료 (Graceful Shutdown)

유지보수를 위해 drain 모드를 시작하면 신규 run을 거부하고 진행 중인 run이 모두 완료된 후 종료합니다:

**Admin UI:** Dashboard → "Graceful Shutdown" 버튼

**REST API:**
```bash
curl -X POST http://host:18080/api/admin/shutdown \
  -H 'Content-Type: application/json' \
  -d '{"maxWaitMs": 300000}'
```

**동작:**
- 즉시 `draining=true` 설정; 모든 신규 `submit()` 호출은 HTTP 409 Conflict 반환
- 백그라운드 스레드가 1초마다 active/queued/pending 카운트 확인
- 모든 카운트가 0이 되면 `System.exit(0)` → JVM shutdown hook 실행
- `maxWaitMs` (기본 5분) 경과 시 강제 종료

**Drain 진행 상황 모니터링:**
```bash
curl http://host:18080/api/admin/drain-status
```

**주의:** drain 취소는 지원하지 않습니다. 시작하면 서버가 종료됩니다.
