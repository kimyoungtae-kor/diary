# PDS 다이어리

계획을 세우고 실제로 쓴 시간을 기록하는 웹 다이어리입니다. 회고에서 예상 시간과 실제 시간의 차이를 보고, 다음 계획에 바꿀 점을 한 줄 남길 수 있습니다.

- 회원가입 후 로그인하면 자기 계정의 자료를 조회하고 내보낼 수 있습니다.
- 상단에서 비밀번호를 변경하면 해당 계정의 기존 세션이 종료됩니다. 새 비밀번호로 다시 로그인합니다.
- 계획의 기간, 우선순위, 성공 기준을 저장하고 수정 전 내용을 보관합니다.
- 할 일의 마감일과 태그를 관리하고, 실제 시작·종료 시각과 막힌 이유를 기록합니다.
- 회고의 숫자를 누르면 계산에 쓰인 할 일과 실행 기록이 열립니다. 전체 기록은 JSON 파일로 내려받을 수 있습니다.

## 로그인 없이 예시 보기

첫 화면의 **로그인 없이 예시 보기**는 `/?demo=1`을 엽니다. 가상의 클라우드 복습 한 건을 계획 → 실행 → 회고 → 다음 계획 순서로 볼 수 있습니다. 회고에서 실제 시간이 더 걸린 실행 기록으로 이동할 수 있고, 하단에는 계정별 자료 접근제어 검증표와 제출 커밋의 소스 링크가 있습니다.

프런트엔드 의존성이 준비돼 있으면 프로젝트 루트에서 `npm --prefix frontend run dev`를 실행한 뒤 [공개 예시 미리보기](http://127.0.0.1:4194/?demo=1)를 열 수 있습니다. 공개 예시는 고정 데이터로 렌더링되며 백엔드와 DB 연결이 필요하지 않습니다.

## 로컬 실행

Docker Compose와 Node.js가 필요합니다. 프로젝트 루트에서 로컬 DB 비밀번호를 설정한 뒤 앱을 실행합니다. DB 비밀번호는 재실행할 때도 보관합니다.

Windows PowerShell

```powershell
if (-not (Test-Path .env)) {
    "PDS_DB_PASSWORD=$([guid]::NewGuid().ToString('N'))" | Set-Content .env -Encoding ascii
}
npm run backend
```

Linux 또는 macOS

```bash
if [ ! -f .env ]; then
  (umask 077; password="$(openssl rand -hex 32)" &&
    printf 'PDS_DB_PASSWORD=%s\n' "$password" > .env)
fi
npm run backend
```

`npm run backend`는 최신 소스로 앱 이미지를 빌드하고 MariaDB와 함께 실행합니다. 기존 `npm run auth`도 같은 명령을 실행합니다. [다이어리](http://127.0.0.1:4197/)를 열고 로그인합니다. 로컬 DB 데이터는 `pds-diary-auth-local_diary-db` 볼륨에 남습니다.

같은 Docker 프로젝트에서 DB만 실행하려면 `npm run db`를 사용합니다. DBeaver 연결은 MariaDB, 호스트 `127.0.0.1`, 포트 `3308`, DB와 사용자명은 `pds_diary`입니다. 비밀번호는 로컬 `.env`의 `PDS_DB_PASSWORD` 값입니다. DB 포트는 `PDS_AUTH_DB_PORT`로 바꿀 수 있습니다. 앱만 내리려면 `docker compose -f compose.auth-local.yaml stop web`을 실행합니다.

Java 21로 호스트에서 웹을 실행할 때는 로컬 DB를 먼저 켜고, 루프백 HTTP 개발 환경에 한해 `PDS_SESSION_SECURE=false`를 환경 변수로 지정한 뒤 Windows에서 `.\start.cmd`를 사용합니다. 화면을 수정할 때는 백엔드를 켜고 `npm run dev`로 [Vite 개발 화면](http://127.0.0.1:4194/)을 엽니다.

당일 관찰을 남기려면 계획과 실행을 등록하고, `회고 → 오늘 관찰 기록`에서 완료 수와 근거를 적어 저장합니다. 날짜 범위는 서울 기준 오늘로 설정됩니다.

## Docker로 배포

프로젝트 루트에서 배포 DB의 비밀번호를 만든 다음 앱을 실행합니다.

```bash
if [ ! -f deploy/.env ]; then
  (umask 077; password="$(openssl rand -hex 32)" &&
    printf 'PDS_DB_PASSWORD=%s\n' "$password" > deploy/.env)
fi
docker compose --env-file deploy/.env -f deploy/compose.yaml up -d --build --wait
docker compose --env-file deploy/.env -f deploy/compose.yaml ps
```

프록시가 붙은 Docker 네트워크에서 앱은 `pds-diary-web:4193`으로 연결됩니다. 기본값과 다른 네트워크를 쓰면 `deploy/.env`에 `PDS_PROXY_NETWORK`를 지정합니다. 프록시의 헬스 체크 경로는 `/api/health`입니다. 공개 도메인은 HTTPS로 연결합니다.

MariaDB는 내부 네트워크에서 실행되며 데이터는 Docker 볼륨에 남습니다. 재배포할 때 사용하던 볼륨과 `deploy/.env`를 보관합니다.

## 구성

Vue 3와 Vite로 화면을 만들고, Java 21·Spring Boot·Spring JDBC로 API와 MariaDB 연결을 구성했습니다. Docker 이미지에서 Vue 빌드 결과를 Spring Boot JAR에 담아 화면과 API를 같은 주소에서 제공합니다. DB 구조와 날짜 규칙은 [스키마 계약](contracts/pds-schema-v2.json)에 있습니다.

공개 화면에 로그인과 가입이 표시됩니다. 저장된 다이어리 자료는 인증된 소유자에게 제공됩니다.
