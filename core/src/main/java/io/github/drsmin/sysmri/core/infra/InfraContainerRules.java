package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.infra.Infra.Item;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** 컨테이너 규칙(D-122): Dockerfile·compose·Kubernetes. */
final class InfraContainerRules {

  private static final Set<String> SERVICES =
      Set.of("Deployment", "StatefulSet", "DaemonSet", "DeploymentConfig");

  private InfraContainerRules() {}

  static void run(InfraRun r) {
    List<Item> docker = r.items(InfraFact.K_DOCKER);
    List<Item> compose = r.items(InfraFact.K_COMPOSE);
    List<Item> k8s = r.items(InfraFact.K_K8S);
    Set<String> hpa = r.items(InfraFact.K_HPA).stream().map(Item::name).collect(Collectors.toSet());
    boolean k8sNonRoot =
        !k8s.isEmpty()
            && k8s.stream()
                .allMatch(
                    k ->
                        k.is(InfraFact.NON_ROOT)
                            || k.get(InfraFact.RUN_AS) != null
                                && !"0".equals(k.get(InfraFact.RUN_AS)));
    docker.forEach(d -> docker(r, d, !k8s.isEmpty(), k8sNonRoot));
    compose.forEach(c -> compose(r, c));
    Item onlyDocker = docker.size() == 1 ? docker.get(0) : null;
    for (Item k : k8s) {
      k8s(r, k, hpa);
      jvm(r, k, onlyDocker);
    }
  }

  // ── Dockerfile ──

  private static void docker(InfraRun r, Item d, boolean hasK8s, boolean k8sNonRoot) {
    String user = d.get(InfraFact.USER);
    if (user == null && !k8sNonRoot) {
      r.hit(InfraRule.IMAGE_ROOT, "docker", Certainty.STATEMENT, d, null)
          .ev("USER 없음 · " + nz(d.get(InfraFact.EVIDENCE)))
          .note(hasK8s ? "K8s securityContext.runAsNonRoot 로 막았으면 닫는다" : "")
          .add();
    } else if (user != null && root(user)) {
      r.hit(InfraRule.IMAGE_ROOT, "explicit", Certainty.STATEMENT, d, InfraFact.USER)
          .ev("USER " + user)
          .add();
    }
    tag(r, d, "");
    secrets(r, d, "docker");
    if (!hasK8s && d.is(InfraFact.JAVA) && d.get(InfraFact.HEALTH) == null) {
      r.hit(InfraRule.HEALTH_PROBE, "docker", Certainty.STATEMENT, d, null)
          .ev("HEALTHCHECK 없음")
          .note("오케스트레이터(K8s·ECS)의 확인으로 대신하면 닫는다")
          .add();
    }
    if (d.is(InfraFact.NO_CONTAINER)) {
      r.hit(InfraRule.JVM_MEMORY, "nosupport", Certainty.STATEMENT, d, null)
          .ev("-XX:-UseContainerSupport")
          .add();
    }
  }

  static boolean root(String user) {
    String u = user.trim().toLowerCase(Locale.ROOT);
    return u.equals("root") || u.equals("0") || u.startsWith("root:") || u.startsWith("0:");
  }

  private static String nz(String s) {
    return s == null ? "" : s;
  }

  /** 이미지 태그: latest·없음. 자리 표시자·scratch·다이제스트는 넘어간다. */
  private static void tag(InfraRun r, Item it, String variant) {
    String image = it.get(InfraFact.IMAGE);
    if (image == null || image.contains("$") || image.contains("{{") || image.contains("@sha256")) {
      return;
    }
    String last = image.substring(image.lastIndexOf('/') + 1);
    if (last.equals("scratch")) {
      return;
    }
    int colon = last.indexOf(':');
    String tag = colon < 0 ? "" : last.substring(colon + 1);
    if (!tag.isEmpty() && !tag.equals("latest")) {
      return;
    }
    String v = variant.isEmpty() ? (tag.isEmpty() ? "none" : "latest") : variant;
    r.hit(InfraRule.IMAGE_TAG, v, Certainty.STATEMENT, it, InfraFact.IMAGE)
        .ev(image + (tag.isEmpty() ? " (태그 없음 = latest)" : ""))
        .add();
  }

  private static void secrets(InfraRun r, Item it, String variant) {
    String s = it.get(InfraFact.SECRETS);
    if (s == null) {
      return;
    }
    for (String one : s.split(",")) {
      int at = one.lastIndexOf('@');
      String label = at < 0 ? one : one.substring(0, at);
      String loc = at < 0 ? it.location() : it.path() + ":" + one.substring(at + 1);
      r.hit(InfraRule.SECRET_ENV, variant, Certainty.STATEMENT, it, null)
          .at(loc)
          .ev(label + "=(값 가림)")
          .add();
    }
  }

  // ── compose ──

  private static void compose(InfraRun r, Item c) {
    tag(r, c, "compose");
    secrets(r, c, "compose");
    if (c.is(InfraFact.PRIVILEGED)) {
      r.hit(
              InfraRule.CONTAINER_PRIVILEGE,
              "privileged",
              Certainty.STATEMENT,
              c,
              InfraFact.PRIVILEGED)
          .ev("privileged: true")
          .add();
    }
    if (c.get(InfraFact.HOST) != null) {
      r.hit(InfraRule.CONTAINER_PRIVILEGE, "host", Certainty.STATEMENT, c, null)
          .ev(c.get(InfraFact.HOST))
          .add();
    }
    if (c.is(InfraFact.JAVA) && c.get(InfraFact.USER) != null && root(c.get(InfraFact.USER))) {
      r.hit(InfraRule.IMAGE_ROOT, "compose", Certainty.STATEMENT, c, InfraFact.USER)
          .ev("user: " + c.get(InfraFact.USER))
          .add();
    }
    Long lim = c.num(InfraFact.LIM_MEM);
    Long xmx = c.num(InfraFact.XMX);
    if (lim != null && lim > 0 && xmx != null && xmx >= lim * r.cfg().heapRatio()) {
      r.hit(InfraRule.JVM_MEMORY, "over", Certainty.STATEMENT, c, InfraFact.LIM_MEM)
          .ev("-Xmx" + xmx + "m · 메모리 한도 " + lim + "MB")
          .add();
    }
  }

  // ── Kubernetes ──

  private static void k8s(InfraRun r, Item k, Set<String> hpa) {
    tag(r, k, "");
    secrets(r, k, "k8s");
    String kind = k.get(InfraFact.WORKLOAD).split("/")[0];
    String workload = k.get(InfraFact.WORKLOAD).substring(kind.length() + 1);
    if (SERVICES.contains(kind)) {
      probes(r, k);
    }
    resources(r, k);
    privilege(r, k);
    nonRoot(r, k);
    Long rep = k.num(InfraFact.REPLICAS);
    if (rep != null && rep <= 1 && !hpa.contains(workload)) {
      r.hit(InfraRule.REPLICAS_SINGLE, "", Certainty.STATEMENT, k, InfraFact.REPLICAS)
          .ev("replicas: " + rep)
          .note("HPA 없음")
          .add();
    }
  }

  private static void probes(InfraRun r, Item k) {
    if (!k.is(InfraFact.READINESS)) {
      r.hit(InfraRule.HEALTH_PROBE, "readiness", Certainty.STATEMENT, k, null)
          .ev("readinessProbe 없음")
          .add();
    }
    if (!k.is(InfraFact.LIVENESS)) {
      r.hit(InfraRule.HEALTH_PROBE, "liveness", Certainty.STATEMENT, k, null)
          .ev("livenessProbe 없음")
          .add();
    }
  }

  private static void resources(InfraRun r, Item k) {
    if (k.get(InfraFact.LIM_MEM) == null) {
      r.hit(InfraRule.RESOURCES_LIMIT, "memory", Certainty.STATEMENT, k, null)
          .ev("resources.limits.memory 없음")
          .add();
    }
    if (k.get(InfraFact.REQ_MEM) == null && k.get(InfraFact.REQ_CPU) == null) {
      r.hit(InfraRule.RESOURCES_LIMIT, "requests", Certainty.STATEMENT, k, null)
          .ev("resources.requests 없음")
          .add();
    }
  }

  private static void privilege(InfraRun r, Item k) {
    if (k.is(InfraFact.PRIVILEGED)) {
      r.hit(
              InfraRule.CONTAINER_PRIVILEGE,
              "privileged",
              Certainty.STATEMENT,
              k,
              InfraFact.PRIVILEGED)
          .ev("securityContext.privileged: true")
          .add();
    }
    if (k.is(InfraFact.ESCALATION)) {
      r.hit(
              InfraRule.CONTAINER_PRIVILEGE,
              "escalation",
              Certainty.STATEMENT,
              k,
              InfraFact.ESCALATION)
          .ev("allowPrivilegeEscalation: true")
          .add();
    }
    if (k.get(InfraFact.HOST) != null) {
      r.hit(InfraRule.CONTAINER_PRIVILEGE, "host", Certainty.STATEMENT, k, null)
          .ev(k.get(InfraFact.HOST).replaceAll("@\\d+", ""))
          .add();
    }
  }

  private static void nonRoot(InfraRun r, Item k) {
    String runAs = k.get(InfraFact.RUN_AS);
    if (runAs != null && runAs.trim().equals("0")) {
      r.hit(InfraRule.IMAGE_ROOT, "explicit", Certainty.STATEMENT, k, InfraFact.RUN_AS)
          .ev("runAsUser: 0")
          .add();
    } else if (runAs == null && !k.is(InfraFact.NON_ROOT)) {
      r.hit(InfraRule.IMAGE_ROOT, "k8s", Certainty.INFERRED, k, null)
          .ev("runAsNonRoot·runAsUser 없음")
          .note("이미지에 USER 가 있으면 root 가 아니다")
          .add();
    }
  }

  /** JVM 힙 대 메모리 한도. 컨테이너에 힙 설정이 없고 Dockerfile 이 하나뿐이면 그 값을 쓴다(추정). */
  private static void jvm(InfraRun r, Item k, Item docker) {
    Item src = heapSource(k, docker);
    Long lim = k.num(InfraFact.LIM_MEM);
    if (!(k.is(InfraFact.JAVA) || src != k) || lim == null || lim <= 0) {
      return;
    }
    Certainty c = src == k ? Certainty.STATEMENT : Certainty.INFERRED;
    String note = src == k ? "" : "힙은 " + src.location() + " 의 JVM 옵션";
    Long xmx = src.num(InfraFact.XMX);
    if (xmx != null && xmx >= lim * r.cfg().heapRatio()) {
      r.hit(InfraRule.JVM_MEMORY, "over", c, k, InfraFact.LIM_MEM)
          .ev("-Xmx" + xmx + "m · limits.memory " + lim + "MB")
          .note(note)
          .add();
    } else if (xmx == null && src.get(InfraFact.RAM_PCT) == null) {
      r.hit(InfraRule.JVM_MEMORY, "default", c, k, InfraFact.LIM_MEM)
          .ev("힙 설정 없음 · limits.memory " + lim + "MB → 기본 힙 약 " + lim / 4 + "MB")
          .add();
    }
  }

  /** 힙 설정을 읽을 곳: 컨테이너 자신, 없으면 하나뿐인 Java Dockerfile. */
  private static Item heapSource(Item k, Item docker) {
    boolean own = k.get(InfraFact.XMX) != null || k.get(InfraFact.RAM_PCT) != null;
    return own || docker == null || !docker.is(InfraFact.JAVA) ? k : docker;
  }
}
