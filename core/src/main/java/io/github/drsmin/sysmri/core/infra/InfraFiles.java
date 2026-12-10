package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 언어와 상관없는 인프라 파일(D-122): Dockerfile·Containerfile 과 docker-compose. Kubernetes 매니페스트는 {@link
 * InfraK8s}. core 분석기가 직접 읽어 플러그인 여럿이 같은 파일을 두 번 싣지 않게 한다.
 */
public final class InfraFiles {

  /** 이름에 이 낱말이 들면 비밀값 이름으로 본다. */
  static final Pattern SECRET_NAME =
      Pattern.compile(
          "(?i).*(passw|pwd|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|credential).*");

  private static final Pattern JAVA_IMAGE =
      Pattern.compile(
          "(?i).*(jdk|jre|java|temurin|corretto|zulu|openjdk|liberica|semeru|graalvm|tomcat|jboss|wildfly|jetty|jeus|weblogic|maven|gradle).*");

  private static final Pattern INSTR = Pattern.compile("^([A-Za-z]+)\\s+(.*)$", Pattern.DOTALL);

  private InfraFiles() {}

  /** Java 를 돌리는 이미지로 보이나(JDK·JRE·WAS·빌드 도구 이름). */
  static boolean javaImage(String image) {
    return image != null && JAVA_IMAGE.matcher(image).matches();
  }

  /** Dockerfile 로 볼 파일 이름인가. */
  public static boolean dockerfile(String path) {
    String n = name(path);
    return n.equals("dockerfile")
        || n.equals("containerfile")
        || n.startsWith("dockerfile.")
        || n.endsWith(".dockerfile");
  }

  /** compose 파일 이름인가. */
  public static boolean compose(String path) {
    String n = name(path);
    return (n.startsWith("docker-compose") || n.startsWith("compose"))
        && (n.endsWith(".yml") || n.endsWith(".yaml"));
  }

  /** core 가 직접 읽을 파일인가(Dockerfile·compose·그 밖 yml/yaml 중 K8s 매니페스트). */
  public static boolean neutral(String path) {
    String n = name(path);
    return dockerfile(path) || n.endsWith(".yml") || n.endsWith(".yaml");
  }

  /** 파일 하나 → 사실. 모르는 파일이면 빈 목록. */
  public static List<CodeNode> scan(String path, String content) {
    try {
      if (dockerfile(path)) {
        return List.of(docker(path, content));
      }
      if (compose(path)) {
        return compose(path, content);
      }
      return InfraK8s.scan(path, content);
    } catch (RuntimeException e) {
      return List.of(); // 인프라 사실은 덤 — 한 파일이 이상해도 분석은 이어 간다
    }
  }

  static String name(String path) {
    String p = path.replace('\\', '/');
    return p.substring(p.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
  }

  // ── Dockerfile ──

  /** 이어진 줄을 합친 명령 하나. */
  record Instr(String op, String arg, int line) {}

  static List<Instr> instructions(String content) {
    List<Instr> out = new ArrayList<>();
    String[] lines = content.replace("\r", "").split("\n");
    StringBuilder cur = new StringBuilder();
    int start = 0;
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i].trim();
      if (cur.length() == 0 && (l.isEmpty() || l.startsWith("#"))) {
        continue;
      }
      if (cur.length() == 0) {
        start = i + 1;
      }
      boolean more = l.endsWith("\\");
      cur.append(more ? l.substring(0, l.length() - 1) : l).append(' ');
      if (!more) {
        Matcher m = INSTR.matcher(cur.toString().trim());
        if (m.matches()) {
          out.add(new Instr(m.group(1).toUpperCase(Locale.ROOT), m.group(2).trim(), start));
        }
        cur.setLength(0);
      }
    }
    return out;
  }

  /** Dockerfile: 마지막 단계(실행 이미지) 사실 하나. 비밀값 ENV·ARG 는 모든 단계에서. */
  static CodeNode docker(String path, String content) {
    List<Instr> all = instructions(content);
    int last = 0;
    for (int i = 0; i < all.size(); i++) {
      if (all.get(i).op().equals("FROM")) {
        last = i;
      }
    }
    InfraFact.Builder b = new InfraFact.Builder(InfraFact.NEUTRAL, path, 1, InfraFact.K_DOCKER);
    List<String> stages = new ArrayList<>();
    StringBuilder jvm = new StringBuilder();
    for (int i = 0; i < all.size(); i++) {
      instr(all.get(i), b, stages, jvm, i >= last);
    }
    jvm(b, jvm.toString());
    return b.build();
  }

  private static void instr(
      Instr in, InfraFact.Builder b, List<String> stages, StringBuilder jvm, boolean fin) {
    switch (in.op()) {
      case "FROM" -> from(in, b, stages, fin);
      case "ENV", "ARG" -> envArg(in, b, jvm);
      default -> {
        if (fin) {
          finalStage(in, b, jvm);
        }
      }
    }
  }

  /** 마지막 단계의 USER·HEALTHCHECK·ENTRYPOINT/CMD. */
  private static void finalStage(Instr in, InfraFact.Builder b, StringBuilder jvm) {
    switch (in.op()) {
      case "USER" -> b.put(InfraFact.USER, in.arg().split("\\s+")[0], in.line());
      case "HEALTHCHECK" -> {
        boolean none = in.arg().toUpperCase(Locale.ROOT).startsWith("NONE");
        b.put(InfraFact.HEALTH, none ? "false" : "true", in.line());
      }
      case "ENTRYPOINT", "CMD" -> {
        jvm.append(' ').append(in.arg());
        if (in.arg().matches("(?s).*\\bjava\\b.*")) {
          b.put(InfraFact.JAVA, "true");
        }
      }
      default -> {}
    }
  }

  private static void from(Instr in, InfraFact.Builder b, List<String> stages, boolean fin) {
    String[] t = in.arg().split("\\s+");
    String image = "";
    for (String s : t) {
      if (!s.startsWith("--")) {
        image = s;
        break;
      }
    }
    int as = in.arg().toLowerCase(Locale.ROOT).indexOf(" as ");
    String alias = as > 0 ? in.arg().substring(as + 4).trim() : "";
    boolean internal = stages.contains(image.toLowerCase(Locale.ROOT));
    if (!alias.isEmpty()) {
      stages.add(alias.toLowerCase(Locale.ROOT));
    }
    if (!fin) {
      return;
    }
    b.attrs().remove(InfraFact.USER);
    b.attrs().remove(InfraFact.line(InfraFact.USER));
    b.attrs().remove(InfraFact.HEALTH);
    b.name(alias.isEmpty() ? image : alias).at(in.line());
    if (!internal) {
      b.put(InfraFact.IMAGE, image, in.line());
    }
    b.put(InfraFact.EVIDENCE, "FROM " + in.arg());
    if (JAVA_IMAGE.matcher(image).matches()) {
      b.put(InfraFact.JAVA, "true");
    }
  }

  private static void envArg(Instr in, InfraFact.Builder b, StringBuilder jvm) {
    for (String[] kv : pairs(in.arg())) {
      String k = kv[0];
      String v = kv[1];
      if (k.matches("(?i)JAVA_OPTS|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|CATALINA_OPTS|JVM_OPTS")) {
        jvm.append(' ').append(v);
        b.put(InfraFact.JAVA, "true");
      }
      if (secretValue(k, v)) {
        b.add(InfraFact.SECRETS, in.op() + " " + k + "@" + in.line());
      }
    }
  }

  /** ENV a=b c=d · ENV a b · ARG a=b. */
  static List<String[]> pairs(String arg) {
    List<String[]> out = new ArrayList<>();
    if (!arg.contains("=")) {
      String[] t = arg.split("\\s+", 2);
      out.add(new String[] {t[0], t.length > 1 ? t[1] : ""});
      return out;
    }
    Matcher m = Pattern.compile("([\\w.-]+)=(\"[^\"]*\"|'[^']*'|\\S*)").matcher(arg);
    while (m.find()) {
      out.add(new String[] {m.group(1), YamlLite.unquote(m.group(2))});
    }
    return out;
  }

  /** 비밀값을 가리키는 이름일 뿐인 키(…_NAME·…_FILE·…_URL 등). */
  private static final Pattern NOT_SECRET =
      Pattern.compile(
          "(?i).*[_.-](name|id|path|file|url|uri|endpoint|ref|header|enabled|ttl|expir\\w*|length|size|type)$");

  /** 비밀값 이름에 글자 그대로 값이 있는가(자리 표시자·빈 값·파일 경로·이름 키 제외). */
  static boolean secretValue(String key, String value) {
    if (!SECRET_NAME.matcher(key).matches() || NOT_SECRET.matcher(key).matches() || value == null) {
      return false;
    }
    String v = value.trim();
    return !v.isEmpty()
        && !v.startsWith("$")
        && !v.startsWith("/")
        && !v.contains("{{")
        && !placeholder(key, v);
  }

  /** 예시 자리 값(changeme·&lt;…&gt;·GOOGLE_API_KEY_VAL 처럼 키 이름을 대문자로 둔 값). */
  static boolean placeholder(String key, String v) {
    if (v.matches(
        "(?i)changeme|change_me|xxx+|\\*+|<.*>|none|null|true|false|your[-_].*|replace[-_]?me.*|placeholder")) {
      return true;
    }
    return v.matches("[A-Z0-9_]+")
        && (v.contains(key.toUpperCase(Locale.ROOT)) || v.matches(".*_(VAL|VALUE|HERE)"));
  }

  /** JVM 옵션 문자열 → Xmx·MaxRAMPercentage·컨테이너 인식 끔. */
  static void jvm(InfraFact.Builder b, String opts) {
    long x = InfraUnits.xmx(opts);
    if (x > 0) {
      b.put(InfraFact.XMX, String.valueOf(x));
    }
    b.put(InfraFact.RAM_PCT, InfraUnits.ramPercent(opts));
    if (opts.contains("-XX:-UseContainerSupport")) {
      b.put(InfraFact.NO_CONTAINER, "true");
    }
  }

  // ── docker-compose ──

  static List<CodeNode> compose(String path, String content) {
    List<YamlLite.Entry> es = YamlLite.flat(content);
    java.util.Map<String, InfraFact.Builder> svc = new java.util.LinkedHashMap<>();
    java.util.Map<String, StringBuilder> jvm = new java.util.LinkedHashMap<>();
    for (YamlLite.Entry e : es) {
      if (!e.path().startsWith("services.")) {
        continue;
      }
      String rest = e.path().substring("services.".length());
      int dot = rest.indexOf('.');
      if (dot < 0) {
        continue;
      }
      String name = rest.substring(0, dot);
      String key = rest.substring(dot + 1);
      InfraFact.Builder b =
          svc.computeIfAbsent(
              name,
              n ->
                  new InfraFact.Builder(InfraFact.NEUTRAL, path, e.line(), InfraFact.K_COMPOSE)
                      .name(n)
                      .put(InfraFact.HEALTH, "false"));
      composeKey(b, key, e, jvm.computeIfAbsent(name, n -> new StringBuilder()));
    }
    List<CodeNode> out = new ArrayList<>();
    svc.forEach(
        (n, b) -> {
          jvm(b, jvm.get(n).toString());
          out.add(b.build());
        });
    return out;
  }

  private static void composeKey(
      InfraFact.Builder b, String key, YamlLite.Entry e, StringBuilder jvm) {
    String v = e.value();
    if (key.equals("image")) {
      b.put(InfraFact.IMAGE, v, e.line());
      b.put(InfraFact.EVIDENCE, "image: " + v);
      if (JAVA_IMAGE.matcher(v).matches()) {
        b.put(InfraFact.JAVA, "true");
      }
    } else {
      composeOther(b, key, e, jvm);
    }
  }

  private static void composeOther(
      InfraFact.Builder b, String key, YamlLite.Entry e, StringBuilder jvm) {
    String v = e.value();
    if (key.equals("user")) {
      b.put(InfraFact.USER, v, e.line());
    } else if (key.equals("privileged") && v.equals("true")) {
      b.put(InfraFact.PRIVILEGED, "true", e.line());
    } else if (key.equals("mem_limit") || key.equals("deploy.resources.limits.memory")) {
      b.put(InfraFact.LIM_MEM, String.valueOf(InfraUnits.megabytes(v)), e.line());
    } else if (key.startsWith("healthcheck.")) {
      b.put(
          InfraFact.HEALTH,
          key.equals("healthcheck.disable") && v.equals("true") ? "false" : "true",
          e.line());
    } else if (key.equals("network_mode") && v.equals("host")) {
      b.add(InfraFact.HOST, "network_mode: host");
    } else if (key.startsWith("environment")) {
      env(b, key, v, e.line(), jvm);
    }
  }

  private static void env(InfraFact.Builder b, String key, String v, int line, StringBuilder jvm) {
    String k;
    String val;
    if (key.startsWith("environment[")) {
      int eq = v.indexOf('=');
      k = eq < 0 ? v : v.substring(0, eq);
      val = eq < 0 ? "" : v.substring(eq + 1);
    } else {
      k = key.substring("environment.".length());
      val = v;
    }
    if (k.matches("(?i)JAVA_OPTS|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|CATALINA_OPTS|JVM_OPTS")) {
      jvm.append(' ').append(val);
      b.put(InfraFact.JAVA, "true");
    }
    if (secretValue(k, val)) {
      b.add(InfraFact.SECRETS, "environment " + k + "@" + line);
    }
  }
}
