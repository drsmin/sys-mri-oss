package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.stack.StackVuln;
import io.github.drsmin.sysmri.core.vuln.VulnVersion;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 간추린 결과서(D-100)에만 있는 절: 종합 소견의 "업무 묶음 한눈에"·"먼저 볼 거래", 기술 스택의 "라이브러리별 취약점". 거래가 수백·수천인 시스템도 앞 몇 쪽에서
 * 어디가 크고 어렵고 위험한지 보이게 한다.
 */
final class MriBrief {

  private static final List<String> SEVERITIES =
      List.of("CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN");

  private MriBrief() {}

  /** 종합 소견에 붙는 집계 두 절. */
  static void summary(MriInput in, MriGroups g, int limit, List<Block> b) {
    Classification c = in.patterns();
    List<TransactionScore> scores = in.difficulty().transactions();
    if (c.transactions().isEmpty() && scores.isEmpty()) {
      return;
    }
    MriCriteria k = in.criteria();
    b.add(new Heading("업무 묶음 한눈에"));
    Map<String, List<Transaction>> txs =
        MriGroups.collect(c.transactions(), t -> g.of(t.location()));
    Map<String, List<TransactionScore>> sc = MriGroups.collect(scores, t -> g.of(t.location()));
    Set<String> review = new TreeSet<>();
    c.reviewQueue(c.rules().threshold()).forEach(t -> review.add(t.entry()));
    List<String> names = new ArrayList<>(txs.keySet());
    sc.keySet().stream().filter(n -> !txs.containsKey(n)).forEach(names::add);
    List<List<String>> rows = new ArrayList<>();
    for (String name : names) {
      rows.add(
          row(
              name,
              txs.getOrDefault(name, List.of()),
              sc.getOrDefault(name, List.of()),
              review,
              k));
    }
    String example = names.isEmpty() ? "" : g.where(names.get(0));
    MriChapters.text(
        b,
        f(
                "거래 {0}건을 업무 묶음 {1}개로 모았다. 묶음은 진입점 파일의 폴더(패키지)로 나눈다",
                Math.max(c.transactions().size(), scores.size()), names.size())
            + (example.isEmpty() ? "" : f("(예: {0} = {1})", names.get(0), example))
            + (g.applied().isEmpty()
                ? ""
                : f(
                    ". 업무명은 대응표 {0}{1} 그대로이고 표에 없는 묶음은 폴더 이름이다(부록 '업무명 대응표')",
                    k.groupNames().version(), k.groupNames().draft() ? t("(확인 전 초안)") : ""))
            + t(". 거래 수가 많은 묶음부터, 평균·최고는 현대화 난이도 점수다. 거래별 목록은 xlsx '거래 목록'·'거래별 난이도' 시트."));
    b.addAll(
        MriChapters.brief(
            "업무 묶음",
            f("검토 대상 = 패턴과 어긋나 사람이 볼 거래. 쓰는 테이블 = 생성·변경·삭제하는 테이블 수. 고난도 = {0}점 이상.", k.gradeHigh()),
            List.of("업무 묶음", "거래", "패턴", "검토 대상", "쓰는 테이블", "평균", "최고", "고난도", "빠른 성과"),
            rows,
            limit,
            5));
    if (!scores.isEmpty()) {
      firstLook(g, scores, in.criteria().voice().term("screen"), b);
    }
  }

  /** 업무 묶음 한 줄. */
  private static List<String> row(
      String name,
      List<Transaction> ts,
      List<TransactionScore> ss,
      Set<String> review,
      MriCriteria k) {
    Map<String, Integer> pats = new TreeMap<>();
    Set<String> writes = new TreeSet<>();
    for (Transaction t : ts) {
      pats.merge(t.pattern() == null ? "미분류" : t.pattern().id(), 1, Integer::sum);
      t.endpoints().stream()
          .filter(e -> e.crud().matches(".*[CUD].*"))
          .forEach(e -> writes.add(e.table()));
    }
    int avg = (int) Math.round(ss.stream().mapToInt(TransactionScore::score).average().orElse(0));
    int max = ss.stream().mapToInt(TransactionScore::score).max().orElse(0);
    long hard = ss.stream().filter(s -> s.score() >= k.gradeHigh()).count();
    long quick = ss.stream().filter(TransactionScore::quickWin).count();
    String none = ss.isEmpty() ? "-" : null;
    return List.of(
        name,
        String.valueOf(Math.max(ts.size(), ss.size())),
        top(pats, 2),
        String.valueOf(ts.stream().filter(t -> review.contains(t.entry())).count()),
        String.valueOf(writes.size()),
        none != null ? none : String.valueOf(avg),
        none != null ? none : String.valueOf(max),
        count((int) hard),
        count((int) quick));
  }

  /** 먼저 볼 거래: 어려운 거래·빠른 성과 상위. */
  private static void firstLook(
      MriGroups g, List<TransactionScore> scores, String screen, List<Block> b) {
    b.add(new Heading("먼저 볼 거래"));
    List<TransactionScore> hard = new ArrayList<>(scores);
    hard.sort(
        (x, y) ->
            x.score() != y.score()
                ? Integer.compare(y.score(), x.score())
                : Integer.compare(x.rank(), y.rank()));
    List<List<String>> hr = new ArrayList<>();
    for (TransactionScore t : hard.subList(0, Math.min(MriDetail.TOP, hard.size()))) {
      hr.add(List.of(t.name(), g.of(t.location()), String.valueOf(t.score()), factors(t, 2)));
    }
    b.add(
        MriChapters.table(
            f("어려운 거래 상위 {0}", hr.size()),
            "현대화에 가장 손이 많이 갈 거래. 전체 순위는 xlsx '거래별 난이도' 시트.",
            List.of(screen, "업무 묶음", "총점", "주요 항목"),
            hr,
            Integer.MAX_VALUE,
            2));
    List<List<String>> qr = new ArrayList<>();
    List<TransactionScore> quick = scores.stream().filter(TransactionScore::quickWin).toList();
    for (TransactionScore t : quick.subList(0, Math.min(MriDetail.TOP, quick.size()))) {
      qr.add(
          List.of(
              String.valueOf(t.rank()), t.name(), g.of(t.location()), String.valueOf(t.score())));
    }
    if (!qr.isEmpty()) {
      b.add(
          MriChapters.table(
              f("빠른 성과 후보 상위 {0}", qr.size())
                  + (quick.size() > qr.size() ? f(" (전체 {0}건)", quick.size()) : ""),
              "먼저 옮겨 절차를 굳히기 좋은 쉬운 거래(현대화 순서).",
              List.of("순서", screen, "업무 묶음", "총점"),
              qr,
              Integer.MAX_VALUE,
              3));
    }
  }

  /** 라이브러리(좌표·버전)마다 심각도별 공지 수와 모두 고친 버전. 패치 계획은 공지가 아니라 라이브러리 단위로 세운다. */
  static void vulnByLibrary(Collection<List<StackVuln>> groups, int limit, List<Block> b) {
    Map<String, List<StackVuln>> libs = new LinkedHashMap<>();
    for (List<StackVuln> g : groups) {
      StackVuln v = g.get(0);
      libs.computeIfAbsent(v.match().coord() + "\t" + v.match().version(), x -> new ArrayList<>())
          .add(v);
    }
    List<Lib> out = new ArrayList<>();
    for (List<StackVuln> vs : libs.values()) {
      out.add(lib(vs));
    }
    libTable(groups.size(), out, limit, b);
  }

  private record Lib(
      String coord, String version, Map<String, Integer> counts, String fixed, int worst) {}

  private static Lib lib(List<StackVuln> vs) {
    {
      Map<String, Integer> counts = new HashMap<>();
      String fixed = "";
      boolean unfixed = false;
      for (StackVuln v : vs) {
        counts.merge(v.match().advisory().severity(), 1, Integer::sum);
        String f = v.match().fixed();
        if (f.isEmpty()) {
          unfixed = true;
        } else if (fixed.isEmpty() || VulnVersion.compare(f, fixed) > 0) {
          fixed = f;
        }
      }
      int worst = SEVERITIES.size();
      for (int i = SEVERITIES.size() - 1; i >= 0; i--) {
        if (counts.containsKey(SEVERITIES.get(i))) {
          worst = i;
        }
      }
      String fx = fixed.isEmpty() ? "-" : f("{0} 이상", fixed) + (unfixed ? t(" (일부 고친 판 없음)") : "");
      return new Lib(vs.get(0).match().coord(), vs.get(0).match().version(), counts, fx, worst);
    }
  }

  private static void libTable(int advisories, List<Lib> out, int limit, List<Block> b) {
    out.sort(
        (x, y) -> {
          for (int i = 0; i < SEVERITIES.size(); i++) {
            int a = x.counts().getOrDefault(SEVERITIES.get(i), 0);
            int c = y.counts().getOrDefault(SEVERITIES.get(i), 0);
            if (a != c) {
              return Integer.compare(c, a);
            }
          }
          return x.coord().compareTo(y.coord());
        });
    List<List<String>> rows = new ArrayList<>();
    for (Lib l : out) {
      int low =
          l.counts().getOrDefault("MEDIUM", 0)
              + l.counts().getOrDefault("LOW", 0)
              + l.counts().getOrDefault("UNKNOWN", 0);
      rows.add(
          List.of(
              MriChapters.SEVERITY.get(SEVERITIES.get(Math.min(l.worst(), SEVERITIES.size() - 1))),
              l.coord().replaceFirst("^Maven:", ""),
              l.version(),
              count(l.counts().get("CRITICAL")),
              count(l.counts().get("HIGH")),
              count(low),
              l.fixed()));
    }
    b.addAll(
        MriChapters.brief(
            "라이브러리별 취약점",
            f(
                "공지 {0}건을 라이브러리 {1}개로 모았다. 모두 고친 버전 = 그 라이브러리의 공지를 다 고치는 가장 낮은 버전.",
                advisories, rows.size()),
            List.of("최고 심각도", "라이브러리", "버전", "치명", "높음", "중간·낮음", "모두 고친 버전"),
            rows,
            Math.min(MriDetail.TOP * 2, limit),
            0));
  }

  private static String count(Integer n) {
    return n == null || n == 0 ? "" : String.valueOf(n);
  }

  private static String top(Map<String, Integer> counts, int max) {
    List<Map.Entry<String, Integer>> es = new ArrayList<>(counts.entrySet());
    es.sort(
        (x, y) ->
            x.getValue().equals(y.getValue())
                ? x.getKey().compareTo(y.getKey())
                : y.getValue() - x.getValue());
    String s =
        es.stream()
            .limit(max)
            .map(e -> t(e.getKey()) + " " + e.getValue())
            .collect(Collectors.joining(" · "));
    return es.size() > max ? f("{0} 외", s) : s;
  }

  private static String factors(TransactionScore t, int max) {
    return t.factors().stream()
        .filter(f -> f.points() > 0)
        .sorted((a, b) -> Integer.compare(b.points(), a.points()))
        .limit(max)
        .map(f -> t(f.label()) + " " + f.count())
        .collect(Collectors.joining(", "));
  }
}
