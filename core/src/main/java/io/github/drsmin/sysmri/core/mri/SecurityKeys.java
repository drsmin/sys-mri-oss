package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.privacy.PrivacyConfig;
import io.github.drsmin.sysmri.core.privacy.PrivacyRule;
import io.github.drsmin.sysmri.core.security.SastRule;
import java.util.List;

/**
 * 기준 파일의 코드 보안({@code sast.*}, D-119)·개인정보({@code privacy.*}, D-120)·배치({@code batch.*},
 * D-121)·인프라({@code infra.*}, D-122)·코드 품질({@code quality.*}, D-123)·담당자({@code contrib.*}, D-127)
 * 키 검사.
 */
final class SecurityKeys {

  private static final RuleKeys SAST =
      new RuleKeys("sast", "코드 보안", List.of(), List.of(), SastRule.ids());
  private static final RuleKeys PRIVACY =
      new RuleKeys("privacy", "개인정보", PrivacyConfig.NUMBERS, List.of(), PrivacyRule.ids());

  private static final RuleKeys BATCH =
      new RuleKeys(
          "batch",
          "배치",
          io.github.drsmin.sysmri.core.batch.BatchConfig.NUMBERS,
          List.of(),
          io.github.drsmin.sysmri.core.batch.BatchRule.ids());

  private static final RuleKeys INFRA =
      new RuleKeys(
          "infra",
          "인프라",
          io.github.drsmin.sysmri.core.infra.InfraConfig.NUMBERS,
          List.of(),
          io.github.drsmin.sysmri.core.infra.InfraRule.ids());

  private static final RuleKeys QUALITY =
      new RuleKeys(
          "quality",
          "코드 품질",
          io.github.drsmin.sysmri.core.quality.QualityConfig.NUMBERS,
          List.of(),
          io.github.drsmin.sysmri.core.quality.QualityRule.ids());

  private static final RuleKeys CONTRIB =
      new RuleKeys(
          "contrib",
          "담당자·지식 분포",
          io.github.drsmin.sysmri.core.contrib.ContribConfig.NUMBERS,
          io.github.drsmin.sysmri.core.contrib.ContribConfig.WORDS,
          io.github.drsmin.sysmri.core.contrib.ContribRule.ids());

  private SecurityKeys() {}

  /** 종합 소견 문구 슬롯(분석 세트 sast·privacy·batch). */
  static void findingVars(java.util.Map<String, java.util.Set<String>> m) {
    m.put("sast", java.util.Set.of("count", "files", "high", "certainty", "rules"));
    m.put("privacy", java.util.Set.of("columns", "kinds", "count", "high", "entries", "rules"));
    m.put("batch", java.util.Set.of("jobs", "scheduled", "count", "high", "links", "rules"));
    m.put("infra", java.util.Set.of("containers", "pools", "count", "high", "rules"));
    m.put(
        "quality",
        java.util.Set.of("transactions", "tested", "untested", "count", "high", "rules"));
    m.put("contrib", java.util.Set.of("people", "active", "bus", "count", "high", "rules"));
  }

  /** 코드 보안 키. {@code sast.map.<도구 규칙 id>} 는 외부 도구 대응표(D-144) — 값은 sys-mri 규칙 id 또는 off. */
  private static void sast(String key, String value) {
    if (!key.startsWith("sast.map.")) {
      SAST.check(key, value);
    } else if (!value.trim().equals("off")) {
      SastRule.of(value.trim());
    }
  }

  /** 기본값에 없어도 받는 키(모델 단가·개인정보 컬럼 지정·외부 도구 대응표). */
  static boolean open(String key) {
    return key.startsWith("agent.price.")
        || key.startsWith("sast.map.")
        || key.startsWith("privacy." + PrivacyConfig.COLUMN);
  }

  /** 이 묶음의 키면 검사하고 true, 아니면 false. */
  static boolean check(String key, String value) {
    if (key.startsWith("sast.")) {
      sast(key, value);
      return true;
    }
    if (key.startsWith("batch.")) {
      if (io.github.drsmin.sysmri.core.batch.BatchConfig.checkKey(
              key.substring("batch.".length()), value)
          == null) {
        BATCH.check(key, value);
      }
      return true;
    }
    if (key.startsWith("infra.")) {
      if (io.github.drsmin.sysmri.core.infra.InfraConfig.checkKey(
              key.substring("infra.".length()), value)
          == null) {
        INFRA.check(key, value);
      }
      return true;
    }
    if (key.startsWith("contrib.")) {
      CONTRIB.check(key, value); // 담당자·지식 분포(D-127)
      return true;
    }
    if (key.startsWith("quality.")) {
      QUALITY.check(key, value); // 코드 품질(D-123)
      return true;
    }
    if (key.startsWith("size.")) {
      io.github.drsmin.sysmri.core.size.SizeConfig.checkKey(
          key.substring("size.".length()), value); // 규모(D-128)
      return true;
    }
    if (!key.startsWith("privacy.")) {
      return false;
    }
    if (PrivacyConfig.checkKey(key.substring("privacy.".length()), value) == null) {
      PRIVACY.check(key, value);
    }
    return true;
  }
}
