package io.github.drsmin.sysmri.core.batch;

import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 언어 플러그인이 싣는 스케줄 사실 노드(D-121): CONTAINER {@code sched:<언어>:<경로>:<줄>:<종류>[:<이름>]}. 판정은 core {@link
 * Batch} 가 그래프만 보고 한다. 속성 이름은 여기 상수가 계약이다.
 */
public final class SchedFact {

  public static final String PREFIX = "sched:";

  /** 종류: 아래 {@code K_*}. */
  public static final String KIND = "sched.kind";

  public static final String NAME = "sched.name";

  /** cron 식(원문 그대로, 자리 표시자는 플러그인이 풀어 둔다). */
  public static final String CRON = "sched.cron";

  /** cron 식의 요일 체계가 Quartz(1=일)인가. */
  public static final String QUARTZ = "sched.quartz";

  /** 고정 간격 초. */
  public static final String EVERY = "sched.every";

  /** fixedRate·fixedDelay·interval. */
  public static final String MODE = "sched.mode";

  /**
   * 실행 대상(쉼표): 노드 id·{@code batch:}·이름·{@code sh:<파일>}·{@code job:<Spring Batch 잡>}·{@code
   * step:<스텝>}.
   */
  public static final String TARGETS = "sched.targets";

  /** 명시한 앞 작업 이름(쉼표, Control-M 조건·스텝 순서 등). */
  public static final String AFTER = "sched.after";

  /** 중복 실행 막기: shedlock·disallow·clustered·concurrent-false·xml-lock. */
  public static final String LOCK = "sched.lock";

  /** {@code @Async} 같은 비동기 실행. */
  public static final String ASYNC = "sched.async";

  /** 청크 크기(커밋 간격). 숫자가 아니면 원문. */
  public static final String CHUNK = "sched.chunk";

  /** false = 재시작 막음(preventRestart·restartable="false"). */
  public static final String RESTART = "sched.restart";

  /** Spring Batch 잡의 스텝 참조(쉼표, 순서대로). */
  public static final String STEPS = "sched.steps";

  /** 다른 이름(빈 메서드 이름·파일 이름 등, 쉼표). */
  public static final String ALIASES = "sched.aliases";

  /** 원문 SQL 로 읽는·쓰는 테이블(쉼표, 대문자). */
  public static final String READS = "sched.reads";

  public static final String WRITES = "sched.writes";

  /** 쓰는 SQL 의 종류(쉼표 INSERT·UPDATE·MERGE…). */
  public static final String WRITE_OPS = "sched.writeOps";

  /** 매퍼 문장 id(쉼표). */
  public static final String QUERIES = "sched.queries";

  /** 스텝이 태스클릿인가(청크 없이 한 트랜잭션). */
  public static final String TASKLET = "sched.tasklet";

  /** 건너뛰기·재시도 설정이 있나. */
  public static final String FAULT = "sched.fault";

  /** 시간대. */
  public static final String ZONE = "sched.zone";

  /** 원문 한 줄. */
  public static final String EVIDENCE = "sched.evidence";

  public static final String K_SCHEDULED = "scheduled";
  public static final String K_TASK_XML = "task-xml";
  public static final String K_QUARTZ = "quartz";
  public static final String K_JOB = "batch-job";
  public static final String K_STEP = "batch-step";
  public static final String K_CRONTAB = "crontab";
  public static final String K_SHELL = "shell";
  public static final String K_K8S = "k8s";
  public static final String K_CONTROLM = "controlm";
  public static final String K_CELERY = "celery";
  public static final String K_APSCHEDULER = "apscheduler";
  public static final String K_SCHEDULE_PY = "schedule-py";
  public static final String K_NODE_CRON = "node-cron";
  public static final String K_NEST = "nest";

  /** 시스템 전체 설정(Quartz 클러스터 등). */
  public static final String K_CONFIG = "config";

  private SchedFact() {}

  /** 사실 노드 하나를 짓는다. */
  public static final class Builder {
    private final String language;
    private final String path;
    private final int line;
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

    /** 같은 자리·속성에 종류만 바꾼 새 빌더. */
    public Builder copy(String newKind) {
      Builder b = new Builder(language, path, line, newKind).name(name);
      attrs.forEach((k, v) -> b.attrs.putIfAbsent(k, v));
      return b;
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

    /** 쉼표 목록에 더한다(같은 값은 한 번). */
    public Builder add(String key, String value) {
      if (value == null || value.isBlank()) {
        return this;
      }
      String had = attrs.get(key);
      if (had == null) {
        attrs.put(key, value.trim());
      } else if (!java.util.Arrays.asList(had.split(",")).contains(value.trim())) {
        attrs.put(key, had + "," + value.trim());
      }
      return this;
    }

    public Builder addAll(String key, Collection<String> values) {
      values.forEach(v -> add(key, v));
      return this;
    }

    public String get(String key) {
      return attrs.get(key);
    }

    /** 속성 하나를 뗀다(플러그인이 link 에서 풀어 쓰는 임시 값). */
    public String remove(String key) {
      return attrs.remove(key);
    }

    public String kind() {
      return kind;
    }

    public String name() {
      return name;
    }

    public CodeNode build() {
      if (!name.isEmpty()) {
        attrs.put(NAME, name);
      }
      String evidence = attrs.get(EVIDENCE);
      if (evidence != null && evidence.length() > 200) {
        attrs.put(EVIDENCE, evidence.substring(0, 200) + "…");
      }
      return new CodeNode(
          PREFIX
              + language
              + ":"
              + path
              + ":"
              + line
              + ":"
              + kind
              + (name.isEmpty() ? "" : ":" + name),
          NodeKind.CONTAINER,
          language,
          name.isEmpty() ? kind : name,
          path + ":" + line,
          attrs);
    }
  }
}
