package io.github.drsmin.sysmri.core.fix;

import io.github.drsmin.sysmri.core.agent.AgentFinding;
import io.github.drsmin.sysmri.core.agent.AgentTuning;
import io.github.drsmin.sysmri.core.batch.Batch;
import io.github.drsmin.sysmri.core.batch.BatchFinding;
import io.github.drsmin.sysmri.core.infra.Infra;
import io.github.drsmin.sysmri.core.infra.InfraConfig;
import io.github.drsmin.sysmri.core.infra.InfraFinding;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.privacy.Privacy;
import io.github.drsmin.sysmri.core.privacy.PrivacyFinding;
import io.github.drsmin.sysmri.core.quality.Quality;
import io.github.drsmin.sysmri.core.quality.QualityConfig;
import io.github.drsmin.sysmri.core.quality.QualityFinding;
import io.github.drsmin.sysmri.core.security.Sast;
import io.github.drsmin.sysmri.core.security.SastFinding;
import io.github.drsmin.sysmri.core.stack.StackVuln;
import io.github.drsmin.sysmri.core.tuning.SqlFinding;
import io.github.drsmin.sysmri.core.vuln.Advisory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 분석 세트마다 결과서와 같은 계산(같은 기준·실측)으로 소견을 받아 작업으로 옮긴다(D-125). */
final class FixCollect {

  private FixCollect() {}

  static List<FixTask> all(MriInput in) {
    List<FixTask> out = new ArrayList<>();
    sast(in, out);
    privacy(in, out);
    vulns(in, out);
    sql(in, out);
    batch(in, out);
    infra(in, out);
    quality(in, out);
    agent(in, out);
    return out;
  }

  private static void sast(MriInput in, List<FixTask> out) {
    for (SastFinding f : Sast.of(in.graph(), in.criteria().sast()).findings()) {
      out.add(
          new FixDraft(FixArea.SAST, f.rule().id())
              .variant(f.variant())
              .rule(f.rule().title(), f.rule().cwe(), f.rule().why(), f.rule().advice())
              .grade(f.level(), f.certainty().label())
              .at(f.location(), f.owner())
              .evidence(f.evidence(), sastNote(f))
              .entries(f.entries())
              .build());
    }
  }

  /** 외부 도구가 함께 짚었으면 그 도구·규칙 id 를 근거에 붙인다(D-144). */
  private static String sastNote(SastFinding f) {
    if (f.tools().size() == 1 && f.tools().get(0).equals(SastFinding.SELF)) {
      return f.note();
    }
    String t = "도구: " + String.join(" + ", f.tools());
    if (!f.toolRules().isEmpty()) {
      t += " (" + String.join(", ", f.toolRules()) + ")";
    }
    return f.note().isEmpty() ? t : f.note() + " · " + t;
  }

  private static void privacy(MriInput in, List<FixTask> out) {
    for (PrivacyFinding f : Privacy.of(in.graph(), in.criteria().privacy()).findings()) {
      out.add(
          new FixDraft(FixArea.PRIVACY, f.rule().id())
              .variant(f.variant())
              .rule(f.rule().title(), f.rule().law(), f.rule().why(), f.rule().advice())
              .grade(f.level(), f.certainty().label())
              .at(f.location(), f.owner())
              .evidence(
                  (f.kind() == null ? "" : f.kind().label() + " · ") + FixTask.nz(f.evidence()),
                  f.note())
              .entries(f.entries())
              .build());
    }
  }

  /** 취약점은 라이브러리(좌표·판) 하나가 작업 하나 — 올리면 CVE 여럿이 한 번에 풀린다. */
  private static void vulns(MriInput in, List<FixTask> out) {
    Map<String, List<StackVuln>> byLib = new LinkedHashMap<>();
    for (StackVuln v : in.stack().vulnerabilities()) {
      byLib
          .computeIfAbsent(v.match().coord() + " " + v.match().version(), k -> new ArrayList<>())
          .add(v);
    }
    byLib.forEach((lib, vs) -> out.add(vuln(lib, vs)));
  }

  private static FixTask vuln(String lib, List<StackVuln> vs) {
    int top = 0;
    boolean exact = true;
    Set<String> ids = new LinkedHashSet<>();
    Set<String> fixed = new LinkedHashSet<>();
    for (StackVuln v : vs) {
      Advisory a = v.match().advisory();
      top = Math.max(top, Advisory.rank(a.severity()));
      exact &= v.match().exact();
      ids.add(a.primaryId() + "(" + a.severity() + ")");
      if (v.match().fixed() != null && !v.match().fixed().isBlank()) {
        fixed.add(v.match().fixed());
      }
    }
    String level = top >= 3 ? "높음" : top == 2 ? "중간" : "참고";
    List<String> shown = new ArrayList<>(ids).subList(0, Math.min(8, ids.size()));
    String evidence =
        String.join(", ", shown) + (ids.size() > shown.size() ? " 외 " + (ids.size() - 8) : "");
    String advice =
        fixed.isEmpty()
            ? "고친 판이 번들에 없다 — 대체 라이브러리나 예외(--vuln-exceptions, 사유·만료일)로 정리한다."
            : "판을 "
                + (fixed.size() == 1
                    ? fixed.iterator().next()
                    : String.join("·", fixed) + " 중 가장 높은 것")
                + " 이상으로 올린다. 부모 pom·BOM 이 관리하면 그 판을 올리고, 직접 선언한 곳만 바꿔 다른"
                + " 의존성이 끌어온 판이 남지 않게 한다. API 가 바뀌는 큰 판 올림이면 컴파일·시험으로 확인한다.";
    return new FixDraft(FixArea.VULN, "vuln.upgrade")
        .rule(
            "취약한 라이브러리",
            vs.get(0).match().advisory().primaryId(),
            vs.get(0).match().advisory().summary(),
            advice)
        .grade(level, exact ? "확정(문장)" : "추정")
        .at(vs.get(0).location(), lib)
        .evidence(evidence, "CVE·권고 " + ids.size() + "건")
        .build();
  }

  private static void sql(MriInput in, List<FixTask> out) {
    if (in.tuning() == null) {
      return;
    }
    for (SqlFinding f : in.tuning().findings()) {
      out.add(
          new FixDraft(FixArea.SQL, f.rule().id())
              .rule(f.rule().title(), f.sql(), f.rule().why(), f.rule().advice())
              .grade(f.level(), f.certainty().label())
              .at(f.location(), f.sql())
              .evidence(f.evidence(), join(f.site(), f.measured()))
              .entries(f.entries())
              .build());
    }
  }

  private static void batch(MriInput in, List<FixTask> out) {
    for (BatchFinding f :
        Batch.of(in.graph(), in.criteria().batch(), in.batchHistory()).findings()) {
      out.add(
          new FixDraft(FixArea.BATCH, f.rule().id())
              .variant(f.variant())
              .rule(f.rule().title(), "", f.rule().why(), f.rule().advice())
              .grade(f.level(), f.certainty().label())
              .at(f.location(), join(f.job(), f.other()))
              .evidence(f.evidence(), f.note())
              .entries(f.tables())
              .build());
    }
  }

  private static void infra(MriInput in, List<FixTask> out) {
    for (InfraFinding f : Infra.of(in.graph(), InfraConfig.of(in.criteria())).findings()) {
      out.add(
          new FixDraft(FixArea.INFRA, f.rule().id())
              .variant(f.variant())
              .rule(f.rule().title(), "", f.rule().why(), f.rule().advice())
              .grade(f.level(), f.certainty().label())
              .at(f.location(), join(f.where(), f.target()))
              .evidence(f.evidence(), f.note())
              .build());
    }
  }

  private static void quality(MriInput in, List<FixTask> out) {
    for (QualityFinding f :
        Quality.of(in.graph(), QualityConfig.of(in.criteria()), in.coverage()).findings()) {
      out.add(
          new FixDraft(FixArea.QUALITY, f.rule().id())
              .variant(f.variant())
              .rule(f.rule().title(), "", f.rule().why(), f.rule().advice())
              .grade(f.level(), f.certainty().label())
              .at(f.location(), f.target())
              .evidence(f.evidence(), f.note())
              .build());
    }
  }

  private static void agent(MriInput in, List<FixTask> out) {
    AgentTuning t = AgentTuning.of(in.graph(), in.criteria().agentTuning(), in.agentTraces());
    for (AgentFinding f : t.findings()) {
      out.add(
          new FixDraft(FixArea.AGENT, f.rule().id())
              .rule(f.rule().title(), "", f.rule().why(), f.rule().advice())
              .grade(f.level(), f.certainty().label())
              .at(f.location(), join(f.agent(), join(f.target(), f.name())))
              .evidence(f.evidence(), "")
              .build());
    }
  }

  private static String join(String a, String b) {
    String x = FixTask.nz(a);
    String y = FixTask.nz(b);
    return x.isEmpty() ? y : y.isEmpty() ? x : x + " · " + y;
  }
}
