package io.github.drsmin.sysmri.core.text;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.batch.BatchRule;
import io.github.drsmin.sysmri.core.contrib.ContribRule;
import io.github.drsmin.sysmri.core.infra.InfraRule;
import io.github.drsmin.sysmri.core.privacy.PrivacyRule;
import io.github.drsmin.sysmri.core.quality.QualityRule;
import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.tuning.SqlRule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class EnglishTextsTest {

  private static final Pattern HANGUL = Pattern.compile("[\\uAC00-\\uD7A3]");

  /** 영역별 규칙 id — 규칙이 늘면 영어 판도 같이 늘어야 한다. */
  private static Map<String, List<String>> rules() {
    Map<String, List<String>> m = new LinkedHashMap<>();
    m.put("sast", ids(SastRule.values()));
    m.put("privacy", ids(PrivacyRule.values()));
    m.put("sql", ids(SqlRule.values()));
    m.put("batch", ids(BatchRule.values()));
    m.put("infra", ids(InfraRule.values()));
    m.put("quality", ids(QualityRule.values()));
    return m;
  }

  private static List<String> ids(Object[] rules) {
    List<String> out = new ArrayList<>();
    for (Object r : rules) {
      out.add(
          switch (r) {
            case SastRule x -> x.id();
            case PrivacyRule x -> x.id();
            case SqlRule x -> x.id();
            case BatchRule x -> x.id();
            case InfraRule x -> x.id();
            case QualityRule x -> x.id();
            default -> throw new IllegalArgumentException(String.valueOf(r));
          });
    }
    return out;
  }

  @Test
  void everyRuleHasEnglishTitleWhyAdvice() {
    rules()
        .forEach(
            (area, ids) -> {
              assertThat(EnglishTexts.get(area + ".certaintyNote")).as(area).isPresent();
              for (String id : ids) {
                for (String f : List.of("title", "why", "advice")) {
                  String key = area + "." + id + "." + f;
                  assertThat(EnglishTexts.get(key)).as(key).isPresent();
                  assertThat(EnglishTexts.get(key).orElseThrow())
                      .as(key)
                      .doesNotContainPattern(HANGUL);
                }
              }
            });
    for (PrivacyRule r : PrivacyRule.values()) {
      assertThat(EnglishTexts.get("privacy." + r.id() + ".law")).as(r.id()).isPresent();
    }
    // 에이전트 규칙(영어 결과서 D-148 뒤): 웹 화면은 없고 결과서 소견만 쓴다
    List<String> more = new ArrayList<>();
    for (AgentRule r : AgentRule.values()) {
      more.add("agent." + r.id());
    }
    for (ContribRule r : ContribRule.values()) {
      more.add("contrib." + r.id());
    }
    for (String id : more) {
      for (String f : List.of("title", "why", "advice")) {
        String key = id + "." + f;
        assertThat(EnglishTexts.get(key)).as(key).isPresent();
        assertThat(EnglishTexts.get(key).orElseThrow()).as(key).doesNotContainPattern(HANGUL);
      }
    }
  }

  @Test
  void localizesRuleFieldsAndNoteButKeepsValues() {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("rule", "sql.injection");
    row.put("title", "SQL 인젝션");
    row.put("level", "높음");
    row.put("certainty", "확정(문장)");
    row.put("evidence", "원문");
    Map<String, Object> answer = new LinkedHashMap<>();
    answer.put("findings", List.of(row));
    answer.put("certaintyNote", "한국어");
    Map<String, Object> en = EnglishTexts.localize("sast", answer);
    @SuppressWarnings("unchecked")
    Map<String, Object> out = ((List<Map<String, Object>>) en.get("findings")).get(0);
    assertThat(out).containsEntry("title", "SQL injection").containsEntry("level", "높음");
    assertThat(out).containsEntry("certainty", "확정(문장)").containsEntry("evidence", "원문");
    assertThat((String) en.get("certaintyNote")).startsWith("Confirmed");
    assertThat(row).containsEntry("title", "SQL 인젝션"); // 원본은 그대로
  }

  @Test
  void unknownRuleStaysKorean() {
    Map<String, Object> answer = Map.of("findings", List.of(Map.of("rule", "nope", "title", "모름")));
    assertThat(EnglishTexts.localize("sast", answer).toString()).contains("모름");
  }

  @Test
  void langParamWinsOverAcceptLanguage() {
    assertThat(EnglishTexts.wantsEnglish("en", "ko-KR")).isTrue();
    assertThat(EnglishTexts.wantsEnglish("ko", "en-US,en;q=0.9")).isFalse();
    assertThat(EnglishTexts.wantsEnglish(null, "en-US,en;q=0.9")).isTrue();
    assertThat(EnglishTexts.wantsEnglish(null, null)).isFalse();
    assertThat(EnglishTexts.wantsEnglish("", "ko")).isFalse();
  }
}
