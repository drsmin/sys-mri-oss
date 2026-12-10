package io.github.drsmin.sysmri.lang.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Problem;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.nodeTypes.NodeWithImplements;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.java.JavaModel.Members;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.ParsedFile;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Java 파일 하나 → {@link ParsedFile}. 다른 파일을 보지 않는다(가상 스레드에서 동시에 돈다). 언어 수준은 먼저 Java 8 — 1.6 문법은 그
 * 부분집합이다(NFR-08). 8 로 안 읽히면 Java 21 로 한 번 더 읽는다(D-134: record·switch 식·텍스트 블록·instanceof 패턴). 8 을
 * 먼저 두는 까닭은 옛 코드가 이름으로 쓴 {@code _}·{@code record}·{@code yield} 같은 낱말을 새 수준이 거절하기 때문이다.
 */
final class JavaFileParser {

  private JavaFileParser() {}

  static ParsedFile parse(SourceFile file) {
    // JavaParser 인스턴스는 스레드 안전하지 않다. 파일마다 새로 만든다(생성 비용은 작다).
    ParseResult<CompilationUnit> result = parse(file.content(), LEGACY);
    if (!ok(result)) {
      ParseResult<CompilationUnit> modern = parse(file.content(), MODERN);
      if (!ok(modern)) {
        throw new IllegalArgumentException(
            result.getProblems().stream()
                .map(Problem::getVerboseMessage)
                .limit(3)
                .collect(Collectors.joining(" / ")));
      }
      result = modern;
    }
    CompilationUnit unit = result.getResult().get();
    String pkg = unit.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
    List<String> imports = new ArrayList<>();
    List<String> wildcards = new ArrayList<>();
    Map<String, String> statics = new LinkedHashMap<>();
    for (ImportDeclaration imp : unit.getImports()) {
      addImport(imp, imports, wildcards, statics);
    }
    List<TypeDecl> types = new ArrayList<>();
    for (TypeDeclaration<?> type : unit.getTypes()) {
      collectType(type, pkg.isEmpty() ? "" : pkg + ".", null, types);
    }
    return new ParsedFile(file.path(), pkg, imports, wildcards, statics, types);
  }

  private static final ParserConfiguration.LanguageLevel LEGACY =
      ParserConfiguration.LanguageLevel.JAVA_8;
  private static final ParserConfiguration.LanguageLevel MODERN =
      ParserConfiguration.LanguageLevel.JAVA_21;

  private static ParseResult<CompilationUnit> parse(
      String content, ParserConfiguration.LanguageLevel level) {
    return new JavaParser(
            new ParserConfiguration().setLanguageLevel(level).setAttributeComments(false))
        .parse(content);
  }

  private static boolean ok(ParseResult<CompilationUnit> r) {
    return r.isSuccessful() && r.getResult().isPresent();
  }

  private static void addImport(
      ImportDeclaration imp,
      List<String> imports,
      List<String> wildcards,
      Map<String, String> statics) {
    String name = imp.getNameAsString();
    if (imp.isStatic()) {
      if (imp.isAsterisk()) {
        statics.merge("*", name, (a, b) -> a + "," + b);
      } else {
        int dot = name.lastIndexOf('.');
        statics.putIfAbsent(name.substring(dot + 1), name.substring(0, dot));
      }
    } else if (imp.isAsterisk()) {
      wildcards.add(name);
    } else {
      imports.add(name);
    }
  }

  private static void collectType(
      TypeDeclaration<?> type, String prefix, String outer, List<TypeDecl> out) {
    String fqcn = prefix + type.getNameAsString();
    Map<String, String> fields = new LinkedHashMap<>();
    Map<String, String> constants = new LinkedHashMap<>();
    Map<String, Integer> intConstants = new LinkedHashMap<>();
    Map<String, List<JavaModel.ValueRef>> constantSums = new LinkedHashMap<>();
    Map<String, Map<String, List<String>>> fieldAnnotations = new LinkedHashMap<>();
    boolean iface = type instanceof ClassOrInterfaceDeclaration c && c.isInterface();
    List<MethodDecl> methods = new ArrayList<>();
    List<BodyDeclaration<?>> instanceInit = new ArrayList<>();
    List<BodyDeclaration<?>> staticInit = new ArrayList<>();
    List<TypeDeclaration<?>> nested = new ArrayList<>();
    if (type instanceof com.github.javaparser.ast.body.RecordDeclaration rec) {
      rec.getParameters().forEach(p -> fields.put(p.getNameAsString(), typeName(p.getType())));
    }
    for (BodyDeclaration<?> member : type.getMembers()) {
      if (member instanceof FieldDeclaration field) {
        addField(field, iface, fields, new Constants(constants, intConstants, constantSums));
        Map<String, List<String>> annotations = Annotations.of(field);
        if (!annotations.isEmpty()) {
          field.getVariables().forEach(v -> fieldAnnotations.put(v.getNameAsString(), annotations));
        }
        (field.isStatic() ? staticInit : instanceInit).add(field);
      } else if (member instanceof InitializerDeclaration init) {
        (init.isStatic() ? staticInit : instanceInit).add(init);
      } else if (member instanceof CallableDeclaration<?> callable) {
        methods.add(method(callable));
      } else if (member instanceof TypeDeclaration<?> inner) {
        nested.add(inner);
      }
    }
    addInitializer("<instinit>", instanceInit, type, methods);
    addInitializer("<clinit>", staticInit, type, methods);
    out.add(
        new TypeDecl(
            fqcn,
            kindOf(type),
            line(type.getName()),
            outer,
            supertypes(type),
            new Members(fields, methods, constants, intConstants, fieldAnnotations, constantSums),
            Annotations.of(type)));
    for (TypeDeclaration<?> inner : nested) {
      collectType(inner, fqcn + ".", fqcn, out);
    }
  }

  /** 한 타입의 상수 표들(필드 해석 결과를 담는 곳). */
  private record Constants(
      Map<String, String> strings,
      Map<String, Integer> ints,
      Map<String, List<JavaModel.ValueRef>> sums) {}

  /**
   * 필드 선언 타입과, final(인터페이스는 암묵 final) 필드의 상수 값: 문자열·정수 리터럴, 그리고 문자열 리터럴·상수 참조를 {@code +} 로 이은 식
   * (D-059 — 조각은 연결 때 푼다).
   */
  private static void addField(
      FieldDeclaration field, boolean iface, Map<String, String> fields, Constants out) {
    for (VariableDeclarator v : field.getVariables()) {
      fields.put(v.getNameAsString(), typeName(v.getType()));
      Expression init = v.getInitializer().orElse(null);
      if (!(iface || field.isFinal()) || init == null) {
        continue;
      }
      if (init.isStringLiteralExpr()) {
        out.strings().put(v.getNameAsString(), init.asStringLiteralExpr().asString());
      } else if (init.isIntegerLiteralExpr()) {
        out.ints().put(v.getNameAsString(), init.asIntegerLiteralExpr().asNumber().intValue());
      } else {
        List<JavaModel.ValueRef> parts = new ArrayList<>();
        if (sumParts(init, parts) && parts.size() > 1) {
          out.sums().put(v.getNameAsString(), List.copyOf(parts));
        }
      }
    }
  }

  /** {@code "a/" + DIR + Views.X} → 조각들. 리터럴·이름·{@code 타입.이름} 이 아닌 것이 끼면 false(실행해야 아는 값). */
  private static boolean sumParts(Expression e, List<JavaModel.ValueRef> out) {
    int line = line(e);
    if (e.isEnclosedExpr()) {
      return sumParts(e.asEnclosedExpr().getInner(), out);
    }
    if (e.isBinaryExpr() && e.asBinaryExpr().getOperator() == BinaryExpr.Operator.PLUS) {
      return sumParts(e.asBinaryExpr().getLeft(), out)
          && sumParts(e.asBinaryExpr().getRight(), out);
    }
    if (e.isStringLiteralExpr()) {
      out.add(new JavaModel.ValueRef(e.asStringLiteralExpr().asString(), null, null, line));
      return true;
    }
    if (e.isNameExpr()) {
      out.add(new JavaModel.ValueRef(null, null, e.asNameExpr().getNameAsString(), line));
      return true;
    }
    if (e.isFieldAccessExpr()) {
      Expression scope = e.asFieldAccessExpr().getScope();
      String name = e.asFieldAccessExpr().getNameAsString();
      if (scope.isThisExpr()) {
        out.add(new JavaModel.ValueRef(null, null, name, line));
        return true;
      }
      if (scope.isNameExpr() || scope.isFieldAccessExpr()) {
        out.add(new JavaModel.ValueRef(null, scope.toString(), name, line));
        return true;
      }
    }
    return false;
  }

  private static MethodDecl method(CallableDeclaration<?> callable) {
    List<String> params = new ArrayList<>();
    List<String> names = new ArrayList<>();
    for (Parameter p : callable.getParameters()) {
      params.add(typeName(p.getType()) + (p.isVarArgs() ? "..." : ""));
      names.add(p.getNameAsString());
    }
    List<String> flags = new ArrayList<>();
    String name;
    String returns = null;
    if (callable instanceof MethodDeclaration m) {
      name = m.getNameAsString();
      returns = m.getType().isVoidType() ? null : typeName(m.getType());
      if (m.getBody().isEmpty()) {
        flags.add(Flags.ABSTRACT);
      }
      if (m.isStatic()) {
        flags.add(Flags.STATIC);
      }
      if (Accessors.isAccessor(m)) {
        flags.add(Flags.ACCESSOR);
      }
    } else {
      name = "<init>";
      flags.add(Flags.CONSTRUCTOR);
    }
    return new MethodDecl(
        name,
        params,
        names,
        returns,
        line(callable.getName()),
        flags,
        CallCollector.collect(callable, callable.getParameters()),
        Annotations.of(callable),
        CallCollector.values(callable, callable.getParameters()),
        httpParams(callable),
        ViewNames.of(callable, returns),
        formTypes(callable),
        paramArgs(callable),
        binder(callable),
        ArgResolvers.paramMarks(callable),
        ArgResolvers.facts(callable),
        Loops.of(callable));
  }

  /**
   * 요청 파라미터 이름: 매개변수 {@code @RequestParam("x")}(값이 없으면 매개변수 이름)과 몸체의 {@code
   * getParameter("x")}·{@code getParameterValues("x")} 리터럴. VO 바인딩({@code @ModelAttribute})은 읽지
   * 않는다.
   */
  private static List<String> httpParams(CallableDeclaration<?> callable) {
    java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
    for (Parameter p : callable.getParameters()) {
      List<String> v = Annotations.of(p).get("RequestParam");
      if (v != null) {
        out.add(v.isEmpty() ? p.getNameAsString() : v.get(0));
      }
    }
    for (com.github.javaparser.ast.expr.MethodCallExpr c :
        callable.findAll(com.github.javaparser.ast.expr.MethodCallExpr.class)) {
      String n = c.getNameAsString();
      if ((n.equals("getParameter") || n.equals("getParameterValues"))
          && c.getArguments().size() == 1
          && c.getArgument(0).isStringLiteralExpr()) {
        out.add(c.getArgument(0).asStringLiteralExpr().asString());
      }
    }
    return List.copyOf(out);
  }

  /** 이 애노테이션이 붙은 매개변수는 폼 객체가 아니다(요청 값을 다른 곳에서 받는다). */
  private static final java.util.Set<String> NOT_FORM =
      java.util.Set.of(
          "RequestParam",
          "RequestBody",
          "PathVariable",
          "RequestHeader",
          "CookieValue",
          "RequestAttribute",
          "SessionAttribute",
          "MatrixVariable",
          "RequestPart",
          "Value",
          "AuthenticationPrincipal");

  /**
   * 폼 객체 후보(D-057): {@code @ModelAttribute} 이거나 요청 값 애노테이션({@link #NOT_FORM})이 없는 매개변수의 타입. 소스 안
   * 클래스인지(=서블릿·Model·원시 타입이 아닌지)는 연결 때 가린다.
   */
  private static List<String> formTypes(CallableDeclaration<?> callable) {
    List<String> out = new ArrayList<>();
    for (Parameter p : callable.getParameters()) {
      if (p.getType().isPrimitiveType() || p.getType().isArrayType() || p.isVarArgs()) {
        continue;
      }
      Map<String, List<String>> a = Annotations.of(p);
      if (a.containsKey("ModelAttribute") || a.keySet().stream().noneMatch(NOT_FORM::contains)) {
        List<String> named = a.getOrDefault("ModelAttribute", List.of());
        out.add(typeName(p.getType()) + (named.isEmpty() ? "" : "@" + named.get(0)));
      }
    }
    return List.copyOf(out);
  }

  /**
   * 매개변수 자리별 제네릭 타입 인자({@code List<ItemVO>} → {@code ItemVO}, {@code Map<String,X>} → {@code
   * String,X}).
   */
  private static List<String> paramArgs(CallableDeclaration<?> callable) {
    List<String> out = new ArrayList<>();
    for (Parameter p : callable.getParameters()) {
      String args = "";
      if (p.getType() instanceof ClassOrInterfaceType c && c.getTypeArguments().isPresent()) {
        args =
            c.getTypeArguments().get().stream()
                .map(JavaFileParser::typeName)
                .collect(Collectors.joining(","));
      }
      out.add(args);
    }
    return List.copyOf(out);
  }

  /**
   * {@code @InitBinder} 메서드가 정한 바인딩 허용·금지 필드(D-058): {@code setAllowedFields("a","b*")} → {@code
   * +a}·{@code +b*}, {@code setDisallowedFields(…)} → {@code -…}. 리터럴과 {@code new String[]{…}} 만
   * 읽는다. 다른 메서드는 빈 목록.
   */
  private static List<String> binder(CallableDeclaration<?> callable) {
    if (!Annotations.of(callable).containsKey("InitBinder")) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (com.github.javaparser.ast.expr.MethodCallExpr c :
        callable.findAll(com.github.javaparser.ast.expr.MethodCallExpr.class)) {
      String sign =
          switch (c.getNameAsString()) {
            case "setAllowedFields" -> "+";
            case "setDisallowedFields" -> "-";
            default -> null;
          };
      if (sign == null) {
        continue;
      }
      for (Expression arg : c.getArguments()) {
        List<Expression> items =
            arg.isArrayCreationExpr() && arg.asArrayCreationExpr().getInitializer().isPresent()
                ? arg.asArrayCreationExpr().getInitializer().get().getValues()
                : arg.isArrayInitializerExpr()
                    ? arg.asArrayInitializerExpr().getValues()
                    : List.of(arg);
        for (Expression e : items) {
          if (e.isStringLiteralExpr()) {
            out.add(sign + e.asStringLiteralExpr().asString());
          }
        }
      }
    }
    return List.copyOf(out);
  }

  /**
   * 필드 초기식·초기화 블록 안의 호출은 가상 메서드 {@code <instinit>}(인스턴스)·{@code <clinit>}(정적)이 부른 것으로 본다. 호출이 있을 때만
   * 만든다.
   */
  private static void addInitializer(
      String name,
      List<BodyDeclaration<?>> parts,
      TypeDeclaration<?> owner,
      List<MethodDecl> methods) {
    List<JavaModel.CallSite> calls = new ArrayList<>();
    List<JavaModel.ValueRef> values = new ArrayList<>();
    for (BodyDeclaration<?> part : parts) {
      calls.addAll(CallCollector.collect(part, List.of()));
      values.addAll(CallCollector.values(part, List.of()));
    }
    if (calls.isEmpty()) {
      return;
    }
    methods.add(
        new MethodDecl(
            name,
            List.of(),
            List.of(),
            null,
            line(owner.getName()),
            List.of(name.equals("<clinit>") ? Flags.STATIC : Flags.CONSTRUCTOR),
            calls,
            Map.of(),
            values,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of()));
  }

  private static String kindOf(TypeDeclaration<?> type) {
    if (type instanceof ClassOrInterfaceDeclaration c) {
      return c.isInterface() ? "interface" : "class";
    }
    if (type instanceof EnumDeclaration) {
      return "enum";
    }
    return type.isAnnotationDeclaration() ? "annotation" : "class";
  }

  private static List<String> supertypes(TypeDeclaration<?> type) {
    List<String> out = new ArrayList<>();
    if (type instanceof ClassOrInterfaceDeclaration c) {
      c.getExtendedTypes().forEach(t -> out.add(typeName(t)));
    }
    if (type instanceof NodeWithImplements<?> impl) {
      impl.getImplementedTypes().forEach(t -> out.add(typeName(t)));
    }
    return out;
  }

  /** 타입 이름에서 제네릭을 지운다. 배열은 {@code []} 를 붙인다(배열에 대한 호출은 라이브러리 호출이다). */
  static String typeName(Type type) {
    if (type.isArrayType()) {
      return typeName(type.asArrayType().getComponentType()) + "[]";
    }
    if (type instanceof ClassOrInterfaceType c) {
      return c.getNameWithScope();
    }
    return type.asString();
  }

  static int line(Node node) {
    return node.getBegin().map(p -> p.line).orElse(0);
  }

  /** {@link MethodDecl#flags()} 값. */
  static final class Flags {
    static final String ABSTRACT = "abstract";
    static final String STATIC = "static";
    static final String ACCESSOR = "accessor";
    static final String CONSTRUCTOR = "constructor";

    private Flags() {}
  }
}
