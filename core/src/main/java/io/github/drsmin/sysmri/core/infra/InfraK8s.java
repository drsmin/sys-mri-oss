package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kubernetes 매니페스트(D-122): 워크로드(Deployment·StatefulSet·DaemonSet·Job·CronJob·Pod)의 컨테이너마다 사실 하나 —
 * 이미지, 자원 limits·requests, 준비·생존 프로브, 보안 컨텍스트, 호스트 자원, 글자 그대로 넣은 비밀값 env, JVM 옵션. HPA 는 대상 이름만.
 */
final class InfraK8s {

  static final Set<String> WORKLOADS =
      Set.of(
          "Deployment",
          "StatefulSet",
          "DaemonSet",
          "ReplicaSet",
          "Job",
          "CronJob",
          "Pod",
          "DeploymentConfig");

  private static final Pattern CONTAINER = Pattern.compile("^containers\\[(\\d+)]\\.(.+)$");
  private static final Pattern ENV =
      Pattern.compile("^env\\[(\\d+)]\\.(name|value|valueFrom)(?:$|\\.)");

  private InfraK8s() {}

  static List<CodeNode> scan(String path, String content) {
    if (!content.contains("apiVersion") || !content.contains("kind") || content.contains("{{")) {
      return List.of(); // Helm 템플릿은 값 파일과 합치기 전이라 보지 않는다
    }
    List<CodeNode> out = new ArrayList<>();
    for (List<YamlLite.Entry> doc : YamlLite.docs(content)) {
      Map<String, YamlLite.Entry> top = new LinkedHashMap<>();
      doc.forEach(e -> top.putIfAbsent(e.path(), e));
      YamlLite.Entry kind = top.get("kind");
      if (kind == null || !top.containsKey("apiVersion")) {
        continue;
      }
      String name = value(top, "metadata.name", kind.value());
      if (kind.value().equals("HorizontalPodAutoscaler")) {
        YamlLite.Entry t = top.get("spec.scaleTargetRef.name");
        if (t != null) {
          out.add(
              new InfraFact.Builder(InfraFact.NEUTRAL, path, t.line(), InfraFact.K_HPA)
                  .name(t.value())
                  .put(InfraFact.EVIDENCE, "HPA " + name + " → " + t.value())
                  .build());
        }
      } else if (WORKLOADS.contains(kind.value())) {
        out.addAll(workload(path, kind.value(), name, doc, top));
      }
    }
    return out;
  }

  private static String value(Map<String, YamlLite.Entry> top, String key, String dflt) {
    YamlLite.Entry e = top.get(key);
    return e == null ? dflt : e.value();
  }

  static String podSpec(String kind) {
    return switch (kind) {
      case "Pod" -> "spec.";
      case "CronJob" -> "spec.jobTemplate.spec.template.spec.";
      default -> "spec.template.spec.";
    };
  }

  /** 파드 단위 값(보안 컨텍스트·호스트 자원)과 컨테이너별 값을 모아 컨테이너마다 사실. */
  private static List<CodeNode> workload(
      String path,
      String kind,
      String name,
      List<YamlLite.Entry> doc,
      Map<String, YamlLite.Entry> top) {
    String pod = podSpec(kind);
    Map<Integer, List<YamlLite.Entry>> containers = new TreeMap<>();
    List<YamlLite.Entry> podLevel = new ArrayList<>();
    for (YamlLite.Entry e : doc) {
      if (!e.path().startsWith(pod)) {
        continue;
      }
      String rest = e.path().substring(pod.length());
      Matcher c = CONTAINER.matcher(rest);
      if (c.matches()) {
        containers
            .computeIfAbsent(Integer.parseInt(c.group(1)), i -> new ArrayList<>())
            .add(new YamlLite.Entry(c.group(2), e.value(), e.line()));
      } else {
        podLevel.add(new YamlLite.Entry(rest, e.value(), e.line()));
      }
    }
    List<CodeNode> out = new ArrayList<>();
    for (List<YamlLite.Entry> es : containers.values()) {
      out.add(container(path, kind, name, es, podLevel, top));
    }
    return out;
  }

  private static CodeNode container(
      String path,
      String kind,
      String workload,
      List<YamlLite.Entry> es,
      List<YamlLite.Entry> podLevel,
      Map<String, YamlLite.Entry> top) {
    int line = es.get(0).line();
    InfraFact.Builder b =
        new InfraFact.Builder(InfraFact.NEUTRAL, path, line, InfraFact.K_K8S)
            .put(InfraFact.WORKLOAD, kind + "/" + workload)
            .put(InfraFact.READINESS, "false")
            .put(InfraFact.LIVENESS, "false");
    if (Set.of("Deployment", "StatefulSet", "ReplicaSet", "DeploymentConfig").contains(kind)) {
      YamlLite.Entry r = top.get("spec.replicas");
      b.put(InfraFact.REPLICAS, r == null ? "1" : r.value(), r == null ? line : r.line());
    }
    for (YamlLite.Entry e : podLevel) {
      pod(b, e);
    }
    Map<Integer, String[]> env = new TreeMap<>();
    StringBuilder jvm = new StringBuilder();
    String cname = workload;
    for (YamlLite.Entry e : es) {
      if (e.path().equals("name")) {
        cname = e.value();
      }
      key(b, e, jvm);
      Matcher m = ENV.matcher(e.path());
      if (m.find()) {
        String[] kv = env.computeIfAbsent(Integer.parseInt(m.group(1)), i -> new String[3]);
        kv[m.group(2).equals("name") ? 0 : 1] = m.group(2).equals("valueFrom") ? "$ref" : e.value();
        kv[2] = String.valueOf(e.line());
      }
    }
    for (String[] kv : env.values()) {
      envVar(b, kv, jvm);
    }
    InfraFiles.jvm(b, jvm.toString());
    return b.name(workload.equals(cname) ? cname : workload + "/" + cname).build();
  }

  private static void envVar(InfraFact.Builder b, String[] kv, StringBuilder jvm) {
    if (kv[0] == null) {
      return;
    }
    if (kv[0].matches("(?i)JAVA_OPTS|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|CATALINA_OPTS|JVM_OPTS")) {
      jvm.append(' ').append(kv[1] == null ? "" : kv[1]);
      b.put(InfraFact.JAVA, "true");
    }
    if (InfraFiles.secretValue(kv[0], kv[1])) {
      b.add(InfraFact.SECRETS, "env " + kv[0] + "@" + kv[2]);
    }
  }

  private static void pod(InfraFact.Builder b, YamlLite.Entry e) {
    String p = e.path();
    String v = e.value();
    switch (p) {
      case "securityContext.runAsNonRoot" -> b.put(InfraFact.NON_ROOT, v, e.line());
      case "securityContext.runAsUser" -> b.put(InfraFact.RUN_AS, v, e.line());
      case "hostNetwork", "hostPID", "hostIPC" -> {
        if (v.equals("true")) {
          b.add(InfraFact.HOST, p + "@" + e.line());
        }
      }
      default -> {
        if (p.matches("volumes\\[\\d+]\\.hostPath\\.path")) {
          b.add(InfraFact.HOST, "hostPath " + v + "@" + e.line());
        }
      }
    }
  }

  private static void key(InfraFact.Builder b, YamlLite.Entry e, StringBuilder jvm) {
    String p = e.path();
    String v = e.value();
    switch (p) {
      case "image" -> {
        b.put(InfraFact.IMAGE, v, e.line()).put(InfraFact.EVIDENCE, "image: " + v);
        if (InfraFiles.javaImage(v)) {
          b.put(InfraFact.JAVA, "true");
        }
      }
      case "resources.limits.memory" ->
          b.put(InfraFact.LIM_MEM, String.valueOf(InfraUnits.megabytes(v)), e.line());
      case "resources.limits.cpu" -> b.put(InfraFact.LIM_CPU, v, e.line());
      case "resources.requests.memory" ->
          b.put(InfraFact.REQ_MEM, String.valueOf(InfraUnits.megabytes(v)), e.line());
      case "resources.requests.cpu" -> b.put(InfraFact.REQ_CPU, v, e.line());
      case "securityContext.privileged" -> b.put(InfraFact.PRIVILEGED, v, e.line());
      case "securityContext.allowPrivilegeEscalation" -> b.put(InfraFact.ESCALATION, v, e.line());
      case "securityContext.runAsNonRoot" -> b.put(InfraFact.NON_ROOT, v, e.line());
      case "securityContext.runAsUser" -> b.put(InfraFact.RUN_AS, v, e.line());
      default -> other(b, p, v, jvm);
    }
  }

  private static void other(InfraFact.Builder b, String p, String v, StringBuilder jvm) {
    if (p.startsWith("readinessProbe.")) {
      b.put(InfraFact.READINESS, "true");
    } else if (p.startsWith("livenessProbe.")) {
      b.put(InfraFact.LIVENESS, "true");
    } else if (p.startsWith("args") || p.startsWith("command")) {
      jvm.append(' ').append(v);
      if (v.matches("(?s).*\\bjava\\b.*")) {
        b.put(InfraFact.JAVA, "true");
      }
    }
  }
}
