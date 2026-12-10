package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.stack.StackVuln;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.vuln.Advisory;
import java.util.List;

/** {@code sysmri vulns} 글 조각: 걸린 공지 한 줄, 예외 목록(D-070)·jar 해시 대응표(D-069) 머리 줄과 따로 보일 절. */
final class VulnText {

  private VulnText() {}

  /** 예외 목록·해시 대응표가 있으면 머리 줄. */
  static void notes(StringBuilder b, TechStack s, int excepted) {
    if (!s.exceptions().isEmpty()) {
      b.append("  예외 목록 ")
          .append(s.exceptions().entries().size())
          .append("줄 · 만료 판정 기준일 ")
          .append(s.exceptions().today())
          .append(" · 예외 처리됨 ")
          .append(excepted)
          .append("건은 아래에 따로\n");
    }
    if (!s.guessedJars().isEmpty() || !s.jarHashes().isEmpty()) {
      b.append("  jar 해시 대응표로 좌표 확인 ")
          .append(s.hashResolvedJars())
          .append("곳 · groupId 추정으로 남은 jar ")
          .append(s.guessedJars().size())
          .append("곳")
          .append(s.guessedJars().isEmpty() ? "" : " (sysmri jar-hashes 로 목록을 뽑아 표를 만든다)")
          .append('\n');
    }
    if (!s.bomTable().isEmpty() || s.unversionedMaven() > 0) {
      b.append("  BOM 관리 버전 표(D-094) ");
      if (s.bomTable().isEmpty()) {
        b.append("없음");
      } else {
        b.append(String.join(", ", s.bomTable().boms()))
            .append(" · 버전 채움 ")
            .append(s.evidenceWithBasis(TechStack.BASIS_BOM))
            .append("곳 · 끌려온 라이브러리 ")
            .append(s.evidenceWithBasis(TechStack.BASIS_BOM_PULL))
            .append("개");
      }
      b.append(" · 버전 모르는 Maven 의존성 ").append(s.unversionedMaven()).append("곳");
      if (s.bomTable().isEmpty()) {
        b.append(" (sysmri bom-bundle 로 표를 만들어 --boms 로 싣는다)");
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
      b.append(" → ").append(v.match().fixed()).append(" 이상");
    }
    if (!v.match().exact()) {
      b.append(" (artifactId 로 추정)");
    }
    if (v.exception() != null) {
      b.append("  [예외 만료 ")
          .append(v.exception().entry().expires())
          .append(" · ")
          .append(v.exception().entry().approver())
          .append(" — 다시 검토]");
    }
    b.append("\n    ").append(ad.summary()).append("\n    ").append(v.location()).append('\n');
  }

  /** 유효한 예외로 가린 것: 만료일·승인자·사유·적힌 곳. */
  static void excepted(StringBuilder b, List<StackVuln> excepted) {
    if (excepted.isEmpty()) {
      return;
    }
    b.append("\n[예외 처리됨 ").append(excepted.size()).append("건]\n");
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
          .append("  만료 ")
          .append(x.entry().expires())
          .append(x.expiresSoon() ? "(" + x.daysLeft() + "일 남음)" : "")
          .append(" · 승인 ")
          .append(x.entry().approver())
          .append("\n    사유: ")
          .append(x.entry().reason())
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
    b.append("\n[만료 임박 예외 ")
        .append(soon.size())
        .append("줄 — ")
        .append(s.exceptions().soonDays())
        .append("일 안, 기준일 ")
        .append(s.exceptions().today())
        .append("]\n");
    soon.forEach(
        x ->
            b.append("  ")
                .append(x.entry().id())
                .append("  ")
                .append(x.entry().target())
                .append("  만료 ")
                .append(x.entry().expires())
                .append("(")
                .append(x.daysLeft())
                .append("일 남음) · 승인 ")
                .append(x.entry().approver())
                .append(" · 가리는 근거 ")
                .append(s.coveredBy(x.entry()))
                .append("곳  (")
                .append(x.entry().location())
                .append(")\n"));
  }

  /** 어느 취약점에도 안 붙은 예외 줄. */
  static void unused(StringBuilder b, TechStack s) {
    var unused = s.unusedExceptions();
    if (unused.isEmpty()) {
      return;
    }
    b.append("\n[쓰이지 않은 예외 ").append(unused.size()).append("줄 — 이미 고쳤거나 번호·대상 오타]\n");
    unused.forEach(
        e ->
            b.append("  ")
                .append(e.id())
                .append("  ")
                .append(e.target())
                .append("  만료 ")
                .append(e.expires())
                .append("  (")
                .append(e.location())
                .append(")\n"));
  }
}
