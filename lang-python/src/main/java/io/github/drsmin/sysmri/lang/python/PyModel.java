package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import java.util.List;
import java.util.Map;

/** Python 파일 하나를 읽은 결과(D-107). 모두 불변이다 — parse 는 병렬로 돈다. */
final class PyModel {

  private PyModel() {}

  /**
   * 호출·데코레이터의 인자 하나.
   *
   * @param kw 키워드 인자 이름(위치 인자면 null)
   * @param toks 값 토큰
   */
  record Arg(String kw, List<Tok> toks) {
    Arg {
      toks = List.copyOf(toks);
    }

    /** 이어 붙은 문자열 리터럴만으로 된 값이면 그 내용, 아니면 null. */
    String str() {
      if (toks.isEmpty() || !toks.stream().allMatch(t -> t.kind() == Kind.STRING)) {
        return null;
      }
      StringBuilder sb = new StringBuilder();
      toks.forEach(t -> sb.append(t.text()));
      return sb.toString();
    }

    /** {@code a.b.c} 꼴 이름이면 그 이름, 아니면 null. */
    String dotted() {
      return PyFileParser.dotted(toks, 0, toks.size());
    }

    /** 리스트·튜플 안 문자열들(없으면 빈 목록). */
    List<String> strings() {
      return toks.stream().filter(t -> t.kind() == Kind.STRING).map(Tok::text).toList();
    }
  }

  /**
   * 호출 지점·데코레이터.
   *
   * @param target 부르는 이름({@code self.repo.find}, {@code get_db().execute} 는 {@code ?.execute})
   * @param line 줄
   * @param loop 반복 몸체 안이면 반복문 위치(경로:줄), 아니면 null
   * @param args 인자
   */
  record Call(String target, int line, String loop, List<Arg> args) {
    Call {
      args = List.copyOf(args);
    }

    /** 끝 이름({@code a.b.c} → {@code c}). */
    String last() {
      return target.substring(target.lastIndexOf('.') + 1);
    }

    /** 받는 쪽({@code a.b.c} → {@code a.b}, 없으면 빈 값). */
    String receiver() {
      int dot = target.lastIndexOf('.');
      return dot < 0 ? "" : target.substring(0, dot);
    }

    Arg positional(int n) {
      int k = 0;
      for (Arg a : args) {
        if (a.kw() == null && k++ == n) {
          return a;
        }
      }
      return null;
    }

    Arg keyword(String name) {
      return args.stream().filter(a -> name.equals(a.kw())).findFirst().orElse(null);
    }
  }

  /**
   * import 한 이름 하나.
   *
   * @param module 모듈(상대 import 면 앞에 점)
   * @param name {@code from m import name} 의 name, {@code import m} 이면 null
   * @param alias 이 파일에서 쓰는 이름
   * @param line 줄
   */
  record Import(String module, String name, String alias, int line) {}

  /**
   * SQL 문자열을 실행하는 곳.
   *
   * @param sql SQL 원문(문자열 리터럴), 이름으로 넘기면 null
   * @param ref 문자열을 담은 이름(상수·변수), 리터럴이면 null
   * @param line 줄
   * @param loop 반복 몸체 안이면 반복문 위치
   * @param dynamic f-문자열·{@code %}·{@code format}·{@code +} 로 조립한 SQL 인가
   * @param via 실행 함수 이름({@code execute}·{@code text} 등)
   */
  record SqlUse(String sql, String ref, int line, String loop, boolean dynamic, String via) {}

  /**
   * 함수·메서드 하나.
   *
   * @param qual 모듈 안 이름({@code f}·{@code Cls.m}·{@code outer.inner}, 메인 블록은 {@code __main__})
   * @param cls 메서드면 클래스 이름(모듈 안), 아니면 null
   * @param decos 데코레이터
   * @param line 줄
   * @param types 지역 이름 → 타입 이름(인자 주석·{@code x = Cls(...)}). {@code self.x} 도 담는다
   * @param strs 지역 이름 → 문자열 값(SQL 상수를 이름으로 넘길 때)
   * @param calls 호출 지점(원문 순)
   * @param sqls SQL 실행 지점
   * @param returns 반환 주석(없으면 null)
   * @param extra 에이전트 분석(D-108)에 쓰는 덧붙임
   */
  record Func(
      String qual,
      String cls,
      List<Call> decos,
      int line,
      Map<String, String> types,
      Map<String, String> strs,
      List<Call> calls,
      List<SqlUse> sqls,
      String returns,
      FuncExtra extra) {
    Func {
      decos = List.copyOf(decos);
      types = Map.copyOf(types);
      strs = Map.copyOf(strs);
      calls = List.copyOf(calls);
      sqls = List.copyOf(sqls);
    }

    String name() {
      return qual.substring(qual.lastIndexOf('.') + 1);
    }
  }

  /**
   * 함수의 덧붙임(D-108).
   *
   * @param doc 독스트링(없으면 null)
   * @param params 인자 이름({@code self}·{@code cls}·{@code *}·{@code /} 는 뺀다)
   * @param retLits 반환 주석 안 문자열({@code Literal["a", "b"]}·{@code Command[Literal[...]]})
   * @param assigns 몸체의 대입 문장(원문 순)
   * @param marks 몸체에 나온 표식 낱말 → 첫 줄({@link PyMarks})
   */
  record FuncExtra(
      String doc,
      List<String> params,
      List<String> retLits,
      List<Assign> assigns,
      Map<String, Integer> marks) {
    FuncExtra {
      params = List.copyOf(params);
      retLits = List.copyOf(retLits);
      assigns = List.copyOf(assigns);
      marks = Map.copyOf(marks);
    }
  }

  /**
   * 클래스 하나.
   *
   * @param qual 모듈 안 이름({@code Outer.Inner})
   * @param bases 상속(적힌 이름 그대로)
   * @param decos 데코레이터
   * @param line 줄
   * @param types 클래스 속성 이름 → 타입 이름(주석·{@code x = Cls()})
   * @param table {@code __tablename__}·Django {@code Meta.db_table}(없으면 null)
   * @param strs 클래스 속성 이름 → 문자열 기본값(설정 클래스의 경로 접두 등)
   */
  record Cls(
      String qual,
      List<String> bases,
      List<Call> decos,
      int line,
      Map<String, String> types,
      String table,
      Map<String, String> strs) {
    Cls {
      bases = List.copyOf(bases);
      decos = List.copyOf(decos);
      types = Map.copyOf(types);
      strs = Map.copyOf(strs);
    }
  }

  /**
   * 이름에 값을 담는 문장 하나({@code x = ...}·{@code x: T = ...}·{@code x += [...]}).
   *
   * @param name 이름({@code self.x} 처럼 점이 있을 수 있다)
   * @param type 주석 타입이나 값이 {@code Cls(...)} 호출이면 그 이름(없으면 null)
   * @param call 값이 호출 하나면 그 호출({@code Blueprint(...)}), 아니면 null
   * @param str 값이 문자열이면 그 내용(f-문자열 자리는 {@code :p}), 아니면 null
   * @param dynamic 문자열을 f-문자열·{@code %}·{@code format}·{@code +} 로 조립했나
   * @param line 줄
   * @param list 값이 리스트·튜플이면 그 바로 안의 호출들({@code urlpatterns = [path(...), ...]})
   * @param items 값이 리스트·튜플이면 그 바로 안의 {@code a.b} 꼴 이름들(D-108 도구 목록)
   */
  record Assign(
      String name,
      String type,
      Call call,
      String str,
      boolean dynamic,
      int line,
      List<Call> list,
      List<String> items) {
    Assign {
      list = List.copyOf(list);
      items = List.copyOf(items);
    }
  }
}
