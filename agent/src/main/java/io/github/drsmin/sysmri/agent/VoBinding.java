package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 입력 Map 을 VO 에 바인딩하는 백엔드(D-038): 키가 {@code input.get("k")} 로 드러나지 않고 바인더 호출 하나로 VO 속성에 들어간다. 바인딩
 * 문장은 입력 Map 변수를 인자로 넘기면서 VO 타입을 함께 넘기는 호출이다 — {@code (T) Binder.bind(input, T.class)}, {@code
 * BeanUtils.populate(vo, input)}(vo 는 T 로 선언), {@code new T(input)}. 키 = 그 VO 의 단순 타입(문자열·숫자)
 * setter 속성 중 거래가 실제로 읽는 것: 바인딩된 변수의 getter 를 부르거나, 변수 자체를 DAO 등에 넘기면 SQL 바인드 변수 이름과 같은 속성. 거래가 다시
 * set 하는 속성은 입력이 아니다. 읽는 속성을 못 찾으면 단순 타입 속성 전부. 숫자 여부는 속성 타입(바인더가 변환한다).
 */
final class VoBinding {

  private static final Set<String> TEXT =
      Set.of("String", "char", "Character", "boolean", "Boolean");
  private static final Set<String> NUMBER =
      Set.of(
          "long",
          "Long",
          "int",
          "Integer",
          "short",
          "Short",
          "double",
          "Double",
          "float",
          "Float",
          "BigDecimal",
          "BigInteger");
  private static final Pattern SETTER =
      Pattern.compile(
          "public\\s+void\\s+set(\\w+)\\s*\\(\\s*(?:final\\s+)?([\\w.]+)\\s+\\w+\\s*\\)");

  private VoBinding() {}

  /** VO 속성 하나. */
  record Property(String name, String type) {
    boolean numeric() {
      return NUMBER.contains(type.substring(type.lastIndexOf('.') + 1));
    }
  }

  /**
   * 찾은 바인딩.
   *
   * @param voType VO FQCN
   * @param variable 바인딩된 변수 이름(못 찾으면 null)
   * @param properties 거래 입력으로 보는 속성(setter 선언 순서)
   */
  record Bound(String voType, String variable, List<Property> properties) {
    Bound {
      properties = List.copyOf(properties);
    }
  }

  /**
   * @param source 백엔드 파일 원문(import·package 로 VO 위치를 찾는다)
   * @param body 백엔드 메서드 원문(선언부터)
   * @param mapParam 입력 Map 매개변수 이름
   * @param javaRoot 원본 모듈 {@code src/main/java}
   * @param sqlParams 거래 SQL 바인드 변수 이름
   */
  static Optional<Bound> find(
      String source, String body, String mapParam, Path javaRoot, Set<String> sqlParams)
      throws IOException {
    String code = body.substring(body.indexOf('{') + 1);
    Pattern arg = Pattern.compile("[(,]\\s*" + Pattern.quote(mapParam) + "\\s*[,)]");
    for (String st : code.split(";")) {
      if (!arg.matcher(st).find()) {
        continue;
      }
      Candidate c = candidate(st, mapParam, code);
      if (c == null) {
        continue;
      }
      Path file = voFile(source, c.type(), javaRoot);
      if (file == null) {
        continue;
      }
      List<Property> all = setters(Files.readString(file, StandardCharsets.UTF_8));
      if (all.isEmpty()) {
        continue;
      }
      String fqcn =
          javaRoot
              .relativize(file)
              .toString()
              .replace(java.io.File.separatorChar, '.')
              .replaceAll("\\.java$", "");
      return Optional.of(new Bound(fqcn, c.variable(), used(all, c.variable(), code, sqlParams)));
    }
    return Optional.empty();
  }

  private record Candidate(String type, String variable) {}

  /** 바인딩 문장에서 VO 타입과 변수: {@code T.class} → 대입 변수, {@code new T(map)}, 아니면 다른 인자 변수의 선언 타입. */
  private static Candidate candidate(String st, String mapParam, String code) {
    Matcher assigned = Pattern.compile("(\\w+)\\s*=[^=]").matcher(st);
    String target = assigned.find() ? assigned.group(1) : null;
    Matcher cls = Pattern.compile("\\b([A-Z]\\w*)\\s*\\.\\s*class\\b").matcher(st);
    if (cls.find()) {
      return new Candidate(cls.group(1), target);
    }
    Matcher ctor =
        Pattern.compile("\\bnew\\s+([A-Z]\\w*)\\s*\\(\\s*" + Pattern.quote(mapParam) + "\\s*\\)")
            .matcher(st);
    if (ctor.find()) {
      return new Candidate(ctor.group(1), target);
    }
    Matcher call = Pattern.compile("\\(([^()]*)\\)").matcher(st);
    while (call.find()) {
      List<String> args = List.of(call.group(1).split(","));
      if (args.stream().noneMatch(a -> a.strip().equals(mapParam))) {
        continue;
      }
      for (String a : args) {
        String v = a.strip();
        if (v.equals(mapParam) || !v.matches("\\w+")) {
          continue;
        }
        Matcher decl =
            Pattern.compile("\\b([A-Z]\\w*)\\s+" + Pattern.quote(v) + "\\s*[=;]").matcher(code);
        if (decl.find()) {
          return new Candidate(decl.group(1), v);
        }
      }
    }
    return null;
  }

  /** 타입 단순 이름 → 원본 모듈의 소스 파일(import, 없으면 같은 패키지). */
  private static Path voFile(String source, String simple, Path javaRoot) {
    Matcher imp =
        Pattern.compile("import\\s+([\\w.]+\\." + Pattern.quote(simple) + ")\\s*;").matcher(source);
    String fqcn;
    if (imp.find()) {
      fqcn = imp.group(1);
    } else {
      Matcher pkg = Pattern.compile("package\\s+([\\w.]+)\\s*;").matcher(source);
      fqcn = (pkg.find() ? pkg.group(1) + "." : "") + simple;
    }
    Path f = javaRoot.resolve(fqcn.replace('.', '/') + ".java");
    return Files.isRegularFile(f) ? f : null;
  }

  /** 단순 타입 setter 속성(선언 순서). */
  static List<Property> setters(String voSource) {
    List<Property> out = new ArrayList<>();
    Matcher m = SETTER.matcher(voSource);
    while (m.find()) {
      String type = m.group(2);
      String simple = type.substring(type.lastIndexOf('.') + 1);
      if (TEXT.contains(simple) || NUMBER.contains(simple)) {
        out.add(
            new Property(
                Character.toLowerCase(m.group(1).charAt(0)) + m.group(1).substring(1), type));
      }
    }
    return out;
  }

  private static List<Property> used(
      List<Property> all, String var, String code, Set<String> sqlParams) {
    if (var == null) {
      return all;
    }
    String v = Pattern.quote(var);
    boolean passed = Pattern.compile("[(,]\\s*" + v + "\\s*[,)]").matcher(code).find();
    List<Property> out = new ArrayList<>();
    for (Property p : all) {
      String cap = Character.toUpperCase(p.name().charAt(0)) + p.name().substring(1);
      boolean got =
          Pattern.compile("\\b" + v + "\\s*\\.\\s*(?:get|is)" + cap + "\\s*\\(")
              .matcher(code)
              .find();
      // 넘긴 VO 를 SQL 이 읽어도, 거래가 먼저 다시 채우는 속성(채번 등)은 입력이 아니다
      boolean reset =
          Pattern.compile("\\b" + v + "\\s*\\.\\s*set" + cap + "\\s*\\(").matcher(code).find();
      if (got || (passed && sqlParams.contains(p.name()) && !reset)) {
        out.add(p);
      }
    }
    return out.isEmpty() ? all : out;
  }
}
