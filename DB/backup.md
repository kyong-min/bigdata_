# 중앙 DB 백업 및 지점 복구

macOS 중앙 MySQL 호스트에서 실행한다. 중앙 유지보수 환경에서 각 지점별로 먼저 `./java.sh registration.Maintenance sync`를 완료한다. 중앙에 없는 지점 파일은 복구할 수 없다. 백업은 upgrade_enrollment.sql 적용 후 InnoDB 10개 업무 테이블의 단일 트랜잭션 데이터이며 MySQL 계정, 권한, 모델 및 키는 제외한다. 백업 중 DDL 변경은 금지한다. 동일 버전 소스와 DB/employee_access_db.sql과 DB/upgrade_enrollment.sql, DB/upgrade_registration_api.sql을 보존한다. 스키마 해시가 달라지면 검증이 거부된다. 이전 DB1 형식도 원래 기본 스키마 해시로 읽을 수 있으며 당시 없었던 최초 등록 이력은 비어 있다.

## 최초 설정

프로젝트 루트에서 전용 계정으로 실행한다. 별도 디스크의 전용 디렉터리(0700, 하드링크 지원)를 미리 준비한다. 경로는 설치 환경에 맞춘다. CNF는 0600으로 만들고 [client] 아래 user와 password만 지정한다. 백업 계정에는 대상 테이블 SELECT만 부여한다. 복구에는 별도 격리 서버의 복구 전용 계정을 쓴다.

```sh
umask 077
mkdir -p "$HOME/.fracs"
export BACKUP_DIR=/Volumes/Backup/fracs
export BACKUP_SOCKET=/tmp/mysql.sock
export BACKUP_CNF="$HOME/.fracs/backup.cnf"
export BACKUP_KEY="$HOME/.fracs/backup.key"
export BACKUP_DB=employee_access_db BACKUP_KEEP=7
# 최초 1회만 생성한다. 기존 키를 교체하면 이전 백업을 읽을 수 없다.
(set -C; openssl rand 32 > "$BACKUP_KEY")
./java.sh ops.Backup backup
```

백업 키와 FACE_REGISTRY_KEY_FILE, 지점별 FACE_KEY_FILE은 백업 디스크와 분리해 안전한 별도 금고에 보관한다. 각 백업마다 별도 파생 키와 AES-256-GCM을 사용한다. 다른 DB, 키 또는 설치본의 보관 폴더를 공유하지 않는다. 검증에 성공한 뒤에만 최근 7개를 남긴다. 수동 백업도 횟수에 포함된다. 퇴사 전 백업에는 생체정보가 남으므로 별도 사본까지 포함해 회사 보존 기한에 맞춰 폐기한다.

## 백업·복구 제한 시간

설정값은 초 단위 양의 정수로 지정한다. 최대값은 604800초다. 예약 백업의 값을 바꾸려면 아래 절차로 예약 작업을 다시 생성하고 등록한다.

| 환경변수 | 기본값 | 적용 범위 |
|---|---:|---|
| BACKUP_TIMEOUT_SECONDS | 1800 | 백업 또는 단독 무결성 검사 |
| RESTORE_TIMEOUT_SECONDS | 3600 | 사전 무결성 검사를 포함한 복구 |
| BACKUP_IDLE_SECONDS | 120 | MySQL 프로세스와 데이터 전송이 없거나 마지막 전송 후 종료를 기다리는 시간 |
| BACKUP_GRACE_SECONDS | 5 | 정상 종료 요청 후 강제 종료까지의 유예 시간 |

데이터가 계속 전송돼도 전체 제한은 연장되지 않는다. 무응답 시간은 MySQL 파이프에서 관측한 전송을 기준으로 한다. 큰 테이블 처리 중 전송이 오래 멈출 수 있으므로 실제 작업에 맞춰 조정한다. 로컬 파일 검증과 보관 파일 정리 중에는 단계별로 전체 제한 시간을 확인한다. OS에서 파일 작업 자체가 멈추면 해당 호출이 반환될 때까지 지연될 수 있다.

시간 초과 시 종료 코드 124와 표준 오류 로그를 확인한다. 작업이 중단되면 임시 파일과 작업 잠금을 정리한다. 보관 파일 정리 중에 제한 시간을 초과했다면 이미 검증을 마친 신규 백업이 남아 있을 수 있다. 복구 중단 시 격리 DB에는 일부 자료만 들어 있거나 권한 차단 SQL이 실행되지 않았을 수 있다. 해당 DB를 서비스에 연결하지 않고 원인을 확인한 후 다른 새 DB 이름으로 다시 복구한다. 기존 DB를 자동 삭제하지 않는다.

## 매일 현지 시각 02시 실행

```sh
mkdir -p "$HOME/Library/LaunchAgents" "$HOME/Library/Logs"
job="$HOME/Library/LaunchAgents/kr.fracs.backup.plist"
./java.sh ops.Backup schedule > "$job" &&
plutil -lint "$job" &&
launchctl bootstrap "gui/$(id -u)" "$job"
launchctl print "gui/$(id -u)/kr.fracs.backup"
```

로그인 세션이 필요하다. 로그아웃 중에는 실행되지 않는다. 무인 서버에서는 전용 서비스 계정으로 시스템 스케줄러에 같은 backup 명령과 환경을 등록한다. 경로 변경 시 기존 작업을 launchctl bootout으로 해제하고 재등록한다. 매일 ~/Library/Logs/fracs-backup*.log 및 마지막 성공 파일의 생성 시각을 확인한다. 실패 시 볼륨 마운트와 여유 공간, 소켓, 계정, 권한을 확인하고 재실행한다. 정상 일일 백업 사이의 변경은 최대 하루치 유실 가능하며 실패가 쌓이면 더 길어진다. 별도 장애 영역에 암호문을 복제하고 정기 복구 훈련을 한다.

## 장애 복구

1. 인증 및 등록 서비스를 중지하고 출입을 통제한다. 격리된 MySQL 인스턴스의 BACKUP_SOCKET과 BACKUP_CNF를 지정한다. 복구 계정은 신규 대상 스키마 생성, 데이터 적재와 수정, 프로시저·트리거 생성 권한이 필요하다. 해당 계정은 복구된 객체의 DEFINER가 되므로 최소 권한으로 유지한다.
2. 정상 백업 파일명과 사용하지 않은 DB 이름을 지정한다.

```sh
./java.sh ops.Backup verify "$file"
./java.sh ops.Backup restore "$file" fracs_recovery_drill01
```

3. 오류가 발생한 DB는 일부 데이터와 활성 권한이 남을 수 있다. 절대 연결하지 말고 격리한 채 새 이름으로 재시도한다. 성공 시 모든 사원 출입과 등록 계정이 비활성화된다. 잠금·승인·출입 이력과 최신 인사 원장을 대조한다. 백업 이후 퇴사자는 관리 절차로 재반영해 중앙 얼굴을 폐기한다. 잠금 및 권한 변경도 재반영한다.
4. 계정과 GRANT를 별도로 재구성하고 EMPLOYEE_DB_URL과 FACE_REGISTRY_DB 등 연결 설정을 복구 DB로 맞춘다. 검증된 지점 등록 계정만 활성화한다. 중앙 유지보수 환경에서 지점별로 올바른 키와 빈 dataset 또는 검증된 기존 폴더로 `./java.sh registration.Maintenance restore-missing`을 실행한다. 기존 파일 불일치 시 중단되며 중앙에 없는 잔여 파일은 별도로 점검한다. 실패 시 원인 해결 후 재실행할 수 있다.
5. 서버 시작 전 자가진단, 퇴사자 파일 정리, 테스트 사원 인증 및 차단 확인 후 승인된 권한만 관리 절차로 복구하고 서비스를 재개한다. 백업 작업도 새 DB에 맞춘다. 자동 운영 전환은 수행하지 않는다.

검증은 프로젝트 루트에서 `bash tests/java.sh`와 `bash tests/registry_mysql.sh`로 실행한다. 후자는 로컬 MySQL, JDK 24, GUI 세션과 기존 ORL 테스트 자산이 필요하다.
