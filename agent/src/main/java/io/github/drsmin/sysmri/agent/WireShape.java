package io.github.drsmin.sysmri.agent;

import java.io.Externalizable;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamField;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 원본 거래 게이트웨이가 채널로 보낸 응답 {@code data} 의 Java 직렬화 모양(D-048). 옛 채널은 {@code /tx.do} 응답을 {@code
 * ObjectInputStream} 으로 읽고 그 안의 클래스(원본 VO 등 — 운영 채널엔 공유 jar 로 있다, D-031)와 값 타입({@code Long}·{@code
 * BigDecimal})을 그대로 쓴다. 비교용 {@link Canonical} 은 이 타입을 지우므로, 원본 쪽 실행기의 날 결과에서 따로 적는다: 맵·리스트·원본
 * 클래스(필드)·값 타입. 원본 클래스는 이름·직렬 버전·직렬 필드를 적어 새 프로젝트에 같은 이름의 쌍둥이 클래스를 만든다({@link #twins()}).
 *
 * <p>모양 문법: {@code {"kind":"null"}}(값을 못 봄) · {@code {"kind":"value","type":T}} · {@code
 * {"kind":"enum","type":T}} · {@code {"kind":"map","type":T,"entries":{키:모양}}} · {@code
 * {"kind":"list","type":T,"item":모양}} · {@code {"kind":"bean","type":T,"fields":{필드:모양}}}. 케이스마다 본
 * 모양을 합친다(본 적 있는 키는 모두, 값을 본 쪽 타입).
 */
final class WireShape {

  private static final int MAX_DEPTH = 16;
  private static final Map<String, Object> NULL = Map.of("kind", "null");

  private Object data = NULL;
  private final Map<String, Map<String, Object>> classes = new TreeMap<>();
  private final Set<String> warnings = new LinkedHashSet<>();
  private final Map<String, byte[]> samples = new TreeMap<>();

  /** 정상 응답을 Java 직렬화로 보내는 경계(거래코드·MCI HTTP)면 모양을 적을 빈 판, MCI TCP(문자열 전문)면 null(D-048·050). */
  static WireShape forBoundary(Boundary b) {
    return b.kind() == Boundary.Kind.MCI_TCP ? null : new WireShape();
  }

  /** 정상 응답 하나의 {@code data} 를 더한다. */
  void add(Object raw) {
    data = merge(data, shape(raw, 0));
  }

  /** 합친 모양. */
  Object data() {
    return data;
  }

  /** 쌍둥이로 만들 원본 클래스(이름 → 설명: suid·super·fields·constants). */
  Map<String, Map<String, Object>> twins() {
    return classes;
  }

  /**
   * 원본 클래스마다 처음 본 값의 Java 직렬화 바이트 — 쌍둥이가 같은 바이트를 내는지 확인한다({@link TwinSources}). 원본 클래스로더가 닫힌 뒤에도
   * 쓰도록 바이트로 둔다.
   */
  Map<String, byte[]> samples() {
    return samples;
  }

  /** 쌍둥이로 못 맞추는 것(중첩 클래스·직렬화 안 되는 응답 등). */
  List<String> warnings() {
    return List.copyOf(warnings);
  }

  static boolean jdk(String name) {
    return name.startsWith("java.") || name.startsWith("javax.");
  }

  private Map<String, Object> shape(Object v, int depth) {
    if (depth > MAX_DEPTH) {
      throw new IllegalArgumentException("응답이 너무 깊다(순환 참조?)");
    }
    if (v == null) {
      return NULL;
    }
    if (v instanceof Enum<?> e) {
      Class<?> ec = e.getDeclaringClass();
      describe(ec);
      return node("enum", ec.getName());
    }
    if (v instanceof Map<?, ?> m) {
      Map<String, Object> entries = new TreeMap<>();
      m.forEach((k, x) -> entries.merge(String.valueOf(k), shape(x, depth + 1), WireShape::merge));
      Map<String, Object> n = node("map", container(v.getClass(), "java.util.HashMap"));
      n.put("entries", entries);
      return n;
    }
    if (v instanceof Collection<?> col) {
      Object item = NULL;
      for (Object x : col) {
        item = merge(item, shape(x, depth + 1));
      }
      Map<String, Object> n = node("list", container(v.getClass(), "java.util.ArrayList"));
      n.put("item", item);
      return n;
    }
    return object(v, depth);
  }

  /** 값 하나(JDK 타입) 또는 원본 클래스(직렬 필드째). */
  private Map<String, Object> object(Object v, int depth) {
    Class<?> c = v.getClass();
    if (jdk(c.getName()) || c.isArray()) {
      if (c.isArray()) {
        warnings.add("배열 응답은 리스트로 본다: " + c.getTypeName());
      }
      return node("value", c.getName());
    }
    if (!(v instanceof Serializable)) {
      warnings.add("직렬화 안 되는 응답 클래스(원본 채널도 못 읽는다): " + c.getName());
      return node("value", c.getName());
    }
    describe(c);
    sample(c, v);
    Map<String, Object> fields = new TreeMap<>();
    for (Class<?> k = c;
        k != null && Serializable.class.isAssignableFrom(k);
        k = k.getSuperclass()) {
      for (String name : fieldNames(k)) {
        fields.merge(name, shape(read(k, name, v), depth + 1), WireShape::merge);
      }
    }
    Map<String, Object> n = node("bean", c.getName());
    n.put("fields", fields);
    return n;
  }

  /** JDK 컨테이너면 그 이름, 원본 클래스(맵·리스트 구현)면 JDK 기본으로 — 쌍둥이를 만들지 않는다. */
  private String container(Class<?> c, String fallback) {
    if (jdk(c.getName()) && !c.getName().contains("$")) {
      return c.getName();
    }
    warnings.add("공개 컨테이너가 아닌 " + c.getName() + " 는 " + fallback + " 로 보낸다");
    return fallback;
  }

  /** 처음 본 값이면 직렬화 바이트를 둔다(못 하면 경고 — 원본 채널도 못 읽는 응답). */
  private void sample(Class<?> c, Object v) {
    if (samples.containsKey(c.getName()) || !classes.containsKey(c.getName())) {
      return;
    }
    try {
      java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
      try (java.io.ObjectOutputStream o = new java.io.ObjectOutputStream(b)) {
        o.writeObject(v);
      }
      samples.put(c.getName(), b.toByteArray());
    } catch (java.io.IOException | RuntimeException e) {
      warnings.add("원본 응답 값을 직렬화하지 못했다(" + e + "): " + c.getName());
    }
  }

  /**
   * 쌍둥이가 가질 필드 이름. 기본 직렬화면 직렬 필드, 직접 직렬화(writeObject·Externalizable 등)면 정적이 아닌 선언 필드 모두 — 직렬화 메서드가
   * transient 필드를 쓰기도 한다.
   */
  static List<String> fieldNames(Class<?> k) {
    List<String> out = new ArrayList<>();
    if (custom(k).isEmpty()) {
      for (ObjectStreamField f : ObjectStreamClass.lookup(k).getFields()) {
        out.add(f.getName());
      }
      return out;
    }
    for (Field f : k.getDeclaredFields()) {
      if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) {
        out.add(f.getName());
      }
    }
    return out;
  }

  /** 클래스가 직접 선언한 직렬화 메서드 이름(Externalizable 이면 그 표시도). 기본 직렬화면 빈 목록. */
  static List<String> custom(Class<?> c) {
    List<String> out = new ArrayList<>();
    if (Externalizable.class.isAssignableFrom(c)) {
      out.add("Externalizable");
    }
    for (java.lang.reflect.Method x : c.getDeclaredMethods()) {
      if (TwinSources.SERIAL_METHODS.contains(x.getName()) && !out.contains(x.getName())) {
        out.add(x.getName());
      }
    }
    return out;
  }

  private static Object read(Class<?> owner, String name, Object target) {
    try {
      Field f = owner.getDeclaredField(name);
      f.setAccessible(true);
      return f.get(target);
    } catch (ReflectiveOperationException | RuntimeException e) {
      return null;
    }
  }

  private void describe(Class<?> c) {
    if (classes.containsKey(c.getName()) || jdk(c.getName())) {
      return;
    }
    if (c.getName().contains("$")) {
      warnings.add("중첩 클래스는 쌍둥이를 만들지 않는다: " + c.getName());
      return;
    }
    Map<String, Object> d = new LinkedHashMap<>();
    classes.put(c.getName(), d);
    if (c.isEnum()) {
      d.put("enum", true);
      List<String> names = new ArrayList<>();
      for (Object e : c.getEnumConstants()) {
        names.add(((Enum<?>) e).name());
      }
      d.put("constants", names);
      return;
    }
    ObjectStreamClass osc = ObjectStreamClass.lookup(c);
    d.put("suid", osc.getSerialVersionUID());
    List<String> custom = custom(c);
    if (!custom.isEmpty()) {
      d.put("custom", custom);
    }
    Class<?> sup = c.getSuperclass();
    if (sup != null && Serializable.class.isAssignableFrom(sup)) {
      d.put("super", sup.getName());
      if (jdk(sup.getName())) {
        warnings.add("JDK 직렬 상위 클래스 " + sup.getName() + " 는 쌍둥이에 그대로 둔다: " + c.getName());
      } else {
        describe(sup);
      }
    }
    d.put("fields", custom.isEmpty() ? fields(osc) : declaredFields(c));
    if (Modifier.isAbstract(c.getModifiers())) {
      d.put("abstract", true);
    }
  }

  /** 직렬 필드(이름·타입). 필드 타입이 원본 클래스면 그것도 쌍둥이로. */
  private List<Map<String, Object>> fields(ObjectStreamClass osc) {
    List<Map<String, Object>> fields = new ArrayList<>();
    for (ObjectStreamField f : osc.getFields()) {
      Class<?> t = f.getType();
      Map<String, Object> fd = new LinkedHashMap<>();
      fd.put("name", f.getName());
      fd.put("type", t.getTypeName());
      fields.add(fd);
      Class<?> base = t;
      while (base.isArray()) {
        base = base.getComponentType();
      }
      if (!base.isPrimitive()
          && !jdk(base.getName())
          && Serializable.class.isAssignableFrom(base)) {
        describe(base);
      }
    }
    return fields;
  }

  /** 직접 직렬화 클래스의 정적이 아닌 선언 필드(이름·제네릭 타입·transient). 필드 타입이 원본 클래스면 그것도 쌍둥이로. */
  private List<Map<String, Object>> declaredFields(Class<?> c) {
    List<Map<String, Object>> fields = new ArrayList<>();
    for (Field f : c.getDeclaredFields()) {
      int m = f.getModifiers();
      if (Modifier.isStatic(m) || f.isSynthetic()) {
        continue;
      }
      Map<String, Object> fd = new LinkedHashMap<>();
      fd.put("name", f.getName());
      fd.put("type", f.getGenericType().getTypeName());
      if (Modifier.isTransient(m)) {
        fd.put("transient", true);
      }
      fields.add(fd);
      Class<?> base = f.getType();
      while (base.isArray()) {
        base = base.getComponentType();
      }
      if (!base.isPrimitive()
          && !jdk(base.getName())
          && Serializable.class.isAssignableFrom(base)) {
        describe(base);
      }
    }
    return fields;
  }

  private static Map<String, Object> node(String kind, String type) {
    Map<String, Object> n = new LinkedHashMap<>();
    n.put("kind", kind);
    n.put("type", type);
    return n;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> merge(Object a, Object b) {
    Map<String, Object> x = (Map<String, Object>) a;
    Map<String, Object> y = (Map<String, Object>) b;
    if ("null".equals(x.get("kind"))) {
      return y;
    }
    if ("null".equals(y.get("kind")) || !x.get("kind").equals(y.get("kind"))) {
      return x;
    }
    Map<String, Object> out = new LinkedHashMap<>(x);
    for (String sub : List.of("entries", "fields")) {
      if (x.get(sub) instanceof Map<?, ?> xm && y.get(sub) instanceof Map<?, ?> ym) {
        Map<String, Object> m = new TreeMap<>((Map<String, Object>) xm);
        ((Map<String, Object>) ym).forEach((k, v) -> m.merge(k, v, WireShape::merge));
        out.put(sub, m);
      }
    }
    if (x.containsKey("item")) {
      out.put("item", merge(x.get("item"), y.get("item")));
    }
    return out;
  }

  /** 원본 클래스 설명으로 쌍둥이 원문(같은 이름·직렬 버전·직렬 필드, 인자 없는 생성자). */
  @SuppressWarnings("unchecked")
  static String twinSource(String fqcn, Map<String, Object> d) {
    int dot = fqcn.lastIndexOf('.');
    String pkg = dot < 0 ? "" : fqcn.substring(0, dot);
    String name = fqcn.substring(dot + 1);
    StringBuilder sb = new StringBuilder();
    if (!pkg.isEmpty()) {
      sb.append("package ").append(pkg).append(";\n\n");
    }
    sb.append(
        """
        /**
         * 옛 채널 호환 입구가 보내는 원본 응답 클래스의 직렬화 쌍둥이 — SYS-MRI 현대화 에이전트가 원본 %s 에서 만들었다(D-048).
         * 옛 채널(공유 jar 의 원본 클래스)이 역직렬화할 수 있게 이름·직렬 버전·직렬 필드만 같다. 업무 코드에서 쓰지 않는다 — 채널이 모두 새 API 로
         * 옮기면 이 클래스와 호환 입구를 함께 지운다.
         */
        """
            .formatted(fqcn));
    if (Boolean.TRUE.equals(d.get("enum"))) {
      sb.append("public enum ").append(name).append(" {\n  ");
      sb.append(String.join(",\n  ", (List<String>) d.get("constants")));
      sb.append("\n}\n");
      return sb.toString();
    }
    sb.append("public ")
        .append(Boolean.TRUE.equals(d.get("abstract")) ? "abstract " : "")
        .append("class ")
        .append(name);
    Object sup = d.get("super");
    if (sup != null) {
      sb.append(" extends ").append(sup);
    }
    sb.append(" implements java.io.Serializable {\n\n");
    sb.append("  private static final long serialVersionUID = ")
        .append(d.get("suid"))
        .append("L;\n");
    for (Map<String, Object> f : (List<Map<String, Object>>) d.get("fields")) {
      sb.append("  private ").append(f.get("type")).append(' ').append(f.get("name")).append(";\n");
    }
    sb.append("\n  public ").append(name).append("() {}\n}\n");
    return sb.toString();
  }
}
