package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.ProjectAssembly;
import io.github.drsmin.sysmri.agent.ProjectExtension;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * {@code sysmri assemble}(D-043): 차등 검증을 통과한 거래 여럿({@code modernize --out} 폴더)을 한 Maven 프로젝트로 모은다.
 * {@code --into} 면 이미 모은 프로젝트에 거래를 더한다(D-045). 분석 그래프는 필요 없다 — 통과한 생성 폴더의 정보 파일만 읽는다.
 */
final class AssembleCommand {

  private final PrintStream out;

  AssembleCommand(PrintStream out) {
    this.out = out;
  }

  int run(Args a) throws IOException {
    if (a.get("drop") != null) {
      if (a.get("into") == null || a.get("from") != null || a.get("out") != null) {
        throw new CliException("assemble --drop 은 --into <모은 프로젝트> 와만 쓴다");
      }
      return drop(Path.of(a.get("into")), a.get("drop"));
    }
    if (a.flag("replace") && a.get("into") == null) {
      throw new CliException("assemble --replace 는 --into <모은 프로젝트> --from <산출물> 과 쓴다");
    }
    if (a.get("from") == null || (a.get("out") == null) == (a.get("into") == null)) {
      throw new CliException(
          "assemble 은 --from <산출물1>,<산출물2>,… 와, --out <새 폴더> 또는 --into <모은 프로젝트> 중 하나가 필요하다");
    }
    List<Path> from =
        Arrays.stream(a.get("from").split(","))
            .map(String::strip)
            .filter(s -> !s.isEmpty())
            .map(Path::of)
            .toList();
    if (a.get("into") != null) {
      return extend(Path.of(a.get("into")), from, a.flag("replace"));
    }
    String artifact = a.get("artifact") == null ? "modern-app" : a.get("artifact");
    ProjectAssembly.Result r =
        ProjectAssembly.assemble(from, Path.of(a.get("out")), artifact, a.get("package"));
    out.println("모은 거래: " + String.join(", ", r.modules()));
    out.println("실행 클래스 패키지: " + r.basePackage() + " · Spring Boot " + r.boot());
    out.println("공통 포트: " + (r.shared().isEmpty() ? "없음" : String.join(", ", r.shared())));
    r.separate().forEach((t, why) -> out.println("합치지 않은 포트: " + t + " — " + why));
    commons(r);
    r.dropped().forEach(d -> out.println("뺀 실행 클래스: " + d));
    out.println("파일 " + r.files() + "개 → " + r.out() + " (mvn test 로 거래별 특성 테스트)");
    return 0;
  }

  /** 이미 모은 프로젝트에 거래를 더하거나 갈아 끼운다(D-045·051). */
  private int extend(Path project, List<Path> from, boolean replace) throws IOException {
    ProjectExtension.Extension x = ProjectExtension.extend(project, from, replace);
    ProjectAssembly.Result r = x.result();
    out.println(
        (replace ? "갈아 끼운 거래: " : "더한 거래: ")
            + String.join(", ", x.added())
            + " (모두 "
            + String.join(", ", r.modules())
            + ")");
    out.println("공통 포트: " + (r.shared().isEmpty() ? "없음" : String.join(", ", r.shared())));
    r.separate().forEach((t, why) -> out.println("합치지 않은 포트: " + t + " — " + why));
    commons(r);
    x.deleted().forEach(d -> out.println("지운 파일: " + d));
    out.println("쓴 파일 " + x.written().size() + "개 → " + r.out() + " (mvn test 로 거래별 특성 테스트)");
    return 0;
  }

  /** 모은 프로젝트에서 거래를 뺀다(D-051). */
  private int drop(Path project, String txs) throws IOException {
    List<String> gone =
        Arrays.stream(txs.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    ProjectExtension.Extension x = ProjectExtension.drop(project, gone);
    ProjectAssembly.Result r = x.result();
    out.println(
        "뺀 거래: " + String.join(", ", gone) + " (남은 거래 " + String.join(", ", r.modules()) + ")");
    out.println("공통 포트: " + (r.shared().isEmpty() ? "없음" : String.join(", ", r.shared())));
    commons(r);
    x.deleted().forEach(d -> out.println("지운 파일: " + d));
    out.println("쓴 파일 " + x.written().size() + "개 → " + r.out() + " (mvn test 로 남은 거래 특성 테스트)");
    return 0;
  }

  /** 거래끼리 합친 공통 타입(DAO·VO, D-061)과 합치지 않은 같은 이름 타입. */
  private void commons(ProjectAssembly.Result r) {
    out.println("공통 타입: " + (r.common().isEmpty() ? "없음" : String.join(", ", r.common())));
    r.commonSeparate().forEach((t, why) -> out.println("합치지 않은 타입: " + t + " — " + why));
    if (!r.kit().isEmpty()) {
      // 거래 테스트마다 실리던 지원 파일(D-064)
      out.println("테스트 지원 파일: " + r.kitPackage() + " ← " + String.join(", ", r.kit()));
    }
    r.kitSeparate().forEach((t, why) -> out.println("따로 둔 테스트 지원: " + t + " — " + why));
  }
}
