package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpLexer.Kind;
import io.github.drsmin.sysmri.lang.php.PhpLexer.Tok;
import java.util.List;
import java.util.Map;

/** PHP 파일 하나를 읽은 결과(D-142). 모두 불변이다 — parse 는 병렬로 돈다. 클래스 이름은 파일의 namespace·use 로 푼 FQN 이다. */
final class PhpModel {

  private PhpModel() {}

  /**
   * 호출·속성(attribute)의 인자 하나.
   *
   * @param name 이름 붙은 인자({@code methods: [...]})면 그 이름, 아니면 null
   * @param toks 값 토큰
   * @param classes 값 안의 {@code X::class} 를 푼 FQN(원문 순)
   */
  record Arg(String name, List<Tok> toks, List<String> classes) {
    Arg {
      toks = List.copyOf(toks);
      classes = List.copyOf(classes);
    }

    /** 이어 붙인({@code .}) 보간 없는 문자열 리터럴만으로 된 값이면 그 내용, 아니면 null. */
    String str() {
      if (toks.isEmpty()) {
        return null;
      }
      StringBuilder sb = new StringBuilder();
      for (int k = 0; k < toks.size(); k++) {
        Tok t = toks.get(k);
        boolean lit = k % 2 == 0 && t.kind() == Kind.STRING && !t.interp();
        if (!lit && !(k % 2 == 1 && t.is("."))) {
          return null;
        }
        if (lit) {
          sb.append(t.text());
        }
      }
      return toks.size() % 2 == 1 ? sb.toString() : null;
    }

    /** 값 안 문자열 리터럴들(배열이면 원소들). */
    List<String> strings() {
      return toks.stream().filter(t -> t.kind() == Kind.STRING).map(Tok::text).toList();
    }

    /** 이름 없는 함수({@code function () {...}}·{@code fn () =>})인가. */
    boolean closure() {
      int k = 0;
      while (k < toks.size() && toks.get(k).word("static")) {
        k++;
      }
      return k < toks.size() && (toks.get(k).word("function") || toks.get(k).word("fn"));
    }

    /** 변수 하나({@code $x})면 그 이름. */
    String var() {
      return toks.size() == 1 && toks.get(0).kind() == Kind.VAR ? toks.get(0).text() : null;
    }
  }

  /**
   * 속성 {@code #[Route('/x', methods: ['GET'])]} 이나 문서 주석 {@code @Route("/x")} 하나.
   *
   * @param name 이름(FQN, 문서 주석이면 적힌 이름)
   * @param args 인자
   * @param line 줄
   */
  record Attr(String name, List<Arg> args, int line) {
    Attr {
      args = List.copyOf(args);
    }

    String simple() {
      return name.substring(name.lastIndexOf('\\') + 1);
    }

    /** 이름 붙은 인자(없으면 null). */
    Arg named(String n) {
      return args.stream().filter(a -> n.equals(a.name())).findFirst().orElse(null);
    }

    /** 이름 없는 {@code k} 번째 인자(없으면 null). */
    Arg positional(int k) {
      int n = 0;
      for (Arg a : args) {
        if (a.name() == null && n++ == k) {
          return a;
        }
      }
      return null;
    }
  }

  /** 식의 뿌리 종류. */
  enum RootKind {
    /** {@code $x}(text = 이름, {@code this} 포함). */
    VAR,
    /** {@code X::m()}·{@code X::$p}(text = 클래스 FQN, {@code parent} 는 그대로). 첫 마디가 그 멤버. */
    STATIC,
    /** {@code new X(...)}(text = 클래스 FQN). */
    NEW,
    /** {@code f(...)}(text = 함수 이름). */
    FUNC
  }

  /**
   * 멤버 접근 한 마디({@code ->name(...)}·{@code ::name(...)}·{@code ->prop}).
   *
   * @param name 이름
   * @param call 호출인가
   * @param args 인자(호출이 아니면 빈 목록)
   * @param line 줄
   */
  record Seg(String name, boolean call, List<Arg> args, int line) {
    Seg {
      args = List.copyOf(args);
    }
  }

  /**
   * 식 하나({@code $this->repo->find($id)->get()}·{@code Route::get(...)->name(...)}).
   *
   * @param id 함수 안 번호(0부터)
   * @param parent 이 식이 들어 있는 이름 없는 함수를 인자로 받은 식의 번호(없으면 -1) — {@code Route::group(fn() => ...)}
   * @param root 뿌리 종류
   * @param text 뿌리 이름
   * @param rootArgs 뿌리 인자({@code new X(...)}·{@code f(...)})
   * @param segs 이어지는 마디
   * @param line 줄
   * @param assign {@code $x = 식} 이면 x(없으면 null)
   * @param loop 반복 몸체 안이면 반복문 위치(경로:줄), 아니면 null
   */
  record Chain(
      int id,
      int parent,
      RootKind root,
      String text,
      List<Arg> rootArgs,
      List<Seg> segs,
      int line,
      String assign,
      String loop) {
    Chain {
      rootArgs = List.copyOf(rootArgs);
      segs = List.copyOf(segs);
    }

    Seg first() {
      return segs.isEmpty() ? null : segs.get(0);
    }

    /** 마디 이름들(소문자). */
    List<String> names() {
      return segs.stream().map(s -> s.name().toLowerCase(java.util.Locale.ROOT)).toList();
    }
  }

  /**
   * 문자열 값.
   *
   * @param text 내용(보간 자리는 {@code :p})
   * @param dynamic 변수·보간으로 조립했나
   * @param line 처음 담은 줄
   */
  record Str(String text, boolean dynamic, int line) {}

  /**
   * 함수·메서드 하나. 파일 맨 위 코드(클래스·함수 밖)는 이름 {@code __main__} 인 함수 하나로 담는다.
   *
   * @param name 이름
   * @param cls 메서드면 클래스 FQN, 아니면 null
   * @param line 줄
   * @param attrs 속성·문서 주석 표식
   * @param params 인자 이름 → 타입 FQN(타입 없으면 빈 값, 원문 순)
   * @param types 지역 변수 → 타입 FQN({@code new X}·타입 인자·{@code @var})
   * @param strs 지역 변수 → 문자열 값(SQL 을 변수에 담아 넘길 때)
   * @param chains 식(원문 순)
   * @param propTypes 생성자 안 {@code $this->x = $param} 으로 알게 된 속성 타입
   * @param visibility public·protected·private(함수면 public)
   * @param returns 반환 타입 FQN(클래스가 아니거나 없으면 null)
   */
  record Func(
      String name,
      String cls,
      int line,
      List<Attr> attrs,
      Map<String, String> params,
      Map<String, String> types,
      Map<String, Str> strs,
      List<Chain> chains,
      Map<String, String> propTypes,
      String visibility,
      String returns) {
    Func {
      attrs = List.copyOf(attrs);
      params = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(params));
      types = Map.copyOf(types);
      strs = Map.copyOf(strs);
      chains = List.copyOf(chains);
      propTypes = Map.copyOf(propTypes);
    }

    String qual() {
      return cls == null ? name : cls + "::" + name;
    }
  }

  /**
   * 클래스·인터페이스·트레이트·열거형 하나.
   *
   * @param fqn 이름
   * @param kind class·interface·trait·enum
   * @param parent 부모 FQN(없으면 null)
   * @param ifaces 구현 인터페이스 FQN
   * @param traits 쓰는 트레이트 FQN
   * @param attrs 속성·문서 주석 표식
   * @param line 줄
   * @param props 속성 이름 → 타입 FQN(타입 선언·생성자 승격·{@code @var})
   * @param strProps 속성 이름 → 문자열 기본값({@code $table}·{@code $signature})
   */
  record Cls(
      String fqn,
      String kind,
      String parent,
      List<String> ifaces,
      List<String> traits,
      List<Attr> attrs,
      int line,
      Map<String, String> props,
      Map<String, String> strProps) {
    Cls {
      ifaces = List.copyOf(ifaces);
      traits = List.copyOf(traits);
      attrs = List.copyOf(attrs);
      props = Map.copyOf(props);
      strProps = Map.copyOf(strProps);
    }

    String simple() {
      return fqn.substring(fqn.lastIndexOf('\\') + 1);
    }

    Attr attr(String simpleName) {
      return attrs.stream().filter(a -> a.simple().equals(simpleName)).findFirst().orElse(null);
    }
  }
}
