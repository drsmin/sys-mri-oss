package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import java.util.List;

/**
 * {@code .php} 파일 하나의 해석 결과(D-142).
 *
 * @param path 분석 루트 기준 경로
 * @param ns 첫 namespace(없으면 빈 값)
 * @param classes 클래스·인터페이스·트레이트·열거형(원문 순)
 * @param funcs 함수·메서드(원문 순)
 * @param main 파일 맨 위 코드(라우트 파일·옛 스크립트 페이지). 식이 없으면 null
 * @param syntax PHP 문법 수준 근거(없으면 null)
 */
record PhpFile(
    String path, String ns, List<Cls> classes, List<Func> funcs, Func main, Syntax syntax) {

  PhpFile {
    classes = List.copyOf(classes);
    funcs = List.copyOf(funcs);
  }

  /** 줄 수가 아닌 이름(경로 끝). */
  String fileName() {
    return path.substring(path.lastIndexOf('/') + 1);
  }

  /**
   * 문법 수준 근거.
   *
   * @param level 비교용 수준(8.1 → 81)
   * @param version 표시 버전({@code 8.1+})
   * @param line 근거 줄
   * @param what 근거 문법
   */
  record Syntax(int level, String version, int line, String what) {}
}
