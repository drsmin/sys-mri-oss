package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Cls;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModel.Import;
import java.util.List;

/**
 * {@code .py} 파일 하나의 해석 결과(D-107).
 *
 * @param path 분석 루트 기준 경로
 * @param imports import(파일 어디서든)
 * @param classes 클래스(원문 순)
 * @param funcs 함수·메서드(원문 순)
 * @param assigns 모듈 수준 이름
 * @param calls 모듈 수준 호출(함수 밖)
 * @param syntax 문법 수준 근거(없으면 null)
 * @param marks 파일 어디서든 나온 표식 낱말 → 첫 줄({@link PyMarks}, D-108)
 * @param secrets 키처럼 보이는 문자열 리터럴(가린 값, D-108)
 * @param heads 줄 → 원문 토큰: {@code for} 머리·리스트/튜플 리터럴 대입·문자열을 돌려주는 {@code return}(D-126 — 그래프 노드를 목록과
 *     반복문으로 등록하는 꼴·함수가 만드는 프롬프트)
 */
record PyFile(
    String path,
    List<Import> imports,
    List<Cls> classes,
    List<Func> funcs,
    List<Assign> assigns,
    List<Call> calls,
    PySyntax syntax,
    java.util.Map<String, Integer> marks,
    List<PyMarks.Secret> secrets,
    java.util.Map<Integer, List<io.github.drsmin.sysmri.lang.python.PyLexer.Tok>> heads) {

  PyFile {
    imports = List.copyOf(imports);
    classes = List.copyOf(classes);
    funcs = List.copyOf(funcs);
    assigns = List.copyOf(assigns);
    calls = List.copyOf(calls);
    marks = java.util.Map.copyOf(marks);
    secrets = List.copyOf(secrets);
    heads = java.util.Map.copyOf(heads);
  }

  /**
   * 문법 수준 근거.
   *
   * @param level 비교용 수준(Python 2 문법이면 20, 3.6 f-문자열 36, 3.8 {@code :=} 38, 3.10 {@code match} 310,
   *     그 밖 30)
   * @param version 표시 버전
   * @param line 근거 줄
   * @param snippet 그 줄
   */
  record PySyntax(int level, String version, int line, String snippet) {}
}
