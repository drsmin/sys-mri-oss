package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 인프라·설정 사실 노드(D-122): CONTAINER {@code infra:<경로>:<줄>:<종류>[:<이름>]}. 언어와 상관없는
 * 파일(Dockerfile·compose· Kubernetes)은 core 가, 언어에 딸린 설정(Spring·WAS·코드의 HTTP 클라이언트)은 언어 플러그인이 싣는다.
 * 판정은 {@link Infra} 가 그래프만 보고 한다. 속성 이름은 여기 상수가 계약이고, 값마다 {@code <속성>.line} 에 근거 줄을 둔다.
 */
public final class InfraFact {

  public static final String PREFIX = "infra:";

  /** 언어와 상관없는 파일에서 읽은 사실의 언어 칸. */
  public static final String NEUTRAL = "infra";

  public static final String KIND = "infra.kind";
  public static final String NAME = "infra.name";
  public static final String EVIDENCE = "infra.evidence";

  /** 설정 파일 프로필(application-prod 의 prod, 없으면 비움). */
  public static final String PROFILE = "infra.profile";

  // ── 컨테이너(Dockerfile·compose·K8s) ──
  public static final String IMAGE = "infra.image";
  public static final String USER = "infra.user";
  public static final String HEALTH = "infra.health";
  public static final String SECRETS = "infra.secrets";
  public static final String JAVA = "infra.java";
  public static final String XMX = "infra.xmx";
  public static final String RAM_PCT = "infra.ramPct";
  public static final String NO_CONTAINER = "infra.noContainerSupport";
  public static final String WORKLOAD = "infra.workload";
  public static final String REPLICAS = "infra.replicas";
  public static final String LIM_MEM = "infra.limits.memory";
  public static final String LIM_CPU = "infra.limits.cpu";
  public static final String REQ_MEM = "infra.requests.memory";
  public static final String REQ_CPU = "infra.requests.cpu";
  public static final String READINESS = "infra.readiness";
  public static final String LIVENESS = "infra.liveness";
  public static final String PRIVILEGED = "infra.privileged";
  public static final String ESCALATION = "infra.escalation";
  public static final String NON_ROOT = "infra.runAsNonRoot";
  public static final String RUN_AS = "infra.runAsUser";
  public static final String HOST = "infra.host";

  // ── 커넥션 풀 ──
  public static final String PROVIDER = "infra.provider";
  public static final String SOURCE = "infra.source";
  public static final String MAX = "infra.max";
  public static final String MIN_IDLE = "infra.minIdle";
  public static final String WAIT_MS = "infra.waitMs";
  public static final String VALIDATION = "infra.validation";
  public static final String LIFETIME_MS = "infra.lifetimeMs";
  public static final String IDLE_MS = "infra.idleMs";
  public static final String EVICT_MS = "infra.evictMs";

  // ── 서버·타임아웃·설정·코드 ──
  public static final String THREADS = "infra.threads";
  public static final String CONN_TIMEOUT_MS = "infra.connectionTimeoutMs";
  public static final String SESSION_MIN = "infra.sessionMinutes";
  public static final String KEY = "infra.key";
  public static final String VALUE = "infra.value";
  public static final String TIMEOUT_MS = "infra.timeoutMs";
  public static final String CLIENT = "infra.client";

  /** Dockerfile 마지막 단계. */
  public static final String K_DOCKER = "docker";

  /** docker-compose 서비스. */
  public static final String K_COMPOSE = "compose";

  /** Kubernetes 워크로드의 컨테이너. */
  public static final String K_K8S = "k8s";

  /** Kubernetes HorizontalPodAutoscaler 대상. */
  public static final String K_HPA = "hpa";

  public static final String K_POOL = "pool";

  /** WAS·내장 서버(스레드·연결·세션 시간). */
  public static final String K_SERVER = "server";

  /** 설정 파일 시간 제한 한 줄(문장·트랜잭션·외부 호출). */
  public static final String K_TIMEOUT = "timeout";

  /** 운영에 남으면 위험한 설정 한 줄(ddl-auto·show-sql). */
  public static final String K_CONFIG = "config";

  /** 시간 제한 없이 만든 HTTP 클라이언트(코드). */
  public static final String K_HTTP = "http";

  private InfraFact() {}

  /** 속성 이름의 근거 줄 키. */
  public static String line(String attr) {
    return attr + ".line";
  }

  /** 사실 하나를 짓는다. */
  public static final class Builder {
    private final String language;
    private final String path;
    private int line;
    private final String kind;
    private String name = "";
    private final Map<String, String> attrs = new LinkedHashMap<>();

    public Builder(String language, String path, int line, String kind) {
      this.language = language;
      this.path = path;
      this.line = line;
      this.kind = kind;
      attrs.put(KIND, kind);
    }

    /** 사실의 줄(노드 id·위치)을 바꾼다. */
    public Builder at(int l) {
      line = l;
      return this;
    }

    public Builder name(String n) {
      name = n == null ? "" : n.trim();
      return this;
    }

    public Builder put(String key, String value) {
      if (value != null && !value.isBlank()) {
        attrs.put(key, value.trim());
      }
      return this;
    }

    /** 값과 근거 줄. */
    public Builder put(String key, String value, int at) {
      if (value != null && !value.isBlank()) {
        attrs.put(key, value.trim());
        attrs.put(line(key), String.valueOf(at));
      }
      return this;
    }

    /** 쉼표 목록에 더한다. */
    public Builder add(String key, String value) {
      if (value == null || value.isBlank()) {
        return this;
      }
      attrs.merge(key, value.trim(), (a, b) -> a + "," + b);
      return this;
    }

    public String get(String key) {
      return attrs.get(key);
    }

    public Map<String, String> attrs() {
      return attrs;
    }

    public String kind() {
      return kind;
    }

    public boolean has(String key) {
      return attrs.containsKey(key);
    }

    public CodeNode build() {
      if (!name.isEmpty()) {
        attrs.put(NAME, name);
      }
      String e = attrs.get(EVIDENCE);
      if (e != null && e.length() > 200) {
        attrs.put(EVIDENCE, e.substring(0, 200) + "…");
      }
      return new CodeNode(
          PREFIX + path + ":" + line + ":" + kind + (name.isEmpty() ? "" : ":" + name),
          NodeKind.CONTAINER,
          language,
          name.isEmpty() ? kind : name,
          path + ":" + line,
          attrs);
    }
  }
}
