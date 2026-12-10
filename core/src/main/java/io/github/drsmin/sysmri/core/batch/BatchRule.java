package io.github.drsmin.sysmri.core.batch;

import java.util.Arrays;
import java.util.List;

/**
 * 배치·스케줄 점검 규칙(D-121). 소견을 낼지·확인 수준은 코드가, 중요도·끄기는 결과서 기준 파일({@code batch.<id>.level[.<갈래>]}·{@code
 * .off})이 정한다.
 */
public enum BatchRule {
  WRITE_OVERLAP(
      "write.overlap",
      "같은 시간대 같은 테이블 쓰기",
      "실행 시간이 겹치는 두 배치가 같은 테이블을 쓴다. 행·테이블 잠금 대기, 교착(deadlock), 한쪽이 다른 쪽 결과를 덮어쓰는 일이 생긴다.",
      "두 작업을 스케줄러의 선후 조건으로 묶거나 시간대를 떼고, 같은 행을 건드리면 처리 범위(지점·계좌 끝자리 등)를 나눈다."),
  ORDER_IMPLICIT(
      "order.implicit",
      "시간 간격에 기댄 선후 관계",
      "앞 배치가 쓴 테이블을 뒤 배치가 읽는데, 둘 사이에 선후 조건이 없고 시작 시각 차이만 있다. 앞 작업이 늦어지면 뒤 작업이 덜 된 자료를 읽는다(역순이면 전 회차 자료를 읽는다).",
      "스케줄러 선후 조건(Control-M 조건·Spring Batch 스텝 순서·잡 체인)으로 묶고, 뒤 작업은 앞 작업 완료 표시(마감 테이블·상태 값)를 확인하고 시작한다."),
  ONLINE_LOCK(
      "online.lock",
      "온라인 시간대 배치 잠금 경합",
      "업무 시간(기준 batch.online.hours)에 도는 배치가 온라인 화면·API·거래가 쓰거나 읽는 테이블을 쓴다. 대량 UPDATE·DELETE 는 잠금을 오래 잡아 온라인 응답이 늦어지거나 시간 초과가 난다.",
      "온라인 시간 밖으로 옮기거나, 건수를 나눠 짧게 커밋하고, 조건 없는 대량 변경은 범위를 나눈다. 꼭 낮에 돌아야 하면 온라인 거래와 같은 순서로 행을 잠근다."),
  CLUSTER_LOCK(
      "cluster.lock",
      "여러 서버 중복 실행 방지 없음",
      "애플리케이션 안 스케줄러(@Scheduled·Quartz 메모리 저장·node-cron·APScheduler)는 서버(인스턴스)마다 따로 돈다. 이중화·다중 인스턴스로 띄우면 같은 배치가 서버 수만큼 동시에 돌아 같은 자료를 두 번 처리한다.",
      "분산 잠금(ShedLock @SchedulerLock 등)·Quartz JDBC 저장소 클러스터(isClustered=true)를 쓰거나 배치 전용 서버 한 대에서만 켠다(설정 값으로 끄고 켜기)."),
  OVERRUN(
      "overrun",
      "앞 실행이 끝나기 전에 다시 돈다",
      "실행 간격보다 오래 걸리거나 동시 실행을 막지 않은 작업이라, 앞 실행이 끝나기 전에 다음 실행이 시작돼 같은 자료를 겹쳐 처리한다.",
      "Quartz 는 @DisallowConcurrentExecution, Spring 은 fixedDelay(끝난 뒤 간격)·단일 스레드, 비동기(@Async)는 잠금으로 겹침을 막고, 간격을 실측 소요 시간보다 넉넉히 잡는다."),
  RESTART(
      "restart",
      "재시작·재실행 대비 없음",
      "실패한 배치를 다시 돌릴 때를 대비하지 않았다: 재시작을 막았거나(preventRestart·restartable=false), 같은 테이블에 INSERT 만 해 다시 돌리면 같은 자료가 두 번 들어간다(멱등성 없음).",
      "재실행해도 결과가 같게 만든다: MERGE·UPSERT·기준일 단위 삭제 후 적재, 처리 완료 표시, Spring Batch 는 재시작 가능 잡과 읽은 위치 저장(ItemStream)."),
  COMMIT_INTERVAL(
      "commit.interval",
      "커밋 간격이 알맞지 않다",
      "청크 크기(커밋 간격)가 1 이면 건마다 커밋해 느리고, 지나치게 크면 롤백 범위·잠금 시간·메모리가 커진다. 청크 없는 태스클릿에서 테이블을 쓰면 전체가 한 트랜잭션이라 실패 시 전부 되돌리고 잠금도 끝까지 잡는다.",
      "청크 크기를 수백~수천 건으로 잡고(기준 batch.commit.max), 대량 쓰기 태스클릿은 청크 스텝(읽기·처리·쓰기)으로 바꾸거나 범위를 나눠 커밋한다."),
  CRON_CHECK(
      "cron.check",
      "실행 시각 식 확인",
      "cron 식을 해석할 수 없거나(칸 수·범위 오류), 설정 값 자리 표시자를 풀지 못해 실제 시각을 모르거나, 1분 이하로 너무 자주 돌며 테이블을 쓴다.",
      "식을 바로잡고 설정 파일의 값을 확인한다. 자주 도는 쓰기 작업은 이벤트(메시지·변경 감지) 방식이나 간격 늘리기를 검토한다."),
  LONG_RUN(
      "long.run",
      "실측: 오래 걸리거나 자주 실패",
      "실행 이력에서 소요 시간 상위(p95)가 기준(batch.long.minutes)을 넘거나, 온라인 시작 시각을 넘겨 끝나거나, 실패 비율이 기준(batch.fail.rate)을 넘는다.",
      "오래 걸리는 단계(SQL·건별 처리)를 찾아 튜닝하고(SQL 튜닝 장과 대조), 업무 시작 전 마감이 필요하면 시작을 당기거나 나눠 돌린다. 실패 원인은 로그·재시작 지점과 함께 본다.");

  private final String id;
  private final String title;
  private final String why;
  private final String advice;

  BatchRule(String id, String title, String why, String advice) {
    this.id = id;
    this.title = title;
    this.why = why;
    this.advice = advice;
  }

  public String id() {
    return id;
  }

  public String title() {
    return title;
  }

  public String why() {
    return why;
  }

  public String advice() {
    return advice;
  }

  public static BatchRule of(String id) {
    for (BatchRule r : values()) {
      if (r.id.equals(id)) {
        return r;
      }
    }
    throw new IllegalArgumentException(
        "모르는 배치 규칙: " + id + " (있는 것: " + String.join(", ", ids()) + ")");
  }

  public static List<String> ids() {
    return Arrays.stream(values()).map(BatchRule::id).toList();
  }
}
