package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.python.PyFile.PySyntax;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Python 언어 플러그인(D-107). {@code .py} 를 손으로 쓴 토크나이저로 읽어(외부 Python 설치 없음) 모듈·클래스·함수·호출·SQL·진입점을, 의존성
 * 파일에서 기술 스택 근거를 낸다. 가상 환경·설치 패키지 폴더는 읽지 않는다.
 */
public final class PythonAnalyzer implements LanguageAnalyzer {

  /** 프로젝트 코드가 아닌 폴더(가상 환경·설치 패키지·캐시·시험 코드·스키마 이력 마이그레이션). */
  private static final Set<String> SKIP =
      Set.of(
          "site-packages",
          "dist-packages",
          "venv",
          "virtualenv",
          "__pycache__",
          "tests",
          "test",
          "migrations",
          "alembic");

  @Override
  public String id() {
    return PyLinker.LANGUAGE;
  }

  @Override
  public boolean supports(Path file) {
    for (Path p : file) {
      if (SKIP.contains(p.toString())) {
        return false;
      }
    }
    String name = file.getFileName().toString();
    if (name.startsWith("test_") || name.endsWith("_test.py") || name.equals("conftest.py")) {
      return false; // 시험 코드는 거래·SQL 소견을 부풀린다
    }
    return name.endsWith(".py") || PyStack.isStackFile(name);
  }

  @Override
  public Pipeline<Parsed> pipeline() {
    return new Pipeline<>() {
      @Override
      public Parsed parse(SourceFile file) {
        PyFile py = file.path().endsWith(".py") ? PyFileParser.parse(file) : null;
        return new Parsed(
            py,
            PyStack.scan(file),
            infra(PySched.with(PyPrivacy.with(PySast.scan(file), file), file), file)); // D-120~122
      }

      @Override
      public Result link(List<Parsed> files) {
        Result graph =
            PyLinker.link(files.stream().map(Parsed::file).filter(Objects::nonNull).toList());
        List<CodeNode> nodes = new ArrayList<>(graph.nodes());
        nodes.addAll(stackNodes(files));
        int scanned = 0;
        for (Parsed p : files) {
          if (p.sast() != null) {
            scanned++;
            nodes.addAll(p.sast()); // 코드 보안 점검(D-119)
          }
        }
        if (scanned > 0) {
          nodes.add(
              io.github.drsmin.sysmri.core.security.SastScan.marker(PyLinker.LANGUAGE, scanned));
        }
        return new Result(nodes, graph.edges());
      }
    };
  }

  /** 시간 제한 없는 HTTP 호출(D-122)을 코드 보안 노드 목록 뒤에 붙인다(.py 만). */
  static List<CodeNode> infra(List<CodeNode> sast, SourceFile file) {
    if (sast == null) {
      return null;
    }
    List<CodeNode> out = new ArrayList<>(sast);
    out.addAll(
        io.github.drsmin.sysmri.core.infra.InfraCode.python(
            PyLinker.LANGUAGE, file.path(), file.content()));
    return out;
  }

  /**
   * 파일 하나의 해석 결과.
   *
   * @param file {@code .py} 구조(아니면 null)
   * @param stack 스택 근거
   * @param sast 코드 보안 점검 노드(D-119, .py 가 아니면 null)
   */
  record Parsed(PyFile file, List<PyStack.Fact> stack, List<CodeNode> sast) {
    Parsed {
      stack = List.copyOf(stack);
      sast = sast == null ? null : List.copyOf(sast);
    }
  }

  /** 스택 근거 → 노드. 문법 수준은 Python 2 문법이 있으면 그 첫 파일, 없으면 가장 새 문법을 쓴 첫 파일 하나. */
  static List<CodeNode> stackNodes(List<Parsed> files) {
    Map<String, CodeNode> out = new LinkedHashMap<>();
    PyFile best = null;
    for (Parsed p : files) {
      p.stack().forEach(f -> out.putIfAbsent(f.nodeId(), f.toNode()));
      PySyntax s = p.file() == null ? null : p.file().syntax();
      if (s != null && (best == null || rank(s) > rank(best.syntax()))) {
        best = p.file();
      }
    }
    if (best != null) {
      PySyntax s = best.syntax();
      PyStack.Fact f =
          new PyStack.Fact(
              "LANGUAGE",
              "Python 문법 수준",
              s.version(),
              best.path() + ":" + s.line(),
              s.snippet(),
              "syntax",
              "");
      out.putIfAbsent(f.nodeId(), f.toNode());
    }
    return List.copyOf(out.values());
  }

  /** Python 2 문법이 가장 앞, 그다음 새 문법 순. */
  private static int rank(PySyntax s) {
    return s.level() == 20 ? 1000 : s.level();
  }
}
