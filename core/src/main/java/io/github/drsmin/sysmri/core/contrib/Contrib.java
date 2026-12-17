package io.github.drsmin.sysmri.core.contrib;

import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 담당자·지식 분포(D-127) 결과: 형상 이력(커밋·지금 줄의 주인)을 코드 그래프의 업무 묶음·모듈·거래·파일에 겹쳐 "누가 무엇을 아는가" 와 그 위험을 본다. 사람
 * 순위가 아니라 지식이 어디에 몰렸는지를 보려는 것이다. 같은 이력·같은 그래프·같은 기준 → 같은 답(시각은 기준 커밋 시각으로 잰다).
 *
 * @param summary 요약
 * @param people 사람별(지금 줄 많은 순)
 * @param groups 업무 묶음별 담당
 * @param modules 모듈별 담당(모듈이 하나면 빈 목록)
 * @param transactions 거래별 담당
 * @param hotspots 최근 자주 바뀐 파일(커밋 많은 순)
 * @param excluded 기여로 세지 않은 커밋(대량·포맷·이관)
 * @param findings 소견
 * @param notes 모을 때 남긴 말·얕은 복제 등
 * @param review 사람별 기여 요약(D-138, 기간 안)
 */
public record Contrib(
    Contrib.Summary summary,
    List<Contrib.Person> people,
    List<Contrib.Unit> groups,
    List<Contrib.Unit> modules,
    List<Contrib.Unit> transactions,
    List<Contrib.FileStat> hotspots,
    List<Contrib.Excluded> excluded,
    List<ContribFinding> findings,
    List<String> notes,
    Contrib.Review review) {

  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /** 사람 아님·대량 변경 줄을 묶어 부르는 이름. */
  public static final String UNKNOWN = "(대량 변경·공용 계정)";

  /**
   * 요약.
   *
   * @param commits 이력의 커밋(병합 제외)
   * @param counted 기여로 센 커밋
   * @param bulk 뺀 대량·포맷 커밋
   * @param people 사람 수(봇·공용 계정 제외)
   * @param active 최근 활동 중인 사람
   * @param files 지금 줄을 센 파일
   * @param lines 지금 줄(전부)
   * @param unknownLines 주인 모르는 줄(대량 변경·공용 계정·봇)
   * @param busFactor 시스템 버스 팩터(지금 줄 절반을 덮는 최소 인원)
   * @param activeShare 활동 중인 사람이 쓴 줄 비율(주인 아는 줄 중)
   * @param from 첫 커밋 날짜
   * @param to 기준 커밋 날짜
   * @param shallow 얕은 복제
   */
  public record Summary(
      int commits,
      int counted,
      int bulk,
      int people,
      int active,
      int files,
      int lines,
      int unknownLines,
      int busFactor,
      double activeShare,
      String from,
      String to,
      boolean shallow) {

    public int knownLines() {
      return lines - unknownLines;
    }
  }

  /**
   * 사람 하나.
   *
   * @param name 이름(익명이면 "개발자 A")
   * @param identities 묶인 이름·메일 수
   * @param commits 센 커밋
   * @param added 더한 줄
   * @param deleted 지운 줄
   * @param files 손댄 파일
   * @param days 커밋한 날 수
   * @param first 첫 커밋 날짜
   * @param last 마지막 커밋 날짜
   * @param active 최근 활동 중
   * @param owned 지금 줄 중 이 사람이 마지막으로 쓴 줄
   * @param share 그 비율(주인 아는 줄 중)
   * @param main 주 담당 업무 묶음(이 사람이 가장 많이 쓴 묶음, 최대 3)
   */
  public record Person(
      String name,
      int identities,
      int commits,
      int added,
      int deleted,
      int files,
      int days,
      String first,
      String last,
      boolean active,
      int owned,
      double share,
      List<String> main) {}

  /** 사람 하나의 몫. */
  public record Share(String name, int lines, double share, boolean active) {}

  /**
   * 업무 묶음·모듈·거래 하나의 담당.
   *
   * @param kind 종류(업무 묶음·모듈·거래)
   * @param name 이름
   * @param files 파일 수(이력에 있는 것)
   * @param lines 지금 줄
   * @param known 그중 주인 아는 줄(대량 변경·공용 계정 제외)
   * @param owners 주인(줄 많은 순, 최대 3)
   * @param people 이 단위에 줄이 있는 사람 수
   * @param busFactor 버스 팩터
   * @param activeShare 활동 중인 사람이 쓴 줄 비율
   * @param last 마지막 변경 날짜
   * @param commits 센 커밋 수(최근 churn.days)
   * @param writes 테이블을 쓰는 거래가 있다
   */
  public record Unit(
      String kind,
      String name,
      int files,
      int lines,
      int known,
      List<Share> owners,
      int people,
      int busFactor,
      double activeShare,
      String last,
      int commits,
      boolean writes) {

    public Share top() {
      return owners.isEmpty() ? null : owners.get(0);
    }
  }

  /** 최근 자주 바뀐 파일. */
  public record FileStat(
      String path, int commits, int authors, int lines, int complexity, Share owner, String last) {}

  /** 기여로 세지 않은 커밋. */
  public record Excluded(
      String id, String date, String author, int files, int lines, String reason, String subject) {}

  /**
   * 사람별 기여 요약(D-138): 사후 평가·업무 회고에서 "누가 기간 안에 무엇을 얼마나 했나" 를 한 표로 본다. 양은 기간 안 커밋에서, 남은 줄은 지금
   * 코드(blame) 중 기간 안 커밋이 쓴 줄에서 센다.
   *
   * @param period 기간 표시(열린 끝은 이력 날짜로 채움)
   * @param whole 기간을 주지 않아 이력 전체
   * @param people 사람별(이름순)
   * @param identities 묶인 이름·메일(별칭 합치기 확인용, 익명이면 빈 목록)
   */
  public record Review(
      String period,
      boolean whole,
      List<Contributor> people,
      List<Identity> identities,
      List<AiUse> ai) {

    public Review {
      people = List.copyOf(people);
      identities = List.copyOf(identities);
      ai = ai == null ? List.of() : List.copyOf(ai);
    }

    public static Review none() {
      return new Review("", true, List.of(), List.of(), List.of());
    }
  }

  /**
   * AI 도우미 하나의 기여(D-154). 사람 몫을 깎지 않고 따로 센다 — 같은 줄이 커밋한 사람 몫에도 있다.
   *
   * @param tool 도구 이름(기준 contrib.ai.tools)
   * @param commits 기간 안 함께 쓴 커밋(Co-authored-by·Generated with 등) + 직접 쓴 커밋
   * @param authored 그중 AI 가 작성자인 커밋(에이전트가 직접 커밋)
   * @param lines 그 커밋들의 더한·지운 줄
   * @param people 함께 쓴 사람 수
   * @param current 지금 코드 중 그 커밋들이 남긴 줄(기간 무관)
   * @param share 지금 줄 중 비율
   */
  public record AiUse(
      String tool, int commits, int authored, int lines, int people, int current, double share) {}

  /**
   * 기간 안 한 사람의 기여.
   *
   * @param name 이름
   * @param identities 묶인 이름·메일 수
   * @param active 최근 활동 중(기준 커밋 기준)
   * @param commits 기간 안 센 커밋(대량·포맷 제외)
   * @param added 더한 줄
   * @param deleted 지운 줄
   * @param files 손댄 파일
   * @param days 커밋한 날
   * @param first 기간 안 첫 커밋
   * @param last 기간 안 마지막 커밋
   * @param survived 기간 안 이 사람 커밋이 쓴 줄 중 지금 코드에 남은 줄
   * @param survival 남은 비율(survived / added, 더한 줄이 없으면 -1)
   * @param owned 지금 코드 중 이 사람이 마지막으로 쓴 줄(기간 무관)
   * @param share 그 비율(주인 아는 줄 중)
   * @param testShare 더한 줄 중 시험 코드 비율(더한 줄이 없으면 -1)
   * @param modules 많이 바꾼 모듈(최대 3, "이름 비율")
   * @param groups 많이 바꾼 업무 묶음(최대 3, "이름 비율")
   * @param transactions 손댄 거래 수(거래가 닿는 파일을 바꿈)
   * @param bulk 기간 안 기여로 세지 않은 대량·포맷 커밋
   * @param merges 기간 안 머지한 MR(첫 부모 줄기의 머지 커밋, D-140) — 검토·승인 몫, 줄로는 세지 않음
   * @param estimated 더한·지운 줄 중 스쿼시 커밋을 원래 작성자별로 나눈 추정 몫(D-153)
   * @param estimatedOwned 지금 줄 중 추정 몫
   * @param aiCommits 기간 안 커밋 중 AI 도우미와 함께 쓴 것(D-154)
   * @param aiLines 그 커밋들의 더한·지운 줄(사람 몫에 그대로 들어 있다)
   */
  public record Contributor(
      String name,
      int identities,
      boolean active,
      int commits,
      int added,
      int deleted,
      int files,
      int days,
      String first,
      String last,
      int survived,
      double survival,
      int owned,
      double share,
      double testShare,
      List<String> modules,
      List<String> groups,
      int transactions,
      int bulk,
      int merges,
      int estimated,
      int estimatedOwned,
      int aiCommits,
      int aiLines) {

    public Contributor {
      modules = List.copyOf(modules);
      groups = List.copyOf(groups);
    }
  }

  /** git 에 남은 이름·메일 하나가 누구로 묶였나. */
  public record Identity(String name, String email, String person, int commits) {}

  public Contrib {
    review = review == null ? Review.none() : review;
    people = List.copyOf(people);
    groups = List.copyOf(groups);
    modules = List.copyOf(modules);
    transactions = List.copyOf(transactions);
    hotspots = List.copyOf(hotspots);
    excluded = List.copyOf(excluded);
    findings = List.copyOf(findings);
    notes = List.copyOf(notes);
  }

  /**
   * 계산.
   *
   * @param groupOf 진입점 파일 → 업무 묶음 이름(null 이면 묶음 표 없음)
   * @param modules 모듈 뿌리 경로(둘 이상일 때만 모듈 표)
   */
  public static Contrib of(
      io.github.drsmin.sysmri.core.model.CodeGraph g,
      GitHistory h,
      ContribConfig cfg,
      ContribAuthors authors,
      java.util.function.Function<String, String> groupOf,
      List<String> modules) {
    return of(g, h, cfg, authors, new Scope(groupOf, modules, ContribPeriod.ALL));
  }

  /**
   * 무엇에 겹치나.
   *
   * @param groupOf 진입점 파일 → 업무 묶음 이름(null 이면 묶음 표 없음)
   * @param modules 모듈 뿌리 경로(둘 이상일 때만 모듈 표)
   * @param period 사람별 기여 요약 기간(D-138) — 지식 분포·소견은 늘 지금 코드 전체
   */
  public record Scope(
      java.util.function.Function<String, String> groupOf,
      List<String> modules,
      ContribPeriod period) {

    public Scope {
      modules = modules == null ? List.of() : List.copyOf(modules);
      period = period == null ? ContribPeriod.ALL : period;
    }
  }

  /** 기간을 준 계산. */
  public static Contrib of(
      io.github.drsmin.sysmri.core.model.CodeGraph g,
      GitHistory h,
      ContribConfig cfg,
      ContribAuthors authors,
      Scope scope) {
    return new ContribRun(g, h, cfg, authors, scope).run();
  }

  /** 이력이 없다(--git·--git-history 를 주지 않음). */
  public boolean empty() {
    return summary.commits() == 0 && summary.files() == 0;
  }

  public static int rank(String level) {
    int i = LEVELS.indexOf(level);
    return i < 0 ? LEVELS.size() : i;
  }

  public Map<String, Long> byLevel() {
    Map<String, Long> m = new LinkedHashMap<>();
    LEVELS.forEach(l -> m.put(l, 0L));
    findings.forEach(f -> m.merge(f.level(), 1L, Long::sum));
    return m;
  }

  public Map<Certainty, Long> byCertainty() {
    Map<Certainty, Long> m = new LinkedHashMap<>();
    for (Certainty c : Certainty.values()) {
      m.put(c, 0L);
    }
    findings.forEach(f -> m.merge(f.certainty(), 1L, Long::sum));
    return m;
  }

  public Map<ContribRule, Long> byRule() {
    Map<ContribRule, Long> m = new TreeMap<>();
    findings.forEach(f -> m.merge(f.rule(), 1L, Long::sum));
    return m;
  }
}
