package io.github.drsmin.sysmri.lang.java;

import java.util.List;
import java.util.Map;

/** 파일 하나를 해석한 중간 결과(불변). 이름은 소스에 적힌 그대로이고, 다른 파일을 봐야 풀리는 것은 {@link JavaLinker} 가 푼다. */
final class JavaModel {

  private JavaModel() {}

  /**
   * Java 파일.
   *
   * @param path 루트 기준 경로
   * @param packageName 패키지(기본 패키지면 빈 문자열)
   * @param imports 단일 타입 import 의 FQCN
   * @param wildcardImports {@code import a.b.*} 의 {@code a.b}
   * @param staticImports 정적 import: 멤버 이름 → 타입 FQCN. {@code *} 키는 와일드카드 타입들(쉼표 구분)
   * @param types 최상위·멤버 타입(중첩 포함, 선언 순)
   */
  record ParsedFile(
      String path,
      String packageName,
      List<String> imports,
      List<String> wildcardImports,
      Map<String, String> staticImports,
      List<TypeDecl> types)
      implements SourceUnit {}

  /**
   * 타입 선언.
   *
   * @param fqcn 정규 이름(중첩은 {@code Outer.Inner})
   * @param kind class·interface·enum·annotation
   * @param line 이름이 있는 줄
   * @param outer 바깥 타입 FQCN(최상위면 null)
   * @param supertypes 소스에 적힌 상위 타입 이름(extends 먼저, 다음 implements)
   * @param members 필드 이름 → 선언 타입 이름, 메서드들
   * @param annotations 붙은 어노테이션 단순 이름 → 문자열 값({@code value}·{@code path}·단일 값, 없으면 빈 목록)
   */
  record TypeDecl(
      String fqcn,
      String kind,
      int line,
      String outer,
      List<String> supertypes,
      Members members,
      Map<String, List<String>> annotations) {}

  /**
   * 타입의 멤버.
   *
   * @param fields 필드 이름 → 선언 타입 이름(제네릭·배열 지움)
   * @param methods 메서드·생성자(선언 순)
   * @param constants 문자열 리터럴로 초기화한 final 필드(인터페이스 필드 포함) 이름 → 값
   * @param intConstants 정수 리터럴로 초기화한 final 필드 이름 → 값(전문 헤더 길이 등, D-033)
   * @param fieldAnnotations 필드 이름 → 붙은 어노테이션(주입 정보:
   *     {@code @Resource(name)}·{@code @Qualifier}·{@code @Autowired})
   * @param constantSums 문자열 리터럴·상수 참조를 {@code +} 로 이은 final 필드 이름 → 조각({@code DIR + "list"}). 조각 값은
   *     다른 파일에 있을 수 있어 {@link TypeIndex} 가 연결 때 푼다(D-059)
   */
  record Members(
      Map<String, String> fields,
      List<MethodDecl> methods,
      Map<String, String> constants,
      Map<String, Integer> intConstants,
      Map<String, Map<String, List<String>>> fieldAnnotations,
      Map<String, List<ValueRef>> constantSums) {}

  /**
   * 메서드 또는 생성자.
   *
   * @param name 이름(생성자는 {@code <init>}, 초기화 블록은 {@code <clinit>}·{@code <init>})
   * @param paramTypes 매개변수 타입 이름
   * @param paramNames 매개변수 이름(길이 인자 판정에 쓴다)
   * @param returnType 반환 타입 이름(void·생성자는 null)
   * @param line 이름이 있는 줄
   * @param flags accessor·abstract·static·constructor 중 해당하는 것
   * @param calls 몸체 안의 호출(원문 순서)
   * @param annotations 붙은 어노테이션 단순 이름 → 문자열 값
   * @param values 호출 인자로 넘긴 문자열 리터럴·상수 참조(원문 순서) — SQL id·거래코드·MCI ID 후보
   * @param httpParams 요청 파라미터 이름({@code @RequestParam}·{@code getParameter("x")}, 원문 순서·중복 없음) — 화면
   *     요청 목록 재료
   * @param views 고르는 뷰 이름 후보(반환 식·{@code new ModelAndView(식)}·{@code setViewName(식)}, 지역
   *     변수·상수·삼항·덧셈· 도우미 메서드를 따라간 것, 원문 순서·중복 없음) — 뷰 리졸버로 WEB-INF 화면과 잇는 재료(D-055, D-058)
   * @param formTypes 폼 객체 후보 매개변수의 타입 이름({@code @ModelAttribute} 이거나 요청 값 애노테이션이 없는 것, 매개변수 순) — 연결
   *     때 소스 안 타입이면 setter 속성을 요청 파라미터로 푼다(D-057). {@code @ModelAttribute("x")} 면 {@code 타입@x}
   * @param paramArgs 매개변수 자리별 제네릭 타입 인자(쉼표, 없으면 빈 문자열) — 컬렉션 setter 의 원소 타입(D-058)
   * @param binder {@code @InitBinder} 메서드의 {@code setAllowedFields}·{@code setDisallowedFields}
   *     패턴({@code +a}·{@code -b}, D-058)
   * @param paramMarks 매개변수 자리별 붙은 애노테이션 단순 이름(쉼표, 없으면 빈 문자열) — 커스텀 인자 리졸버가 받는 매개변수 찾기(D-059)
   * @param resolverFacts 커스텀 인자 리졸버 재료(D-059, {@link ArgResolvers}): {@code supportsParameter} 의
   *     {@code type:X}·{@code ann:A}, {@code addArgumentResolvers} 가 넣는 {@code reg:X}
   * @param loops 반복문·반복 람다 몸체의 줄 범위(D-102) — 그 안의 호출·SQL id 는 반복 실행된다(N+1 의심 재료)
   */
  record MethodDecl(
      String name,
      List<String> paramTypes,
      List<String> paramNames,
      String returnType,
      int line,
      List<String> flags,
      List<CallSite> calls,
      Map<String, List<String>> annotations,
      List<ValueRef> values,
      List<String> httpParams,
      List<ViewName> views,
      List<String> formTypes,
      List<String> paramArgs,
      List<String> binder,
      List<String> paramMarks,
      List<String> resolverFacts,
      List<LineRange> loops) {

    boolean has(String flag) {
      return flags.contains(flag);
    }

    /** 그 줄이 반복 몸체 안인가(D-102). */
    boolean inLoop(int line) {
      for (LineRange r : loops) {
        if (line >= r.from() && line <= r.to()) {
          return true;
        }
      }
      return false;
    }
  }

  /** 원문 줄 범위(양끝 포함). */
  record LineRange(int from, int to) {}

  /**
   * 호출 지점 하나.
   *
   * @param name 부른 메서드 이름
   * @param argCount 인자 수
   * @param receiver 누구에게 불렀나
   * @param line 메서드 이름이 있는 줄(체인 호출도 각자의 줄)
   * @param column 같은 줄 안 순서
   * @param intArgs 인자 자리별 정수 리터럴(리터럴이 아니면 null) — 고정길이 전문의 박힌 길이를 찾는 재료
   * @param intSums 인자 자리별 정수 합 식(리터럴·상수 참조의 덧셈, 아니면 null) — 응답 전문을 자르는 위치를 찾는 재료(D-033)
   */
  record CallSite(
      String name,
      int argCount,
      Receiver receiver,
      int line,
      int column,
      List<Integer> intArgs,
      List<IntSum> intSums) {}

  /**
   * 정수 합 식: {@code HEADER_LENGTH + 14} = 리터럴 14 + 상수 참조 하나. 상수 값은 {@link WebLinker} 가 푼다.
   *
   * @param literal 리터럴 부분의 합
   * @param refs 더한 상수 참조({@link ValueRef#literal()} 은 null)
   */
  record IntSum(int literal, List<ValueRef> refs) {}

  /**
   * 호출 인자로 쓴 문자열 값. 리터럴이면 {@code literal} 이 있고, 상수 참조면 {@code owner}(적힌 타입 이름, 없으면 null)·{@code
   * name} 으로 {@link JavaLinker} 가 값을 푼다.
   *
   * @param literal 리터럴 값(상수 참조면 null)
   * @param owner {@code TxCodes.ACCOUNT_LIST} 의 {@code TxCodes}
   * @param name 상수 이름
   * @param line 인자가 있는 줄
   * @param parts 리터럴·상수 참조를 {@code +} 로 이은 인자({@code API_DIV.AR + ".GAR0120"})의 조각 — 비어 있지 않으면 위 세
   *     값은 null 이고 조각 값을 이어 붙인다(D-105)
   */
  record ValueRef(String literal, String owner, String name, int line, List<ValueRef> parts)
      implements ViewPart {
    ValueRef(String literal, String owner, String name, int line) {
      this(literal, owner, name, line, List.of());
    }

    @Override
    public String key() {
      if (!parts.isEmpty()) {
        StringBuilder b = new StringBuilder();
        parts.forEach(p -> b.append(b.isEmpty() ? "" : "+").append(p.key()));
        return b.toString();
      }
      return literal != null ? "'" + literal : owner + "#" + name;
    }
  }

  /** 뷰 이름 조각: 리터럴·상수 참조({@link ValueRef}) 또는 다른 클래스 도우미 호출({@link ViewCall}). */
  sealed interface ViewPart permits ValueRef, ViewCall {
    /** 같은 조각을 가리는 열쇠. */
    String key();
  }

  /**
   * 이 파일만 봐서는 몸체를 모르는 도우미 호출(D-059): 다른 클래스의 정적 메서드({@code Views.of(x)})·필드·지역 변수로 받은 객체의 메서드
   * ({@code helper.view()})·상위 타입에서 물려받은 메서드. 연결 때 그 메서드의 뷰 후보(return 식)로 바꾼다.
   *
   * @param type 수신자의 타입 이름(소스에 적힌 대로, 물려받은 메서드면 null)
   * @param method 메서드 이름
   * @param argCount 인자 수
   * @param line 호출이 있는 줄
   */
  record ViewCall(String type, String method, int argCount, int line) implements ViewPart {
    @Override
    public String key() {
      return "call:" + type + "#" + method + "/" + argCount;
    }
  }

  /**
   * 뷰 이름 후보 하나: 조각을 이어 붙인 것. 상수·도우미는 연결 때 풀고, 하나라도 못 풀면 버린다(D-058, D-059).
   *
   * @param parts 이어 붙일 조각
   */
  record ViewName(List<ViewPart> parts) {
    /** 같은 후보를 가리는 열쇠. */
    String key() {
      StringBuilder b = new StringBuilder();
      for (ViewPart p : parts) {
        b.append(p.key()).append('|');
      }
      return b.toString();
    }
  }

  /** 호출 대상(수신자) 식. 파일 안에서 지역 변수·매개변수는 타입 이름으로 바꿔 둔다. */
  sealed interface Receiver {}

  /** 수신자 없음: {@code foo()} — 자기 타입·상위·바깥 타입·정적 import 순으로 찾는다. */
  record Implicit() implements Receiver {}

  /** {@code this.foo()}. */
  record This() implements Receiver {}

  /** {@code super.foo()}. */
  record Super() implements Receiver {}

  /** 타입 이름이 정해진 수신자: 지역 변수·매개변수·캐스트·{@code new X()}·정적 호출. */
  record TypeRef(String name) implements Receiver {}

  /** 이름 하나({@code x.foo()}): 필드(자기·상위·바깥)면 그 타입, 아니면 타입 이름. */
  record NameRef(String name) implements Receiver {}

  /** 필드 접근 결과({@code this.x.foo()}, {@code a.b.foo()}). */
  record FieldRef(Receiver owner, String field) implements Receiver {}

  /** 다른 호출의 반환값({@code a().b()}). */
  record ResultOf(CallSite call) implements Receiver {}

  /** 해석할 수 없는 식(배열 원소, 삼항식 등). */
  record Unknown() implements Receiver {}
}
