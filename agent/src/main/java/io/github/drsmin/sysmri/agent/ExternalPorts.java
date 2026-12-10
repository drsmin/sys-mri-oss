package io.github.drsmin.sysmri.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 외부 연동 포트(D-034·D-036): 백엔드가 주입받아 바깥 시스템과 주고받는 인터페이스 — 원본 모듈에 선언됐고 이름이 DAO·매퍼·저장소가 아닌 것.
 *
 * <ul>
 *   <li><b>내보내기 포트</b>(D-034): 메서드가 모두 {@code void}(알림 발송·외부 통보). 응답·테이블에 흔적이 없어 옮기다 빠뜨리기 가장 쉽다.
 *       원본도 진짜 구현을 부르지 않고 호출만 적는다.
 *   <li><b>조회형 포트</b>(D-036): 값을 돌려받는 메서드가 있고, 원본 모듈의 구현이 모두 데이터 접근(DAO·매퍼·SqlMapClient·DataSource
 *       등)을 필드로 갖지 않는 것(대외계 실명확인 등). 수수료 정책처럼 DAO 로 계산하는 전략 인터페이스는 업무 로직이라 포트가 아니다. 원본은 진짜 구현을 불러
 *       호출과 받은 값(`ret`)을 적고(기록), 새 코드는 같은 포트.메서드의 n번째 호출에 원본의 n번째 값을 돌려준다(재생).
 * </ul>
 *
 * 호출(포트.메서드·인자·순서·받은 값)은 결과의 {@link #KEY} 로 비교한다.
 */
final class ExternalPorts {

  /** 결과에서 외부 호출 목록이 실리는 키. */
  static final String KEY = "ext";

  /** 새 코드 실행기에 케이스별 재생 값(원본 {@code ext})을 넘기는 입력 키. 실행기가 꺼내 지우므로 거래에는 가지 않는다. */
  static final String REPLAY_KEY = "@sysmri.ext";

  private static final Pattern NOT_PORT = Pattern.compile(".*(Dao|DAO|Mapper|Repository)$");

  /** 구현이 이 타입을 필드로 가지면 데이터 접근 — 조회형 포트가 아니라 업무 로직(전략)으로 본다. */
  private static final Pattern DATA_ACCESS =
      Pattern.compile(
          ".*(Dao|DAO|Mapper|Repository|SqlMapClient|SqlMapClientTemplate|SqlSession|SqlSessionTemplate"
              + "|DataSource|JdbcTemplate|JdbcClient|EntityManager)$");

  private ExternalPorts() {}

  /**
   * 포트 하나.
   *
   * @param type 인터페이스 FQCN
   * @param methods 메서드 서명(매개변수 이름 포함, 값을 돌려받으면 반환 타입도, 예 {@code send(String acctNo, String
   *     message)}·{@code verify(String custNo): String})
   * @param query 값을 돌려받는 메서드가 있나(조회형 포트, D-036)
   */
  record Port(String type, List<String> methods, boolean query) {

    Port {
      methods = List.copyOf(methods);
    }

    String simpleName() {
      return type.substring(type.lastIndexOf('.') + 1);
    }
  }

  /** 원본 백엔드 클래스(와 상위 클래스)의 필드에서 포트를 찾는다. {@code classes} = 원본 모듈을 컴파일한 폴더. */
  static List<Port> detect(Path classes, List<Path> libs, String serviceClass) {
    return detect(classes, libs, serviceClass, Map.of());
  }

  /**
   * 판정 덮어쓰기와 함께(D-039). {@code rules} 의 이름(단순 이름 또는 FQCN)이 true 면 원본 모듈 인터페이스이기만 하면 포트(이름·데이터 접근
   * 규칙을 건너뛴다 — 순수 계산처럼 보여도 바깥 시스템인 것), false 면 포트가 아니다(데이터 접근 없는 순수 계산 전략을 포트로 오인한 것). 백엔드 필드 타입에
   * 없는 이름은 오타로 보고 거절한다.
   */
  static List<Port> detect(
      Path classes, List<Path> libs, String serviceClass, Map<String, Boolean> rules) {
    return detect(classes, libs, serviceClass, rules, Map.of());
  }

  /**
   * 설정 파일의 판정과 함께(D-041). {@code defaults} 는 시스템 전체 거래에 걸친 판정이라 이번 백엔드에 없는 이름도 거절하지 않는다. 같은 이름이면
   * {@code rules}(명령행)가 앞선다.
   */
  static List<Port> detect(
      Path classes,
      List<Path> libs,
      String serviceClass,
      Map<String, Boolean> strict,
      Map<String, Boolean> defaults) {
    Map<String, Boolean> rules = new LinkedHashMap<>(defaults);
    rules.putAll(strict);
    List<URL> urls = new ArrayList<>();
    try {
      urls.add(classes.toUri().toURL());
      for (Path p : libs) {
        urls.add(p.toUri().toURL());
      }
    } catch (java.net.MalformedURLException e) {
      throw new IllegalArgumentException(e);
    }
    try (URLClassLoader cl =
        new URLClassLoader(
            "sysmri-ports", urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
      Map<String, Port> out = new LinkedHashMap<>();
      java.util.Set<String> unused = new java.util.TreeSet<>(strict.keySet());
      for (Class<?> c = Class.forName(serviceClass, false, cl);
          c != null && c != Object.class;
          c = c.getSuperclass()) {
        for (Field f : c.getDeclaredFields()) {
          Class<?> t = f.getType();
          if (!Modifier.isStatic(f.getModifiers())) {
            unused.remove(t.getName());
            unused.remove(t.getSimpleName());
            if (isPort(t, rule(rules, t), classes, cl)) {
              out.putIfAbsent(t.getName(), new Port(t.getName(), signatures(t), !allVoid(t)));
            }
          }
        }
      }
      if (!unused.isEmpty()) {
        throw new IllegalArgumentException(
            "포트 판정 설정의 이름이 백엔드(" + serviceClass + ") 필드 타입에 없다: " + unused);
      }
      return List.copyOf(out.values());
    } catch (ClassNotFoundException | LinkageError | java.io.IOException e) {
      // 포트를 못 찾으면 비교만 빠진다 — 거래 검증 자체를 막지는 않는다
      return List.of();
    }
  }

  /** 덮어쓰기 규칙: FQCN 이 단순 이름보다 먼저. 없으면 null(자동 판정). */
  private static Boolean rule(Map<String, Boolean> rules, Class<?> t) {
    Boolean r = rules.get(t.getName());
    return r != null ? r : rules.get(t.getSimpleName());
  }

  /** 덮어쓰기가 있으면 그것(port 라도 원본 모듈 인터페이스여야 한다), 없으면 자동 판정. */
  private static boolean isPort(Class<?> t, Boolean rule, Path classes, ClassLoader cl) {
    if (rule == null) {
      return isPort(t, classes, cl);
    }
    return rule && t.isInterface() && local(t, classes) && !abstracts(t).isEmpty();
  }

  private static boolean isPort(Class<?> t, Path classes, ClassLoader cl) {
    if (!t.isInterface() || NOT_PORT.matcher(t.getSimpleName()).matches() || !local(t, classes)) {
      return false;
    }
    if (abstracts(t).isEmpty()) {
      return false;
    }
    if (allVoid(t)) {
      return true;
    }
    // 값을 돌려받는다: 원본 구현이 있고 그 구현이 모두 데이터 접근을 갖지 않아야 바깥 연동이다(D-036)
    List<Class<?>> impls = implementations(t, classes, cl);
    return !impls.isEmpty() && impls.stream().noneMatch(ExternalPorts::accessesData);
  }

  private static List<Method> abstracts(Class<?> t) {
    return Arrays.stream(t.getMethods())
        .filter(m -> Modifier.isAbstract(m.getModifiers()))
        .toList();
  }

  private static boolean allVoid(Class<?> t) {
    return abstracts(t).stream().allMatch(m -> m.getReturnType() == void.class);
  }

  /** 원본 모듈에서 컴파일된 구체 클래스 중 {@code port} 를 구현한 것. */
  static List<Class<?>> implementations(Class<?> port, Path classes, ClassLoader cl) {
    List<Class<?>> out = new ArrayList<>();
    try (java.util.stream.Stream<Path> files = java.nio.file.Files.walk(classes)) {
      for (Path f : files.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
        String rel = classes.relativize(f).toString().replace(java.io.File.separatorChar, '.');
        String name = rel.substring(0, rel.length() - ".class".length());
        if (name.contains("$") || name.startsWith("sysmri.")) {
          continue;
        }
        try {
          Class<?> c = Class.forName(name, false, cl);
          if (!c.isInterface()
              && !Modifier.isAbstract(c.getModifiers())
              && port.isAssignableFrom(c)) {
            out.add(c);
          }
        } catch (ClassNotFoundException | LinkageError e) {
          // 못 읽는 클래스는 건너뛴다
        }
      }
    } catch (java.io.IOException e) {
      return List.of();
    }
    return out;
  }

  /** 클래스(상위 포함)가 데이터 접근 타입을 필드로 갖나. */
  static boolean accessesData(Class<?> impl) {
    for (Class<?> c = impl; c != null && c != Object.class; c = c.getSuperclass()) {
      for (Field f : c.getDeclaredFields()) {
        if (!Modifier.isStatic(f.getModifiers())
            && DATA_ACCESS.matcher(f.getType().getSimpleName()).matches()) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * 원본 결과의 외부 호출 목록(재생 재료). 원본이 부르지 않았으면 빈 목록. 새 코드 실행기는 이 중 받은 값({@code ret})·오류({@code error})가
   * 있는 것만 재생한다.
   */
  static List<Object> replies(Object golden) {
    if (golden instanceof Map<?, ?> m && m.get(KEY) instanceof List<?> l) {
      return List.copyOf(l);
    }
    return List.of();
  }

  /** 원본 골든에서 실제로 불린 포트만(같은 클래스의 다른 거래가 쓰는 포트는 브리프에 싣지 않는다). */
  static List<Port> called(List<Port> ports, Map<String, Object> golden) {
    java.util.Set<String> hit = new java.util.HashSet<>();
    for (Object g : golden.values()) {
      for (Object c : replies(g)) {
        if (c instanceof Map<?, ?> call && call.get("call") instanceof String s) {
          hit.add(s.substring(0, s.indexOf('.') < 0 ? s.length() : s.indexOf('.')));
        }
      }
    }
    return ports.stream().filter(p -> hit.contains(p.simpleName())).toList();
  }

  /** 원본 모듈 소스에서 컴파일된 타입인가(라이브러리 인터페이스는 포트로 보지 않는다). */
  private static boolean local(Class<?> t, Path classes) {
    CodeSource cs = t.getProtectionDomain().getCodeSource();
    if (cs == null || cs.getLocation() == null) {
      return false;
    }
    try {
      return Path.of(cs.getLocation().toURI()).equals(classes.toAbsolutePath().normalize());
    } catch (java.net.URISyntaxException | IllegalArgumentException e) {
      return false;
    }
  }

  private static List<String> signatures(Class<?> t) {
    return Arrays.stream(t.getMethods())
        .filter(m -> Modifier.isAbstract(m.getModifiers()))
        .sorted(java.util.Comparator.comparing(Method::getName))
        .map(
            m ->
                m.getName()
                    + "("
                    + Arrays.stream(m.getParameters())
                        .map(ExternalPorts::param)
                        .collect(Collectors.joining(", "))
                    + ")"
                    + (m.getReturnType() == void.class
                        ? ""
                        : ": "
                            + m.getGenericReturnType().getTypeName().replaceAll("[\\w.]+\\.", "")))
        .toList();
  }

  private static String param(Parameter p) {
    return p.getType().getSimpleName() + (p.isNamePresent() ? " " + p.getName() : "");
  }
}
