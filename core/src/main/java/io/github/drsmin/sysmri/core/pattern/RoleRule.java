package io.github.drsmin.sysmri.core.pattern;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 역할 판정 규칙 한 줄: 조건이 모두 맞으면(AND) 그 역할이다. 한 역할에 여러 줄이 있으면 어느 하나만 맞아도 된다(OR).
 *
 * @param role 역할 이름(예 {@code SERVICE}) — 커넥터면 이름만(중괄호 없이)
 * @param tier 근거 세기
 * @param conditions 모두 맞아야 하는 조건
 */
public record RoleRule(String role, Tier tier, List<Condition> conditions) {

  public RoleRule {
    conditions = List.copyOf(conditions);
  }

  boolean test(Function<String, String> lookup) {
    return conditions.stream().allMatch(c -> c.test(lookup));
  }

  /** 근거 글: {@code "strong: owner.attr.java.supertypes has$= Service"}. */
  public String basis() {
    return tier.key()
        + ": "
        + conditions.stream().map(Condition::toString).collect(Collectors.joining(" ; "));
  }
}
