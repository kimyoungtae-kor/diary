# PDS 다이어리

계획을 세우고 실제로 쓴 시간을 기록하는 웹 다이어리입니다. 회고에서 예상 시간과 실제 시간의 차이를 보고, 다음 계획에 바꿀 점을 한 줄 남길 수 있습니다.

- 계획의 기간, 우선순위, 성공 기준을 저장하고 수정 전 내용을 보관합니다.
- 할 일의 마감일과 태그를 관리하고, 실제 시작·종료 시각과 막힌 이유를 기록합니다.
- 회고의 숫자를 누르면 계산에 쓰인 할 일과 실행 기록이 열립니다. 전체 기록은 JSON 파일로 내려받을 수 있습니다.

## 로컬 실행

Java 21, Node.js 22.12 이상, Docker Compose가 필요합니다. Docker를 켜고 프로젝트 루트에서 실행합니다. 처음 만들 때 정한 DB 비밀번호는 이후에도 사용합니다.

Windows PowerShell

```powershell
if (-not (Test-Path .env)) {
    "PDS_DB_PASSWORD=$([guid]::NewGuid().ToString('N'))" | Set-Content .env -Encoding ascii
}
npm run db
.\start.cmd
```

Linux 또는 macOS

```bash
if [ ! -f .env ]; then
  (umask 077; password="$(openssl rand -hex 32)" &&
    printf 'PDS_DB_PASSWORD=%s\n' "$password" > .env)
fi
npm run db
npm --prefix frontend ci
npm --prefix frontend run build
(cd backend && sh ./gradlew --no-daemon bootJar)
npm run backend
```

[다이어리](http://127.0.0.1:4193/)를 열면 됩니다. 빌드가 끝난 뒤에는 `npm run backend`로 서버만 켤 수 있습니다. 프런트엔드를 수정할 때는 백엔드를 켠 채 별도 터미널에서 `npm run dev`로 [개발 화면](http://127.0.0.1:4194/)을 엽니다.

DBeaver 연결은 MariaDB, 호스트 `127.0.0.1`, 포트 `3307`, DB와 사용자명은 `pds_diary`입니다. 비밀번호는 로컬 `.env`의 `PDS_DB_PASSWORD` 값입니다. 로컬 MariaDB 포트를 바꿀 때는 `.env`에 `PDS_DB_PORT`를 추가합니다.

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

현재 로그인 기능이 없어 접속할 수 있는 사람은 저장된 내용을 볼 수 있습니다. 공개해도 괜찮은 기록을 사용하세요.
