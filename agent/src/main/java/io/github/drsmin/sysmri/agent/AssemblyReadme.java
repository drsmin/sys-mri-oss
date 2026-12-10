package io.github.drsmin.sysmri.agent;

/** 여러 거래를 모은 프로젝트의 README(D-043). 상태 파일(D-045)에서 다시 쓴다 — 거래를 더하거나 어댑터를 옮기면(D-044) 바뀐다. */
final class AssemblyReadme {

  private AssemblyReadme() {}

  static String text(ProjectState st) {
    return text(st, java.util.List.of());
  }

  /**
   * @param paths 프로젝트 파일 경로(호환 정보 {@code sysmri/compat/} 로 옛 채널 호환 입구 절을 쓴다, D-048·050)
   */
  static String text(ProjectState st, java.util.Collection<String> paths) {
    StringBuilder sb = new StringBuilder();
    sb.append("# ")
        .append(st.artifact())
        .append(" — 현대화 거래 ")
        .append(st.modules().size())
        .append("개\n\nSYS-MRI 현대화 에이전트가 차등 검증을 통과한 거래들을 한 프로젝트로 모았다. Java 21 · Spring Boot ")
        .append(st.boot())
        .append(" · 실행 클래스 패키지 `")
        .append(st.base())
        .append(
            "`(빈 이름은 FQCN).\n\n## 거래\n\n| 거래 | 이름 | 원본 | 패키지 | 특성 테스트 |\n| --- | --- | --- | --- | --- |\n");
    for (ProjectManifest mf : st.modules()) {
      sb.append("| ")
          .append(mf.tx())
          .append(" | ")
          .append(mf.name())
          .append(" | `")
          .append(mf.legacy())
          .append("` | `")
          .append(mf.pkg())
          .append("` | ")
          .append(mf.testClass().isEmpty() ? "-" : "`" + simple(mf.testClass()) + "`")
          .append(" |\n");
    }
    sb.append(
        "\n## 빌드·테스트\n\n```\nmvn test\n```\n\n거래마다 원본을 돌린 결과(`src/test/resources/sysmri/<거래>/`)와 같은지 따로 본다 — 거래 하나를 고쳐도 다른 거래의 기대값은 그대로다.\n\n"
            + "거래를 더할 때는 새로 모으지 않고 `sysmri assemble --into <이 폴더> --from <산출물>` (D-045) — 옮겨 붙인 어댑터·손댄 파일은 그대로 둔다.\n\n");
    commons(sb, st);
    kit(sb, st, paths);
    adapters(sb, st);
    compat(sb, st, LegacyCompat.codes(paths));
    mci(sb, st, LegacyCompat.mciCodes(paths));
    if (!st.dropped().isEmpty()) {
      sb.append("## 모으며 뺀 파일\n\n실행 클래스는 위 하나로 바꿨다.\n\n");
      st.dropped().forEach(d -> sb.append("- `").append(d).append("`\n"));
      sb.append('\n');
    }
    sb.append(ProjectBuild.opsSection());
    return sb.toString();
  }

  /** 거래 테스트가 같이 쓰는 지원 파일(D-064). */
  private static void kit(StringBuilder sb, ProjectState st, java.util.Collection<String> paths) {
    String pkg = st.base() + "." + SharedKit.PACKAGE;
    if (!paths.contains(SharedKit.path(pkg, "TargetTxProbe"))) {
      return;
    }
    sb.append("## 테스트 지원 파일 `")
        .append(pkg)
        .append("` (D-064)\n\n거래 특성 테스트가 같이 쓰는 실행기(`TargetTxProbe`)·비교 정규화 원문(`")
        .append(String.join("`·`", CharacterizationTests.KIT))
        .append("`) — 거래마다 똑같이 실리던 것을 하나로 줄였다. 차등 검증 하네스와 같은 원문이니 고치지 않는다. ")
        .append("에이전트 판이 달라 원문이 다른 거래는 제 테스트 패키지에 그대로 둔다.\n\n");
  }

  private static void commons(StringBuilder sb, ProjectState st) {
    ProjectState.Commons c = st.commons();
    if (c.types().isEmpty() && c.separate().isEmpty()) {
      return;
    }
    sb.append("## 공통 타입 `")
        .append(st.commonPackage())
        .append(
            "` (D-061)\n\n거래마다 똑같이 생성된 DAO·VO 를 하나로 모았다(원문 그대로 옮기고 참조만 고쳤다). 고치면 쓰는 거래 모두의 특성 테스트가 확인한다 — 한 거래만 바꾸려면 그 거래 패키지에 따로 둔다.\n\n");
    c.types()
        .forEach(
            (fqcn, txs) ->
                sb.append("- `")
                    .append(fqcn)
                    .append("` — 거래 ")
                    .append(String.join(", ", txs))
                    .append('\n'));
    if (!c.separate().isEmpty()) {
      sb.append("\n같은 이름이지만 합치지 않은 타입(검토):\n\n");
      c.separate()
          .forEach((n, why) -> sb.append("- `").append(n).append("` — ").append(why).append('\n'));
    }
    sb.append('\n');
  }

  private static void compat(StringBuilder sb, ProjectState st, java.util.List<String> codes) {
    if (codes.isEmpty()) {
      return;
    }
    sb.append("## 옛 채널 호환 입구 `POST /tx.do` (D-048)\n\n")
        .append("옛 채널은 바꾸지 않고 거래 게이트웨이 주소만 이 앱으로 돌린다. `")
        .append(st.base())
        .append(".compat.")
        .append(LegacyCompat.GATEWAY)
        .append(
            "` 가 헤더 `X-TX-CODE`·폼 매개변수를 받아 새 서비스를 부르고, 원본과 같은 Java 직렬화 HashMap(errCode·errMsg·data)을 돌려준다.")
        .append(
            " data 는 원본 실행에서 적은 모양(`src/main/resources/sysmri/compat/<거래>.json`)대로 원본 클래스 쌍둥이(같은 이름·직렬 버전)·값 타입으로 바꾼다.\n\n")
        .append("- 받는 거래코드: ")
        .append(String.join(", ", codes))
        .append(
            "\n- 아직 옮기지 않은 거래코드는 `sysmri.compat.legacy-url=http://<원본 백엔드>/<컨텍스트>` 를 주면 원본으로 그대로 넘긴다(없으면 원본처럼 E9001).\n")
        .append("- 업무 오류는 원본처럼 HTTP 200 + errCode·errMsg(새 REST API 는 422, D-046).\n")
        .append("- 채널이 모두 새 API 로 옮기면 호환 입구·`sysmri/compat/`·쌍둥이 클래스를 함께 지운다.\n\n");
  }

  private static void mci(StringBuilder sb, ProjectState st, java.util.List<String> ids) {
    if (ids.isEmpty()) {
      return;
    }
    sb.append("## 옛 MCI 호환 입구 — HTTP `/mci.do`·TCP 고정길이 전문 (D-050)\n\n")
        .append(
            "MCI 허브(또는 채널)는 바꾸지 않고 백엔드 주소만 이 앱으로 돌린다. 인터페이스 표·레이아웃은 `src/main/resources/sysmri/compat/mci/<인터페이스>.json`(원본 실행에서 적음).\n\n")
        .append("- 받는 인터페이스: ")
        .append(String.join(", ", ids))
        .append("\n- HTTP: `")
        .append(st.base())
        .append(".compat.")
        .append(LegacyCompat.MCI_GATEWAY)
        .append(
            "` 가 헤더 `X-MCI-IF-ID`·폼 매개변수를 받아 원본 MCI 어댑터처럼 HashMap(rspCode `00`·body)을 Java 직렬화로 돌려준다(body 는 원본 모양대로). 오류는 원본처럼 HTTP 500.\n")
        .append("- TCP: `")
        .append(LegacyCompat.MCI_TCP)
        .append(
            "` 가 `sysmri.compat.mci-tcp-port` 를 주면 그 포트에서 길이부(8)+공통 헤더(50)+개별부를 받는다. 응답은 원본 수신부 규칙 그대로(헤더 되돌림·응답코드 00/99·응답 레이아웃 조립).\n")
        .append(
            "- 아직 옮기지 않은 인터페이스: HTTP 는 `sysmri.compat.legacy-url` 의 `/mci.do` 로, TCP 는 `sysmri.compat.legacy-mci-tcp=<호스트>:<포트>` 로 그대로 넘긴다(없으면 원본처럼 500 / 99).\n\n");
  }

  private static void adapters(StringBuilder sb, ProjectState st) {
    boolean any = st.modules().stream().anyMatch(m -> !m.ports().isEmpty());
    if (!any) {
      return;
    }
    sb.append(
        "## 외부 연동 어댑터\n\n테스트는 기록용 구현을 끼운다(조회형은 원본이 받은 값을 재생). 앱을 띄우려면 아래 인터페이스마다 운영 어댑터 빈이 하나 있어야 한다."
            + " 원본 어댑터는 `sysmri adapt <포트>` 로 옮긴다(D-044, 원본 구현과 같은 결과인지 차등 검증).\n\n");
    for (java.util.Map.Entry<String, String> s : st.shared().entrySet()) {
      sb.append("- `")
          .append(s.getValue())
          .append("` (원본 `")
          .append(s.getKey())
          .append("`) — 거래 ")
          .append(
              String.join(", ", st.users(s.getKey()).stream().map(ProjectManifest::tx).toList()))
          .append(" 공통, 어댑터 하나")
          .append(adapter(st, s.getKey()))
          .append('\n');
    }
    for (ProjectManifest m : st.modules()) {
      for (ExternalPorts.Port p : m.ports()) {
        if (!st.shared().containsKey(p.type())) {
          sb.append("- `")
              .append(m.pkg())
              .append('.')
              .append(p.simpleName())
              .append("` (원본 `")
              .append(p.type())
              .append("`) — 거래 ")
              .append(m.tx())
              .append(p.query() ? ", 값을 돌려받는 조회형" : ", 내보내기")
              .append(reason(st, p.type()))
              .append(adapter(st, p.type()))
              .append('\n');
        }
      }
    }
    sb.append('\n');
  }

  private static String adapter(ProjectState st, String type) {
    ProjectState.Adapter a = st.adapters().get(type);
    if (a == null) {
      return " — **어댑터 없음**";
    }
    return " — 어댑터 `"
        + a.fqcn()
        + "`(원본 `"
        + simple(a.legacy())
        + "` 을 옮김, 케이스 "
        + a.cases()
        + "개 차등 검증, 테스트 `"
        + simple(a.test())
        + "`)";
  }

  private static String reason(ProjectState st, String type) {
    String why = st.separate().get(type);
    return why == null ? "" : " — 합치지 않음: " + why;
  }

  private static String simple(String fqcn) {
    return fqcn.substring(fqcn.lastIndexOf('.') + 1);
  }
}
