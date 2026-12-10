package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.infra.Infra.Item;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.List;
import java.util.Set;

/** 커넥션 풀·서버·시간 제한·코드 규칙(D-122). */
final class InfraPoolRules {

  private static final Set<String> EVICTING = Set.of("dbcp", "dbcp2", "tomcat", "tomcat-dbcp");

  private InfraPoolRules() {}

  static void run(InfraRun r) {
    List<Item> pools = r.items(InfraFact.K_POOL);
    List<Item> servers = r.items(InfraFact.K_SERVER);
    long threads =
        servers.stream()
            .map(s -> s.num(InfraFact.THREADS))
            .filter(n -> n != null)
            .mapToLong(Long::longValue)
            .max()
            .orElse(-1);
    for (Item p : pools) {
      size(r, p, threads);
      waitTime(r, p);
      validation(r, p);
      lifetime(r, p);
    }
    servers.forEach(s -> server(r, s));
    List<Item> timeouts = r.items(InfraFact.K_TIMEOUT);
    timeouts.forEach(t -> timeout(r, t));
    if (!pools.isEmpty()
        && timeouts.stream()
            .noneMatch(t -> Set.of("query", "tx").contains(t.get(InfraFact.SOURCE)))) {
      Item first = pools.get(0);
      r.hit(InfraRule.TIMEOUT_CONFIG, "query", Certainty.INFERRED, first, null)
          .ev("defaultStatementTimeout·spring.transaction.default-timeout·쿼리 시간 제한 설정 없음")
          .note("코드의 @Transactional(timeout)·setQueryTimeout 으로 주면 닫는다")
          .add();
    }
    r.items(InfraFact.K_HTTP).forEach(h -> http(r, h));
    r.items(InfraFact.K_CONFIG).forEach(c -> config(r, c));
  }

  private static String label(Item p) {
    return InfraPool.label(p.get(InfraFact.PROVIDER));
  }

  private static void size(InfraRun r, Item p, long threads) {
    Long max = p.num(InfraFact.MAX);
    Long min = p.num(InfraFact.MIN_IDLE);
    if (max != null && max > r.cfg().poolMax()) {
      r.hit(InfraRule.POOL_SIZE, "large", Certainty.STATEMENT, p, InfraFact.MAX)
          .ev(label(p) + " 최대 " + max + " > 기준 " + r.cfg().poolMax())
          .add();
    }
    if (max != null && min != null && min > max) {
      r.hit(InfraRule.POOL_SIZE, "invalid", Certainty.STATEMENT, p, InfraFact.MIN_IDLE)
          .ev("최소 유휴 " + min + " > 최대 " + max)
          .add();
    }
    if (max != null && max > 0 && threads > max * r.cfg().threadsRatio()) {
      r.hit(InfraRule.POOL_SIZE, "threads", Certainty.INFERRED, p, InfraFact.MAX)
          .ev("WAS 스레드 " + threads + " · 풀 최대 " + max)
          .note("스레드와 풀이 같은 서버(인스턴스)에 뜬다고 봤다")
          .add();
    }
  }

  private static void waitTime(InfraRun r, Item p) {
    String raw = p.get(InfraFact.WAIT_MS);
    Long w = p.num(InfraFact.WAIT_MS);
    String provider = p.get(InfraFact.PROVIDER);
    if (raw == null && InfraPool.WAIT_FOREVER_DEFAULT.contains(provider)) {
      r.hit(InfraRule.POOL_WAIT, "default", Certainty.INFERRED, p, null)
          .ev(label(p) + " 대기 시간 설정 없음 → 기본 무한 대기")
          .note("JVM 시스템 속성·WAS 설정으로 따로 주면 닫는다")
          .add();
    } else if (w != null && w <= 0) {
      r.hit(InfraRule.POOL_WAIT, "infinite", Certainty.STATEMENT, p, InfraFact.WAIT_MS)
          .ev(label(p) + " 대기 " + w + " (무한)")
          .add();
    } else if (w != null && w > r.cfg().waitMillis()) {
      r.hit(InfraRule.POOL_WAIT, "long", Certainty.STATEMENT, p, InfraFact.WAIT_MS)
          .ev(label(p) + " 대기 " + InfraUnits.human(w))
          .add();
    }
  }

  private static void validation(InfraRun r, Item p) {
    if (p.get(InfraFact.VALIDATION) == null
        && InfraPool.NO_DEFAULT_VALIDATION.contains(p.get(InfraFact.PROVIDER))) {
      r.hit(InfraRule.POOL_VALIDATION, "", Certainty.STATEMENT, p, null)
          .ev(label(p) + " 검증 쿼리·대여 검사 없음")
          .add();
    }
  }

  private static void lifetime(InfraRun r, Item p) {
    Long life = p.num(InfraFact.LIFETIME_MS);
    String provider = p.get(InfraFact.PROVIDER);
    if (life != null && life == 0 && "hikari".equals(provider)) {
      r.hit(InfraRule.POOL_LIFETIME, "infinite", Certainty.STATEMENT, p, InfraFact.LIFETIME_MS)
          .ev("maxLifetime 0 (무한)")
          .add();
    } else if (life != null && life >= r.cfg().firewallMillis()) {
      r.hit(InfraRule.POOL_LIFETIME, "firewall", Certainty.INFERRED, p, InfraFact.LIFETIME_MS)
          .ev(
              "연결 수명 "
                  + InfraUnits.human(life)
                  + " ≥ 방화벽 유휴 "
                  + InfraUnits.human(r.cfg().firewallMillis()))
          .add();
    }
    Long evict = p.num(InfraFact.EVICT_MS);
    boolean idleCheck = "idle".equals(p.get(InfraFact.VALIDATION));
    if (EVICTING.contains(provider)
        && (evict == null || evict <= 0)
        && !idleCheck
        && life == null) {
      r.hit(InfraRule.POOL_LIFETIME, "evict", Certainty.STATEMENT, p, null)
          .ev(label(p) + " 유휴 연결 정리(timeBetweenEvictionRunsMillis)·testWhileIdle·최대 수명 없음")
          .add();
    }
  }

  private static void server(InfraRun r, Item s) {
    Long ct = s.num(InfraFact.CONN_TIMEOUT_MS);
    if (ct != null && ct <= 0) {
      r.hit(InfraRule.TIMEOUT_CONFIG, "infinite", Certainty.STATEMENT, s, InfraFact.CONN_TIMEOUT_MS)
          .ev("connectionTimeout " + ct + " (무한)")
          .add();
    }
    Long sess = s.num(InfraFact.SESSION_MIN);
    if (sess != null && sess <= 0) {
      r.hit(InfraRule.TIMEOUT_CONFIG, "session", Certainty.STATEMENT, s, InfraFact.SESSION_MIN)
          .ev("세션 시간 " + sess + " (만료 없음)")
          .add();
    } else if (sess != null && sess > r.cfg().sessionMinutes()) {
      r.hit(InfraRule.TIMEOUT_CONFIG, "session.long", Certainty.STATEMENT, s, InfraFact.SESSION_MIN)
          .ev("세션 시간 " + sess + "분 > 기준 " + r.cfg().sessionMinutes() + "분")
          .add();
    }
  }

  private static void timeout(InfraRun r, Item t) {
    Long ms = t.num(InfraFact.TIMEOUT_MS);
    if (ms != null && ms <= 0 && !"tx".equals(t.get(InfraFact.SOURCE))) {
      r.hit(InfraRule.TIMEOUT_CONFIG, "infinite", Certainty.STATEMENT, t, null)
          .ev(t.get(InfraFact.EVIDENCE) + " (무한)")
          .add();
    }
  }

  private static void http(InfraRun r, Item h) {
    boolean python = "python".equals(h.language());
    r.hit(
            InfraRule.TIMEOUT_HTTP,
            python ? "python" : "java",
            python ? Certainty.STATEMENT : Certainty.INFERRED,
            h,
            null)
        .ev(h.get(InfraFact.EVIDENCE))
        .note(python ? "" : "이 파일에 시간 제한 설정이 없다 — 다른 곳(빈 설정·팩토리)에서 감싸면 닫는다")
        .add();
  }

  private static void config(InfraRun r, Item c) {
    boolean ddl = c.name().equals("ddl-auto");
    String prof = c.get(InfraFact.PROFILE);
    r.hit(InfraRule.CONFIG_PROD, ddl ? "ddl" : "sql", Certainty.STATEMENT, c, null)
        .ev(c.get(InfraFact.EVIDENCE))
        .note(prof == null ? "기본 프로필(모든 환경)" : "프로필 " + prof)
        .add();
  }
}
