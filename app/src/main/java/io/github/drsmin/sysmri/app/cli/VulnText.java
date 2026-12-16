package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.stack.StackVuln;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.core.vuln.Advisory;
import java.util.List;

/** {@code sysmri vulns} 글 조각: 걸린 공지 한 줄, 예외 목록(D-070)·jar 해시 대응표(D-069) 머리 줄과 따로 보일 절. */
final class VulnText {

  private VulnText() {}

  /** 예외 목록·해시 대응표가 있으면 머리 줄. */
  static void notes(StringBuilder b, TechStack s, int excepted) {
    if (!s.exceptions().isEmpty()) {
      b.append(
              Tr.f(
                  "  예외 목록 {0}줄 · 만료 판정 기준일 {1} · 예외 처리됨 {2}건은 아래에 따로",
                  s.exceptions().entries().size(),
                  String.valueOf(s.exceptions().today()),
                  excepted))
          .append('\n');
    }
    if (!s.guessedJars().isEmpty() || !s.jarHashes().isEmpty()) {
      b.append(
              Tr.f(
                  "  jar 해시 대응표로 좌표 확인 {0}곳 · groupId 추정으로 남은 jar {1}곳",
                  s.hashResolvedJars(), s.guessedJars().size()))
          .append(s.guessedJars().isEmpty() ? "" : Tr.t(" (sysmri jar-hashes 로 목록을 뽑아 표를 만든다)"))
          .append('\n');
    }
    if (!s.bomTable().isEmpty() || s.unversionedMaven() > 0) {
      b.append(Tr.t("  BOM 관리 버전 표(D-094) "));
      if (s.bomTable().isEmpty()) {
        b.append(Tr.t("없음"));
      } else {
        b.append(String.join(", ", s.bomTable().boms()))
            .append(
                Tr.f(
                    " · 버전 채움 {0}곳 · 끌려온 라이브러리 {1}개",
                    s.evidenceWithBasis(TechStack.BASIS_BOM),
                    s.evidenceWithBasis(TechStack.BASIS_BOM_PULL)));
      }
      b.append(Tr.f(" · 버전 모르는 Maven 의존성 {0}곳", s.unversionedMaven()));
      if (s.bomTable().isEmpty()) {
        b.append(Tr.t(" (sysmri bom-bundle 로 표를 만들어 --boms 로 싣는다)"));
      }
      b.append('\n');
    }
  }

  /** 걸린 공지 한 건(만료된 예외가 붙었으면 그 표시). */
  static void hit(StringBuilder b, StackVuln v) {
    Advisory ad = v.match().advisory();
    b.append("\n  ")
        .append(ad.severity())
        .append("  ")
        .append(ad.primaryId())
        .append("  ")
        .append(v.match().coord())
        .append(' ')
        .append(v.match().version());
    if (!v.match().fixed().isEmpty()) {
      b.append(" → ").append(Tr.f("{0} 이상", v.match().fixed()));
    }
    if (!v.match().exact()) {
      b.append(Tr.t(" (artifactId 로 추정)"));
    }
    if (v.exception() != null) {
      b.append("  ")
          .append(
              Tr.f(
                  "[예외 만료 {0} · {1} — 다시 검토]",
                  String.valueOf(v.exception().entry().expires()),
                  v.exception().entry().approver()));
    }
    b.append("\n    ").append(ad.summary()).append("\n    ").append(v.location()).append('\n');
  }

  /** 유효한 예외로 가린 것: 만료일·승인자·사유·적힌 곳. */
  static void excepted(StringBuilder b, List<StackVuln> excepted) {
    if (excepted.isEmpty()) {
      return;
    }
    b.append('\n').append(Tr.f("[예외 처리됨 {0}건]", excepted.size())).append('\n');
    for (StackVuln v : excepted) {
      Advisory ad = v.match().advisory();
      var x = v.exception();
      b.append("  ")
          .append(ad.severity())
          .append("  ")
          .append(ad.primaryId())
          .append("  ")
          .append(v.match().coord())
          .append(' ')
          .append(v.match().version())
          .append("  ")
          .append(Tr.f("만료 {0}", String.valueOf(x.entry().expires())))
          .append(x.expiresSoon() ? Tr.f("({0}일 남음)", x.daysLeft()) : "")
          .append(Tr.f(" · 승인 {0}", x.entry().approver()))
          .append("\n    ")
          .append(Tr.f("사유: {0}", x.entry().reason()))
          .append("\n    ")
          .append(v.location())
          .append("  (")
          .append(x.entry().location())
          .append(")\n");
    }
  }

  /** 가리고 있는데 곧 만료되는 예외 줄(D-080). 없으면 아무것도 쓰지 않는다. */
  static void expiring(StringBuilder b, TechStack s) {
    var soon = s.expiringExceptions();
    if (soon.isEmpty()) {
      return;
    }
    b.append('\n')
        .append(
            Tr.f(
                "[만료 임박 예외 {0}줄 — {1}일 안, 기준일 {2}]",
                soon.size(), s.exceptions().soonDays(), String.valueOf(s.exceptions().today())))
        .append('\n');
    soon.forEach(
        x ->
            b.append("  ")
                .append(x.entry().id())
                .append("  ")
                .append(x.entry().target())
                .append("  ")
                .append(
                    Tr.f(
                        "만료 {0}({1}일 남음) · 승인 {2} · 가리는 근거 {3}곳",
                        String.valueOf(x.entry().expires()),
                        x.daysLeft(),
                        x.entry().approver(),
                        s.coveredBy(x.entry())))
                .append("  (")
                .append(x.entry().location())
                .append(")\n"));
  }

  /** 어느 취약점에도 안 붙은 예외 줄. */
  static void unused(StringBuilder b, TechStack s) {
    var unused = s.unusedExceptions();
    if (unused.isEmpty()) {
      return;
    }
    b.append('\n').append(Tr.f("[쓰이지 않은 예외 {0}줄 — 이미 고쳤거나 번호·대상 오타]", unused.size())).append('\n');
    unused.forEach(
        e ->
            b.append("  ")
                .append(e.id())
                .append("  ")
                .append(e.target())
                .append("  ")
                .append(Tr.f("만료 {0}", String.valueOf(e.expires())))
                .append("  (")
                .append(e.location())
                .append(")\n"));
  }
}
