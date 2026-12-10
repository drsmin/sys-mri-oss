package io.github.drsmin.sysmri.core.batch;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 배치 작업 하나를 짓는 동안의 것(D-121, {@link BatchRun}·{@link BatchRules} 가 함께 쓴다). */
final class BatchWork {
  final String name;
  final String kind;
  final String language;
  final String location;
  final CodeNode fact;
  Cron cron;
  final Set<String> aliases = new LinkedHashSet<>();
  final Set<String> seeds = new TreeSet<>();
  final Set<String> reads = new TreeSet<>();
  final Set<String> writes = new TreeSet<>();
  final Map<String, Set<String>> ops = new TreeMap<>();
  final Set<String> noWhere = new TreeSet<>();
  final Set<String> upsert = new TreeSet<>();
  final Set<String> after = new LinkedHashSet<>();
  final Set<String> targets = new LinkedHashSet<>();
  final Set<String> unresolved = new LinkedHashSet<>();
  final List<CodeNode> stepFacts = new ArrayList<>();
  final List<CodeNode> sbJobFacts = new ArrayList<>();
  String lock = "";
  List<BatchHistory.Run> runs = List.of();
  BatchHistory.Stats stats;
  BitSet active = new BitSet(Cron.DAY);
  int dur;

  BatchWork(String name, String kind, String language, String location, CodeNode fact) {
    this.name = name;
    this.kind = kind;
    this.language = language;
    this.location = location;
    this.fact = fact;
    aliases.add(name);
  }

  String attr(String k) {
    return fact == null ? null : fact.attributes().get(k);
  }

  boolean timed() {
    return cron != null && cron.ok();
  }

  String when() {
    return cron == null ? "시각 모름" : cron.ok() ? cron.human() : cron.text();
  }

  String evidence() {
    String e = attr(SchedFact.EVIDENCE);
    return e == null ? when() : e;
  }
}
