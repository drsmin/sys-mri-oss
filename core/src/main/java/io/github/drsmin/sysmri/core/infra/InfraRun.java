package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.infra.Infra.Item;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** {@link Infra} 를 짓는다(D-122): 사실을 모으고 컨테이너·풀·시간 제한 규칙을 차례로 돌린다. */
final class InfraRun {

  private final CodeGraph graph;
  private final InfraConfig cfg;
  private final List<Item> items = new ArrayList<>();
  private final List<InfraFinding> out = new ArrayList<>();
  private int skipped;

  InfraRun(CodeGraph graph, InfraConfig cfg) {
    this.graph = graph;
    this.cfg = cfg;
  }

  Infra run() {
    Set<String> skip = cfg.skipProfiles();
    for (CodeNode n : graph.nodes().values()) {
      if (n.kind() != NodeKind.CONTAINER || !n.id().startsWith(InfraFact.PREFIX)) {
        continue;
      }
      Item it =
          new Item(
              n.attributes().getOrDefault(InfraFact.KIND, ""),
              n.name(),
              n.language(),
              n.location(),
              n.attributes());
      if (skipped(it, skip)) {
        skipped++;
      } else {
        items.add(it);
      }
    }
    items.sort(Comparator.comparing(Item::kind).thenComparing(Item::location));
    InfraContainerRules.run(this);
    InfraPoolRules.run(this);
    out.sort(
        Comparator.comparingInt((InfraFinding f) -> Infra.rank(f.level()))
            .thenComparing(InfraFinding::certainty)
            .thenComparing(InfraFinding::rule)
            .thenComparing(InfraFinding::location));
    return new Infra(items, out, skipped);
  }

  private static boolean skipped(Item it, Set<String> skip) {
    String p = it.path().replace('\\', '/').toLowerCase(Locale.ROOT);
    if (p.contains("/src/test/") || p.startsWith("src/test/") || p.contains("/test/resources/")) {
      return true;
    }
    String prof = it.get(InfraFact.PROFILE);
    if (prof == null || prof.isBlank()) {
      return false;
    }
    for (String one : prof.toLowerCase(Locale.ROOT).split("[,|&!\\s]+")) {
      if (!one.isBlank() && skip.contains(one)) {
        return true;
      }
    }
    return false;
  }

  InfraConfig cfg() {
    return cfg;
  }

  List<Item> items(String... kinds) {
    Set<String> k = Set.of(kinds);
    return items.stream().filter(i -> k.contains(i.kind())).toList();
  }

  /** 소견 하나를 더한다(규칙이 꺼졌으면 버린다). */
  Draft hit(InfraRule rule, String variant, Certainty c, Item it, String attr) {
    return new Draft(rule, variant, c, it, attr);
  }

  /** 짓는 중인 소견. {@link #add} 로 넣는다. */
  final class Draft {
    private final InfraRule rule;
    private final String variant;
    private final Certainty certainty;
    private final Item item;
    private final String attr;
    private String evidence = "";
    private String note = "";
    private String location;

    Draft(InfraRule rule, String variant, Certainty c, Item item, String attr) {
      this.rule = rule;
      this.variant = variant;
      this.certainty = c;
      this.item = item;
      this.attr = attr;
    }

    Draft ev(String e) {
      evidence = e == null ? "" : e;
      return this;
    }

    /** 위치를 바로 준다(속성 줄 대신). */
    Draft at(String loc) {
      location = loc;
      return this;
    }

    Draft note(String n) {
      note = n == null ? "" : n;
      return this;
    }

    void add() {
      if (cfg.off(rule)) {
        return;
      }
      out.add(
          new InfraFinding(
              rule,
              variant,
              cfg.level(rule, variant),
              certainty,
              where(item),
              item.name(),
              location != null ? location : attr == null ? item.location() : item.at(attr),
              evidence,
              note));
    }
  }

  static String where(Item it) {
    return switch (it.kind()) {
      case InfraFact.K_DOCKER -> "Dockerfile";
      case InfraFact.K_COMPOSE -> "compose";
      case InfraFact.K_K8S -> "K8s";
      case InfraFact.K_POOL -> "커넥션 풀";
      case InfraFact.K_SERVER -> "서버";
      case InfraFact.K_HTTP -> "코드";
      default -> "설정";
    };
  }
}
