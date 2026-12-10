package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 운영 어댑터 특성 케이스(D-044): 모은 프로젝트의 거래 특성 테스트 기대값에 적힌 외부 연동 호출 인자(원본 거래가 실제로 부른 것)와, 문자열 인자마다
 * 경계값(null·빈 값·공백). 같은 인자로 원본 구현과 새 어댑터를 불러 결과(받은 값·오류 여부)를 견준다.
 */
final class AdapterCases {

  private static final List<String> EDGES = Arrays.asList(null, "", " ");

  private AdapterCases() {}

  /**
   * 케이스 하나.
   *
   * @param id c01…
   * @param label 출처(어느 거래 케이스의 호출인지, 경계값이면 어느 인자)
   * @param method 포트 메서드 이름
   * @param args 인자(문자열·BigDecimal·불리언·null)
   */
  record Case(String id, String label, String method, List<Object> args) {

    Case {
      args = java.util.Collections.unmodifiableList(new ArrayList<>(args));
    }

    String call() {
      return method + "(" + String.join(", ", args.stream().map(AgentJson::write).toList()) + ")";
    }
  }

  /**
   * 부른 결과.
   *
   * @param ret 받은 값({@link Canonical} 정규화, void 면 null)
   * @param error 오류(예외 단순 이름: 메시지), 없으면 null
   */
  record Outcome(Object ret, String error) {

    /** 같은 결과인가: 둘 다 오류면 같다(오류 종류는 새 코드 몫), 아니면 받은 값이 같아야 한다. */
    boolean same(Outcome o) {
      if (error != null || o.error != null) {
        return error != null && o.error != null;
      }
      return Objects.equals(ret, o.ret);
    }

    String text() {
      return error != null ? "오류 " + error : AgentJson.write(ret);
    }
  }

  /**
   * @param project 모은 프로젝트(거래 기대값 {@code src/test/resources/sysmri/<거래>/characterization.json})
   * @param port 원본 포트 인터페이스(메서드·매개변수 이름)
   */
  static List<Case> collect(Path project, Class<?> port) throws IOException {
    String simple = port.getSimpleName();
    Map<String, Case> seen = new LinkedHashMap<>();
    Map<String, List<Object>> sample = new LinkedHashMap<>();
    for (Path spec : specs(project)) {
      Object doc = JsonText.parse(Files.readString(spec, StandardCharsets.UTF_8));
      if (!(doc instanceof Map<?, ?> d) || !(d.get("cases") instanceof List<?> cases)) {
        continue;
      }
      String tx = String.valueOf(d.get("tx"));
      for (Object c : cases) {
        if (c instanceof Map<?, ?> cm && cm.get("expected") instanceof Map<?, ?> exp) {
          for (Object call : ExternalPorts.replies(exp)) {
            recorded(call, simple, tx + " " + cm.get("id"), seen, sample);
          }
        }
      }
    }
    for (Method m : methods(port)) {
      List<Object> base = sample.getOrDefault(m.getName(), defaults(m));
      Parameter[] ps = m.getParameters();
      for (int i = 0; i < ps.length; i++) {
        if (ps[i].getType() != String.class) {
          continue;
        }
        for (String edge : EDGES) {
          List<Object> args = new ArrayList<>(base);
          args.set(i, edge);
          add(seen, m.getName(), args, "경계: " + ps[i].getName() + " = " + AgentJson.write(edge));
        }
      }
      add(seen, m.getName(), base, "기본 인자");
    }
    return List.copyOf(seen.values());
  }

  private static void recorded(
      Object call,
      String simple,
      String where,
      Map<String, Case> seen,
      Map<String, List<Object>> sample) {
    if (!(call instanceof Map<?, ?> rec) || !(rec.get("call") instanceof String name)) {
      return;
    }
    if (!name.startsWith(simple + ".") || !(rec.get("args") instanceof List<?> args)) {
      return;
    }
    String method = name.substring(simple.length() + 1);
    List<Object> a = new ArrayList<>(args);
    sample.putIfAbsent(method, a);
    add(seen, method, a, "기록: 거래 " + where);
  }

  private static void add(Map<String, Case> seen, String method, List<Object> args, String label) {
    String key = method + AgentJson.write(args);
    if (!seen.containsKey(key)) {
      String id = String.format("c%02d", seen.size() + 1);
      seen.put(key, new Case(id, label, method, args));
    }
  }

  private static List<Path> specs(Path project) throws IOException {
    Path dir = project.resolve("src/test/resources/sysmri");
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> s = Files.walk(dir)) {
      return s.filter(p -> p.getFileName().toString().equals("characterization.json"))
          .sorted()
          .toList();
    }
  }

  /** 추상 메서드(이름 순). */
  static List<Method> methods(Class<?> port) {
    return Arrays.stream(port.getMethods())
        .filter(m -> Modifier.isAbstract(m.getModifiers()))
        .sorted(Comparator.comparing(Method::getName))
        .toList();
  }

  private static List<Object> defaults(Method m) {
    List<Object> out = new ArrayList<>();
    for (Class<?> t : m.getParameterTypes()) {
      out.add(t == String.class ? "A" : t == boolean.class || t == Boolean.class ? false : 0);
    }
    return out;
  }

  /** 포트에서 이름·인자 수가 맞는 메서드. */
  static Method method(Class<?> port, Case c) {
    for (Method m : methods(port)) {
      if (m.getName().equals(c.method()) && m.getParameterCount() == c.args().size()) {
        return m;
      }
    }
    throw new IllegalArgumentException(port.getName() + " 에 " + c.method() + " 메서드가 없다");
  }

  /** 대상을 케이스 인자로 부른다. */
  static Outcome invoke(Object target, Method m, Case c) {
    Object[] args = new Object[c.args().size()];
    Class<?>[] types = m.getParameterTypes();
    for (int i = 0; i < args.length; i++) {
      args[i] = arg(c.args().get(i), types[i]);
    }
    try {
      m.setAccessible(true);
      return new Outcome(Canonical.of(m.invoke(target, args)), null);
    } catch (InvocationTargetException e) {
      Throwable t = e.getCause();
      return new Outcome(null, t.getClass().getSimpleName() + ": " + t.getMessage());
    } catch (IllegalAccessException e) {
      throw new IllegalStateException(e);
    }
  }

  /** 기록 인자를 매개변수 타입으로: 문자열·정수·실수·BigDecimal·불리언(그 밖 타입은 이번 판에 없다). */
  static Object arg(Object v, Class<?> t) {
    if (v == null) {
      return t.isPrimitive() ? arg(t == boolean.class ? Boolean.FALSE : BigDecimal.ZERO, t) : null;
    }
    if (t == String.class) {
      return v instanceof BigDecimal b ? b.toPlainString() : String.valueOf(v);
    }
    if (t == boolean.class || t == Boolean.class) {
      return Boolean.valueOf(String.valueOf(v));
    }
    return number(v instanceof BigDecimal b ? b : new BigDecimal(String.valueOf(v)), t);
  }

  private static Object number(BigDecimal n, Class<?> t) {
    if (t == int.class || t == Integer.class) {
      return n.intValue();
    }
    if (t == long.class || t == Long.class) {
      return n.longValue();
    }
    if (t == double.class || t == Double.class) {
      return n.doubleValue();
    }
    if (t == BigDecimal.class) {
      return n;
    }
    throw new IllegalArgumentException("어댑터 케이스는 단순 타입 인자만 다룬다: " + t.getName());
  }
}
