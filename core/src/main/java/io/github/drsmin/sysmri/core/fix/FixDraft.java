package io.github.drsmin.sysmri.core.fix;

import java.util.List;

/** 소견 하나를 {@link FixTask} 로 옮기는 틀(인자가 많아 이어 쓴다). ID·자리 열쇠는 {@link #build()} 가 만든다. */
final class FixDraft {

  private final FixArea area;
  private final String rule;
  private String variant = "";
  private String title = "";
  private String ref = "";
  private String level = "";
  private String certainty = "";
  private String location = "";
  private String target = "";
  private String evidence = "";
  private String note = "";
  private String why = "";
  private String advice = "";
  private List<String> entries = List.of();

  FixDraft(FixArea area, String rule) {
    this.area = area;
    this.rule = rule;
  }

  FixDraft variant(String v) {
    variant = v;
    return this;
  }

  FixDraft rule(String t, String r, String w, String a) {
    title = t;
    ref = r;
    why = w;
    advice = a;
    return this;
  }

  FixDraft grade(String l, String c) {
    level = l;
    certainty = c;
    return this;
  }

  FixDraft at(String loc, String tgt) {
    location = loc;
    target = tgt;
    return this;
  }

  FixDraft evidence(String e, String n) {
    evidence = e;
    note = n;
    return this;
  }

  FixDraft entries(List<String> e) {
    entries = e;
    return this;
  }

  FixTask build() {
    Object[] pl = FixTask.splitLocation(location);
    String path = (String) pl[0];
    String key = String.join("|", area.id(), rule, FixTask.nz(variant), path, FixTask.nz(target));
    String id = area.id() + "-" + rule + "-" + FixTask.hash(key + "|" + FixTask.stable(evidence));
    return new FixTask(
        id,
        area,
        rule,
        variant,
        title,
        ref,
        level,
        certainty,
        path,
        (Integer) pl[1],
        target,
        evidence,
        note,
        why,
        advice,
        entries,
        key,
        "");
  }
}
