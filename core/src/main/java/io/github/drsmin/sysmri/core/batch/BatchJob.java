package io.github.drsmin.sysmri.core.batch;

import java.util.List;

/**
 * 배치 작업 하나(D-121): 스케줄 사실(또는 스케줄을 못 찾은 배치 진입점·Spring Batch 잡)과 거기서 닿는 테이블.
 *
 * @param name 이름
 * @param kind 종류(scheduled·quartz·crontab·controlm·batch-job·entry …)
 * @param language 언어 플러그인
 * @param location 위치(파일:줄)
 * @param cron 실행 시각(모르면 null)
 * @param reads 읽는 테이블(이름 순)
 * @param writes 쓰는 테이블(이름 순)
 * @param after 명시한 앞 작업(이름)
 * @param targets 실행 대상(클래스·메서드·셸·잡·스텝)
 * @param unresolved 찾지 못한 대상
 * @param lock 중복 실행 막기(없으면 빈 문자열)
 * @param stats 실측(이력이 없으면 null)
 */
public record BatchJob(
    String name,
    String kind,
    String language,
    String location,
    Cron cron,
    List<String> reads,
    List<String> writes,
    List<String> after,
    List<String> targets,
    List<String> unresolved,
    String lock,
    BatchHistory.Stats stats) {

  public BatchJob {
    reads = List.copyOf(reads);
    writes = List.copyOf(writes);
    after = List.copyOf(after);
    targets = List.copyOf(targets);
    unresolved = List.copyOf(unresolved);
  }

  /** 언제 도는지 사람 말(모르면 까닭). */
  public String when() {
    if (cron == null) {
      return "모름(외부 스케줄러)";
    }
    return cron.ok() ? cron.human() : cron.text() + " (" + cron.error() + ")";
  }

  /** 첫 시작 분(모르면 큰 값 — 정렬용). */
  public int first() {
    if (cron == null || !cron.ok() || cron.minutes().isEmpty()) {
      return Integer.MAX_VALUE;
    }
    return cron.minutes().nextSetBit(0);
  }
}
