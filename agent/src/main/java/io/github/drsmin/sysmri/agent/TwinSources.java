package io.github.drsmin.sysmri.agent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 원본 응답 클래스의 직렬화 쌍둥이 원문을 만들고 확인한다(D-048·052).
 *
 * <ul>
 *   <li>기본 직렬화: 이름·직렬 버전·직렬 필드({@link WireShape#twinSource}).
 *   <li>직접 직렬화({@code writeObject}·{@code readObject}·{@code writeReplace}·{@code
 *       readResolve}·{@code Externalizable}): 정적이 아닌 필드 모두(transient 그대로)에 원본 소스의 직렬화 메서드를
 *       <b>그대로</b> 옮긴다 — 바이트 모양은 그 메서드가 정하고, 다시 쓰면 틀린다. 업무 메서드는 옮기지 않는다. import 는 옮긴 메서드가 쓰는 것만.
 * </ul>
 *
 * 확인: 쌍둥이를 따로 컴파일해(JDK 만) 원본이 낸 직렬화 바이트를 쌍둥이로 읽고, 호환 입구처럼 빈 쌍둥이에 필드를 하나씩 옮겨 다시 쓴 바이트가 원본과 같아야 한다.
 * 직렬화 메서드가 부르는 같은 클래스 도우미 메서드와 쓰는 정적 상수도 그대로 옮긴다(D-053). 컴파일이 안 되면(옮긴 메서드가 원본의 다른 클래스를 씀) 필드만인 쌍둥이로
 * 두고 경고, 바이트가 다르면 경고 — 옛 채널이 못 읽거나 다른 값을 읽는다.
 */
final class TwinSources {

  /** 직접 직렬화 메서드(클래스가 선언하면 원본 소스에서 옮긴다). */
  static final List<String> SERIAL_METHODS =
      List.of(
          "writeObject",
          "readObject",
          "readObjectNoData",
          "writeReplace",
          "readResolve",
          "writeExternal",
          "readExternal");

  private static final Pattern IMPORT =
      Pattern.compile("(?m)^\\s*import\\s+(static\\s+)?([\\w.]+(\\.\\*)?)\\s*;");

  /**
   * @param sources 쌍둥이 원문(프로젝트 기준 경로 → 원문)
   * @param warnings 못 맞춘 것
   */
  record Result(Map<String, String> sources, List<String> warnings) {}

  private TwinSources() {}

  /**
   * @param twins 원본 클래스 설명({@link WireShape#twins()})
   * @param samples 원본 직렬화 바이트({@link WireShape#samples()})
   * @param roots 원본 소스 루트들({@code src/main/java} 등). 직접 직렬화 메서드를 여기서 찾는다
   * @param work 확인용 컴파일 폴더
   */
  static Result build(
      Map<String, Map<String, Object>> twins,
      Map<String, byte[]> samples,
      List<Path> roots,
      Path work)
      throws IOException {
    List<String> warnings = new ArrayList<>();
    Map<String, String> plain = new TreeMap<>();
    Map<String, String> copied = new TreeMap<>();
    for (Map.Entry<String, Map<String, Object>> t : twins.entrySet()) {
      String fqcn = t.getKey();
      plain.put(fqcn, WireShape.twinSource(fqcn, t.getValue()));
      if (t.getValue().get("custom") instanceof List<?> custom && !custom.isEmpty()) {
        String src = find(roots, fqcn);
        if (src == null) {
          warnings.add("직접 직렬화(" + join(custom) + ") 원본 소스를 못 찾아 쌍둥이가 바이트를 못 맞춘다: " + fqcn);
          continue;
        }
        copied.put(fqcn, customSource(fqcn, t.getValue(), src));
      }
    }
    Map<String, String> chosen = new TreeMap<>(plain);
    chosen.putAll(copied);
    if (!twins.isEmpty()) {
      Path compiled = work.resolve("copied");
      JavaBuild.Result c = compile(chosen, compiled);
      if (!c.ok() && !copied.isEmpty()) {
        warnings.add(
            "원본에서 옮긴 직렬화 메서드가 쌍둥이만으로 컴파일되지 않는다(원본의 다른 클래스·메서드를 쓴다) — 필드만인 쌍둥이로 둔다: "
                + String.join(", ", copied.keySet())
                + "\n"
                + c.log().strip());
        chosen = plain;
        compiled = work.resolve("plain");
        c = compile(chosen, compiled);
      }
      if (!c.ok()) {
        throw new IllegalStateException("쌍둥이 원문이 컴파일되지 않는다:\n" + c.log());
      }
      warnings.addAll(sameBytes(compiled, twins, samples));
    }
    Map<String, String> out = new LinkedHashMap<>();
    chosen.forEach((k, v) -> out.put("src/main/java/" + k.replace('.', '/') + ".java", v));
    return new Result(out, warnings);
  }

  private static String join(List<?> l) {
    return String.join("·", l.stream().map(String::valueOf).toList());
  }

  /** 소스 루트들에서 클래스 원문. 없으면 null. */
  static String find(List<Path> roots, String fqcn) throws IOException {
    String rel = fqcn.replace('.', '/') + ".java";
    for (Path r : roots) {
      Path f = r.resolve(rel);
      if (Files.isRegularFile(f)) {
        return Files.readString(f, StandardCharsets.UTF_8);
      }
    }
    String simple = fqcn.substring(fqcn.lastIndexOf('.') + 1);
    String pkg = fqcn.lastIndexOf('.') < 0 ? "" : fqcn.substring(0, fqcn.lastIndexOf('.'));
    // 최상위가 아닌 같은 파일 속 클래스(파일 이름 ≠ 클래스 이름)
    for (Path r : roots) {
      Path dir = pkg.isEmpty() ? r : r.resolve(pkg.replace('.', '/'));
      if (!Files.isDirectory(dir)) {
        continue;
      }
      try (Stream<Path> s = Files.list(dir)) {
        for (Path f : s.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
          String text = Files.readString(f, StandardCharsets.UTF_8);
          if (JavaMembers.classBody(text, simple) != null) {
            return text;
          }
        }
      }
    }
    return null;
  }

  /** 원본 소스 루트 후보: 원본 모듈의 {@code src/main/java}, 그 옆 모듈들의 {@code src/main/java}(공유 VO 모듈). */
  static List<Path> roots(Path legacyModule) throws IOException {
    Set<Path> out = new LinkedHashSet<>();
    if (legacyModule == null) {
      return List.of();
    }
    out.add(legacyModule.resolve("src/main/java"));
    Path parent = legacyModule.toAbsolutePath().getParent();
    if (parent != null && Files.isDirectory(parent)) {
      try (Stream<Path> s = Files.list(parent)) {
        s.sorted()
            .map(p -> p.resolve("src/main/java"))
            .filter(Files::isDirectory)
            .forEach(out::add);
      }
    }
    return List.copyOf(out);
  }

  /** 직접 직렬화 쌍둥이: 필드 모두 + 원본 직렬화 메서드 그대로 + 그 메서드가 쓰는 import. */
  @SuppressWarnings("unchecked")
  static String customSource(String fqcn, Map<String, Object> d, String original) {
    String simple = fqcn.substring(fqcn.lastIndexOf('.') + 1);
    List<String> serial = JavaMembers.methods(original, simple, SERIAL_METHODS);
    // 직렬화 메서드가 부르는 같은 클래스 도우미·쓰는 정적 상수도 옮긴다(D-053) — 바이트를 정하는 코드의 일부다
    List<String> methods = new ArrayList<>(serial);
    methods.addAll(JavaMembers.helpers(original, simple, serial));
    List<String> constants =
        JavaMembers.staticFieldsUsed(original, simple, String.join("\n", methods));
    String body = String.join("\n\n", methods) + "\n" + String.join("\n", constants);
    List<String> imports = usedImports(original, body);
    int dot = fqcn.lastIndexOf('.');
    StringBuilder sb = new StringBuilder();
    if (dot > 0) {
      sb.append("package ").append(fqcn, 0, dot).append(";\n\n");
    }
    for (String i : imports) {
      sb.append(i).append('\n');
    }
    if (!imports.isEmpty()) {
      sb.append('\n');
    }
    List<String> custom = (List<String>) d.get("custom");
    boolean ext = custom.contains("Externalizable");
    sb.append(
        """
        /**
         * 옛 채널 호환 입구가 보내는 원본 응답 클래스의 직렬화 쌍둥이 — SYS-MRI 현대화 에이전트가 원본 %s 에서 만들었다(D-048·052).
         * 원본이 직렬화를 직접 해(%s) 그 메서드를 원본 소스에서 그대로 옮겼다 — 바이트 모양을 정하는 코드라 고치지 않는다. 업무 코드에서 쓰지 않는다.
         */
        """
            .formatted(fqcn, join(custom)));
    sb.append("public ")
        .append(Boolean.TRUE.equals(d.get("abstract")) ? "abstract " : "")
        .append("class ")
        .append(simple);
    if (d.get("super") != null) {
      sb.append(" extends ").append(d.get("super"));
    }
    sb.append(
        ext
            ? " implements java.io.Externalizable {\n\n"
            : " implements java.io.Serializable {\n\n");
    sb.append("  private static final long serialVersionUID = ")
        .append(d.get("suid"))
        .append("L;\n");
    for (Map<String, Object> f : (List<Map<String, Object>>) d.get("fields")) {
      sb.append("  private ")
          .append(Boolean.TRUE.equals(f.get("transient")) ? "transient " : "")
          .append(f.get("type"))
          .append(' ')
          .append(f.get("name"))
          .append(";\n");
    }
    for (String c : constants) {
      sb.append("  ").append(c).append(" // 원본 그대로\n");
    }
    sb.append("\n  public ").append(simple).append("() {}\n");
    for (String x : methods) {
      sb.append("\n  // 원본 그대로\n").append(x.strip().indent(2).stripTrailing()).append('\n');
    }
    sb.append("}\n");
    return sb.toString();
  }

  /** 옮긴 메서드 본문이 쓰는 import 만(JDK 와일드카드는 그대로). */
  private static List<String> usedImports(String original, String body) {
    List<String> imports = new ArrayList<>();
    Matcher m = IMPORT.matcher(original);
    while (m.find()) {
      String name = m.group(2);
      boolean wildcard = name.endsWith(".*");
      String last = wildcard ? "" : name.substring(name.lastIndexOf('.') + 1);
      boolean used =
          wildcard
              ? WireShape.jdk(name)
              : Pattern.compile("\\b" + Pattern.quote(last) + "\\b").matcher(body).find();
      if (used) {
        imports.add("import " + (m.group(1) == null ? "" : "static ") + name + ";");
      }
    }
    return imports;
  }

  private static JavaBuild.Result compile(Map<String, String> sources, Path out)
      throws IOException {
    Path src = out.resolve("src");
    Path cls = out.resolve("classes");
    List<Path> files = new ArrayList<>();
    for (Map.Entry<String, String> e : sources.entrySet()) {
      Path f = src.resolve(e.getKey().replace('.', '/') + ".java");
      Files.createDirectories(f.getParent());
      Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
      files.add(f);
    }
    // 빈 폴더를 클래스패스로 준다 — 안 주면 javac 가 java.class.path(원본 클래스가 있을 수 있다)를 써서 "JDK 만" 확인이 깨진다(D-053)
    Path none = Files.createDirectories(out.resolve("no-classpath"));
    return JavaBuild.compile(files, List.of(none), cls, 21);
  }

  /** 원본 바이트 → 쌍둥이로 읽기 → 빈 쌍둥이에 필드 옮기기(호환 입구가 하듯) → 다시 쓴 바이트가 같은가. */
  private static List<String> sameBytes(
      Path compiled, Map<String, Map<String, Object>> twins, Map<String, byte[]> samples)
      throws IOException {
    List<String> warnings = new ArrayList<>();
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {compiled.resolve("classes").toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      for (Map.Entry<String, byte[]> e : samples.entrySet()) {
        if (!twins.containsKey(e.getKey())
            || Boolean.TRUE.equals(twins.get(e.getKey()).get("enum"))) {
          continue;
        }
        try {
          Object read = read(e.getValue(), cl);
          Object fresh = refill(read, cl);
          byte[] again = write(fresh);
          if (!Arrays.equals(again, e.getValue())) {
            warnings.add(
                "쌍둥이 직렬화 바이트가 원본과 다르다(옛 채널이 다른 값을 읽는다): "
                    + e.getKey()
                    + " — 원본 "
                    + e.getValue().length
                    + "바이트, 쌍둥이 "
                    + again.length
                    + "바이트, 처음 다른 곳 "
                    + Arrays.mismatch(again, e.getValue()));
          }
        } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError x) {
          warnings.add("원본 직렬화 바이트를 쌍둥이로 읽지 못했다(" + x + "): " + e.getKey());
        }
      }
    }
    return warnings;
  }

  private static Object read(byte[] bytes, ClassLoader cl)
      throws IOException, ClassNotFoundException {
    try (InputStream in = new ByteArrayInputStream(bytes);
        ObjectInputStream o =
            new ObjectInputStream(in) {
              @Override
              protected Class<?> resolveClass(ObjectStreamClass desc)
                  throws IOException, ClassNotFoundException {
                try {
                  return Class.forName(desc.getName(), false, cl);
                } catch (ClassNotFoundException e) {
                  return super.resolveClass(desc);
                }
              }
            }) {
      return o.readObject();
    }
  }

  /** 호환 입구({@code LegacyWire})처럼: 인자 없는 생성자로 만든 쌍둥이에 정적이 아닌 선언 필드를 하나씩. */
  static Object refill(Object read, ClassLoader cl) throws ReflectiveOperationException {
    Class<?> c = read.getClass();
    if (c.getClassLoader() != cl) {
      return read;
    }
    Object fresh = c.getDeclaredConstructor().newInstance();
    for (Class<?> k = c;
        k != null && Serializable.class.isAssignableFrom(k);
        k = k.getSuperclass()) {
      for (Field f : k.getDeclaredFields()) {
        if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
          continue;
        }
        f.setAccessible(true);
        f.set(fresh, f.get(read));
      }
    }
    return fresh;
  }

  private static byte[] write(Object v) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    try (ObjectOutputStream o = new ObjectOutputStream(b)) {
      o.writeObject(v);
    }
    return b.toByteArray();
  }
}
