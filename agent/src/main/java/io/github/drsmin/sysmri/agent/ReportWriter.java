package io.github.drsmin.sysmri.agent;

/** 에이전트 보고서(markdown). */
final class ReportWriter {

  private ReportWriter() {}

  static String markdown(AgentReport r) {
    TransactionSlice s = r.slice();
    StringBuilder sb = new StringBuilder();
    sb.append("# 현대화 에이전트 보고서 — ").append(s.name()).append(" (").append(s.txCode()).append(")\n\n");
    sb.append("- 결과: **").append(label(r.status())).append("**\n");
    sb.append("- 진입점 `")
        .append(s.entry())
        .append("` · 패턴 ")
        .append(s.pattern())
        .append(" · 난이도 ")
        .append(r.score())
        .append(r.quickWin() ? " (빠른 성과 후보)" : "")
        .append('\n');
    sb.append("- 백엔드 `")
        .append(s.serviceClass())
        .append('#')
        .append(s.serviceMethod())
        .append("` · SQL ")
        .append(s.queries().size())
        .append("개 · 테이블 ")
        .append(String.join(", ", s.tables()))
        .append('\n');
    sb.append("- 특성 케이스 ")
        .append(r.cases())
        .append("개(원본을 실제로 돌린 결과 `golden.json`) · 생성기 `")
        .append(r.generator())
        .append("`\n\n");
    sb.append("| 시도 | 컴파일 | 원본과 같음 | 다른 케이스 |\n| --- | --- | --- | --- |\n");
    for (AgentReport.Attempt a : r.attempts()) {
      sb.append("| ")
          .append(a.number())
          .append(" | ")
          .append(a.compiled() ? "성공" : "실패")
          .append(" | ")
          .append(a.passed())
          .append('/')
          .append(r.cases())
          .append(" | ")
          .append(a.failedCases().isEmpty() ? "-" : String.join(", ", a.failedCases()))
          .append(" |\n");
    }
    for (AgentReport.Attempt a : r.attempts()) {
      if (!a.feedback().isEmpty()) {
        sb.append("\n## 시도 ")
            .append(a.number())
            .append(" 피드백\n\n```\n")
            .append(a.feedback())
            .append("```\n");
      }
    }
    if (r.passedAttempt() != null) {
      sb.append("\n통과한 코드: `attempt-").append(r.passedAttempt().number()).append("/generated/`\n");
    }
    if (r.tests() != null) {
      CharacterizationTests.Result t = r.tests();
      sb.append("\n## JUnit 특성 테스트\n\n- `")
          .append(t.written().testClass())
          .append("` — 원본 결과를 기대값으로 고정한 케이스 ")
          .append(t.written().cases())
          .append("개(`src/test/`). 응답·테이블 차이·외부 호출을 본다(MCI 응답 전문은 빼고).\n");
      sb.append("- 실행: ")
          .append(
              !t.ran()
                  ? "하지 않았다(`--junit-cp` 없음) — 생성 프로젝트에서 h2·jackson·junit-jupiter 로 돌린다"
                  : (t.passed() ? "통과 " : "**실패** ")
                      + t.succeeded()
                      + "/"
                      + t.written().cases()
                      + " (로그 `attempt-"
                      + r.passedAttempt().number()
                      + "/junit/junit.log`)")
          .append('\n');
    }
    build(sb, r.build());
    buildCheck(sb, r.buildCheck());
    return sb.toString();
  }

  private static void build(StringBuilder sb, ProjectBuild.Written b) {
    if (b != null) {
      sb.append("\n## 빌드 파일\n\n- Maven `pom.xml`(Java 21 · Spring Boot ")
          .append(b.bootVersion())
          .append(", 검증에 쓴 버전) — 생성 폴더에서 `mvn test` 로 특성 테스트까지 돈다. 쓴 파일: ")
          .append(String.join(", ", b.files().stream().map(f -> "`" + f + "`").toList()))
          .append('\n');
      if (!b.replaced().isEmpty()) {
        sb.append("- 생성기가 쓴 빌드 파일을 바꿨다: ")
            .append(String.join(", ", b.replaced().stream().map(f -> "`" + f + "`").toList()))
            .append('\n');
      }
    }
  }

  /** 쓴 에이전트 설정 파일(D-041). 없으면 빈 문자열. */
  static String settings(AgentSettings st) {
    if (st.file() == null) {
      return "";
    }
    return "\n## 에이전트 설정\n\n- `"
        + st.file()
        + "` — 포트 판정 "
        + new java.util.TreeMap<>(st.ports())
        + " · 원본 자리표시자 "
        + new java.util.TreeSet<>(st.legacy().keySet())
        + (st.was().isEmpty()
            ? ""
            : " · 모듈 밖 WAS 설정 " + st.was().stream().map(p -> "`" + p + "`").toList())
        + "\n";
  }

  private static void buildCheck(StringBuilder sb, BuildCheck.Result c) {
    if (c != null) {
      sb.append("\n## 빌드 확인\n\n- `")
          .append(String.join(" ", c.command()))
          .append("` → ")
          .append(c.ok() ? "성공" : c.exitCode() < 0 ? "시간 초과" : "실패(종료 코드 " + c.exitCode() + ")");
      if (c.testsRun() >= 0) {
        sb.append(", 테스트 ").append(c.testsRun() - c.testsFailed()).append('/').append(c.testsRun());
      }
      sb.append(" — 로그 `")
          .append(c.log().getParent().getFileName())
          .append('/')
          .append(c.log().getFileName())
          .append("`\n");
    }
  }

  private static String label(AgentReport.Status s) {
    return switch (s) {
      case PASSED -> "통과 — 모든 특성 케이스에서 원본과 같다";
      case FAILED -> "실패 — 시도 상한까지 원본과 다르다";
      case NO_MORE_CODE -> "중단 — 생성기가 더 낼 코드가 없다";
    };
  }
}
