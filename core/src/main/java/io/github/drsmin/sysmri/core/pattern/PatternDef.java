package io.github.drsmin.sysmri.core.pattern;

import java.util.List;
import java.util.Objects;

/**
 * 정식 패턴(FR-81): 단계 역할의 순서.
 *
 * @param id 패턴 id(예 {@code P01}) — 규칙 파일 안에서 유일, 덮어쓰기 파일이 같은 id 로 바꾼다
 * @param name 사람이 읽는 이름
 * @param group FR-81 기본 묶음 분류(예 "Spring MVC 3계층")
 * @param stages 단계 순서
 * @param disabled 덮어쓰기 파일이 끈 패턴(분류에 쓰지 않는다)
 * @param provenance 사람이 등록했으면 그 기록
 * @param language 이 패턴이 묶인 언어(예 {@code python}) — 흐름에 그 언어 노드가 없으면 후보에서 뺀다(D-112). 빈 값이면 모든 언어에 열림
 */
public record PatternDef(
    String id,
    String name,
    String group,
    List<Stage> stages,
    boolean disabled,
    Provenance provenance,
    String language) {

  /** 언어에 묶이지 않은 패턴. */
  public PatternDef(
      String id,
      String name,
      String group,
      List<Stage> stages,
      boolean disabled,
      Provenance provenance) {
    this(id, name, group, stages, disabled, provenance, "");
  }

  public PatternDef {
    Objects.requireNonNull(id, "id");
    name = name == null ? id : name;
    group = group == null ? "" : group;
    stages = List.copyOf(stages);
    provenance = provenance == null ? Provenance.NONE : provenance;
    language = language == null ? "" : language.strip();
  }

  /** 언어를 정한 같은 패턴(이미 정해져 있으면 그대로). */
  public PatternDef withDefaultLanguage(String lang) {
    if (!language.isEmpty() || lang == null || lang.isBlank()) {
      return this;
    }
    return new PatternDef(id, name, group, stages, disabled, provenance, lang);
  }

  /** 필수 단계 수. */
  public int required() {
    return (int) stages.stream().filter(s -> !s.optional()).count();
  }
}
