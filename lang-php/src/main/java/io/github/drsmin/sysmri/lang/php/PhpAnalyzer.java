package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.php.PhpFile.Syntax;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * PHP 언어 플러그인(D-142). {@code .php} 를 손으로 쓴 토크나이저로 읽어(외부 PHP 설치 없음) 클래스·함수·호출, Laravel·Symfony·Slim
 * 라우트와 콘솔 명령 진입점, PDO·mysqli·DB 파사드 SQL, Eloquent·Doctrine ORM 조작을, Composer 파일에서 기술 스택·CVE 좌표를 낸다.
 * Composer {@code vendor}·캐시·시험 폴더는 읽지 않는다.
 */
public final class PhpAnalyzer implements LanguageAnalyzer {

  /** 프로젝트 코드가 아닌 폴더. */
  private static final Set<String> SKIP =
      Set.of(
          "vendor",
          "node_modules",
          "tests",
          "test",
          "storage",
          "cache",
          "var",
          "migrations",
          "seeds",
          "seeders",
          "factories");

  /** 이보다 큰 소스는 생성물로 보고 건너뛴다. */
  private static final int MAX_SOURCE = 1_500_000;

  @Override
  public String id() {
    return PhpLinker.LANGUAGE;
  }

  @Override
  public boolean supports(Path file) {
    int n = file.getNameCount();
    for (int i = 0; i < n - 1; i++) {
      if (SKIP.contains(file.getName(i).toString().toLowerCase(Locale.ROOT))) {
        return false;
      }
    }
    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
    if (PhpStack.isStackFile(name)) {
      return true;
    }
    return name.endsWith(".php") && !name.endsWith("test.php");
  }

  @Override
  public Pipeline<Parsed> pipeline() {
    return new Pipeline<>() {
      @Override
      public Parsed parse(SourceFile file) {
        String lower =
            file.path().substring(file.path().lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (PhpStack.isStackFile(lower)) {
          return new Parsed(null, PhpStack.scan(file), null);
        }
        if (file.content().length() > MAX_SOURCE) {
          return new Parsed(null, List.of(), null);
        }
        return new Parsed(
            PhpFileParser.parse(file), List.of(), PhpPrivacy.with(PhpSast.scan(file), file));
      }

      @Override
      public Result link(List<Parsed> files) {
        Result graph =
            PhpLinker.link(files.stream().map(Parsed::file).filter(Objects::nonNull).toList());
        List<CodeNode> nodes = new ArrayList<>(graph.nodes());
        nodes.addAll(stackNodes(files));
        int scanned = 0;
        for (Parsed p : files) {
          if (p.sast() != null) {
            scanned++;
            nodes.addAll(p.sast());
          }
        }
        if (scanned > 0) {
          nodes.add(
              io.github.drsmin.sysmri.core.security.SastScan.marker(PhpLinker.LANGUAGE, scanned));
        }
        return new Result(nodes, graph.edges());
      }
    };
  }

  /**
   * 파일 하나의 해석 결과.
   *
   * @param file {@code .php} 구조(아니면 null)
   * @param stack 스택 근거
   * @param sast 코드 보안·개인정보 점검 노드(점검하지 않는 파일이면 null)
   */
  record Parsed(PhpFile file, List<PhpStack.Fact> stack, List<CodeNode> sast) {
    Parsed {
      stack = List.copyOf(stack);
      sast = sast == null ? null : List.copyOf(sast);
    }
  }

  /** 스택 근거 → 노드. 문법 수준은 PHP 5 코드가 있으면 그 첫 파일, 없으면 가장 새 문법을 쓴 첫 파일 하나. */
  static List<CodeNode> stackNodes(List<Parsed> files) {
    Map<String, CodeNode> out = new LinkedHashMap<>();
    PhpFile best = null;
    for (Parsed p : files) {
      p.stack().forEach(f -> out.putIfAbsent(f.nodeId(), f.toNode()));
      Syntax s = p.file() == null ? null : p.file().syntax();
      if (s != null && (best == null || PhpSyntax.rank(s) > PhpSyntax.rank(best.syntax()))) {
        best = p.file();
      }
    }
    if (best != null) {
      Syntax s = best.syntax();
      PhpStack.Fact f =
          new PhpStack.Fact(
              "LANGUAGE",
              "PHP 문법 수준",
              s.version(),
              best.path() + ":" + s.line(),
              s.what(),
              "syntax",
              "");
      out.putIfAbsent(f.nodeId(), f.toNode());
    }
    return List.copyOf(out.values());
  }
}
