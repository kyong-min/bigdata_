# 중앙 등록 API 운영 자동화 (macOS)

[중앙 등록 API 전환](registration_api.md) 이후 사용하는 선택적 운영 구성이다. 기존 수동 실행 방식은 유지된다. 아래 생성 명령은 시스템 작업을 등록하지 않는다.

## 설정 준비

1. [환경 예시](launchd.example.json)를 안전한 경로로 복사해 실제 값으로 교체한다. 개발자 Desktop, 로그인 키체인, 셸 초기화에 의존하지 않는 설치 위치를 사용한다. 실행 코드·라이브러리·설정은 서비스 계정이 수정할 수 없게 한다. 전용 비관리자 계정 두 개를 준비한다. API 계정만 fracs-enrollers에 넣고 그룹 반영을 확인한다. 감시용 REG_MONITOR_DIR은 감시 계정 소유의 0700 디렉터리로 준비한다.
2. API와 감시 작업의 REG_STATUS_TOKEN_FILE에는 같은 32바이트 난수의 소문자 64자리 hex 문자열을 각 계정 전용 파일로 제공한다. 등록 토큰을 재사용하지 않는다. 예를 들어 보호된 별도 경로에서 `umask 077` 후 `openssl rand -hex 32`의 출력을 새 파일에만 저장한다. 토큰 파일은 0600 또는 0400으로 설정한다. 교체 시 서버·감시·GUI 쪽 사본을 함께 변경한다.
3. 감시 작업과 GUI에 각각 조회 전용 클라이언트 인증서, 개인 키, 서버 CA를 제공한다. 서버는 해당 클라이언트 CA를 신뢰해야 한다. 예시의 127.0.0.1은 로컬 테스트용이다. 지점에서 접속할 때는 서버 바인딩과 인증서 SAN에 맞는 주소를 설정한다. 감시 작업과 GUI에는 중앙 키, 등록 토큰, 등록용 DB 접속 정보를 배포하지 않는다.
4. 관리자 알림은 REG_ALERT_URL_FILE에 JSON text 필드를 받는 HTTPS webhook 주소 한 줄을 넣는다. 파일 권한은 0600으로 한다. 외부 전송을 사용하지 않을 때는 설정에서 해당 키를 제거한다. 이 경우 로그와 GUI만 사용하며 WEBHOOK_DISABLED가 기록된다. 수신지는 담당자가 승인한 내부 시스템만 사용한다. 임의 주소로의 리디렉션은 따르지 않는다.

## 작업 정의 생성 및 검사

프로젝트 루트에서 ./java.sh build 후 생성한다. 설정에는 프로젝트와 Java 실행 파일의 경로가 들어간다. 새 출력 경로를 사용한다.

```sh
./java.sh ops.LaunchJobs DB/launchd.example.json output/jobs-preview
plutil -lint output/jobs-preview/*.plist
```

예시는 형식 확인용이다. 실제 전환 시에는 승인된 운영 설정 파일로 다시 생성한다. 시스템 관리자가 두 plist를 /Library/LaunchDaemons에 root:wheel 소유, 0644로 설치하고 launchctl bootstrap system으로 각각 등록하면 로그인 없이 시작한다. RunAtLoad 및 KeepAlive가 켜져 있고 재실행 간격 제한은 15초다. 정상 종료도 다시 실행되므로 계획 정지에는 launchctl bootout을 사용한다. API 인증서를 갱신하면 서비스를 재기동해 새 인증서를 적용한다.

## 감시와 장애 대응

- 상태 API는 REG_STATUS_TOKEN_FILE을 설정해야 활성화된다. GET /v1/status에는 상호 TLS와 상태 조회 토큰이 필요하다. 이 경로는 사진, 사원 정보, 계정, 원본 예외를 반환하지 않는다.
- API는 기동 직후와 각 점검 종료 60초 뒤에 DB 및 모델 검사를 독립된 자식 프로세스에서 병렬 실행한다. 검사별 제한은 40초다. DB 검사는 등록 계정의 연결·지점 활성화·필수 테이블 조회와 중앙 키 길이를 확인한다. 실제 쓰기와 키 복호화 검증은 포함하지 않는다. AI는 YuNet·SFace·MediaPipe 모델 해시와 시험 추론을 검사한다. 결과가 120초 이상 오래되면 점검 지연으로 표시한다. 점검은 등록을 실행하거나 권한을 변경하지 않는다.
- 별도 감시 프로세스는 60초마다 API 응답과 실행 인스턴스 변경을 확인한다. 서버가 제공하는 인증서와 감시 클라이언트 인증서·CA 중 가장 빠른 만료까지 남은 일수를 내림해 30·14·7·1·0일 구간별로 경고한다. 별도 단말의 인증서는 해당 환경에서 따로 관리한다. 0일은 24시간 미만이다.
- 장애·복구·재시작은 REG_MONITOR_DIR/events-0.log에 기록한다. 파일당 1 MB와 이전 파일 5개를 유지한다. state.json은 중복 알림 억제용이다. 장애 지속 시 24시간마다 재알림한다. 전송 실패는 ALERT_DELIVERY_FAILED로 기록하고 다음 점검에 현재 상태를 재전송한다. 감시 호스트 전체가 중단되면 같은 호스트의 감시 작업도 멈추므로 별도 호스트의 외부 감시가 필요하다.
- 관리자 GUI는 감시 작업과 동일한 REG_API_HOST, REG_API_PORT, REG_API_CA, REG_API_CERT, REG_API_KEY, REG_STATUS_TOKEN_FILE 설정을 사용하되 개인별 인증서를 이용한다. 프로젝트 루트에서 실행한다. 화면에서 매분 갱신하며 서버 상태 확인 버튼으로 즉시 조회한다. 시간은 GUI의 조회 시각이고 마우스를 올리면 서버 점검 경과 시간이 표시된다.

## 검증

`bash tests/java.sh` 및 `bash tests/registry_mysql.sh`를 사용한다. 테스트는 임시 DB·인증서와 로컬 프로세스를 사용하며 실제 launchd 작업 활성화나 외부 알림 전송은 하지 않는다.

## 장애 로그 조회

등록 API와 감시 프로세스의 표준 오류에서 한 줄 JSON 이벤트를 확인한다. 파일 저장이 필요하면 각 서비스 계정 전용 0700 디렉터리를 프로젝트 외부에 만들고 launchd 설정의 해당 env에 FRACS_LOG_DIR 절대 경로를 추가한 뒤 plist를 다시 생성한다. 기존 REG_MONITOR_DIR의 감시 로그는 유지된다. 새 파일은 작성 슬롯당 약 5 MB씩 최대 5개다.

단말의 오류 로그에 있는 trace 또는 응답의 X-Request-ID를 서버 로그에서 조회한다. API_START_ENROLLMENT, API_REVIEW, API_COMMIT은 등록 단계를 나타낸다. status는 HTTP 상태, elapsedMs는 처리 시간이다. API_DB_PROBE와 API_AI_PROBE는 자가진단 프로세스 실패다. HTTP 응답에 서버 예외 원문을 보내지 않는다. 등록 승인 이력과 사원 조회는 기존 관리자 기능을 사용한다.
