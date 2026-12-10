package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.agent.ChatModel;
import io.github.drsmin.sysmri.agent.ChatModelProvider;
import io.github.drsmin.sysmri.agent.sqlfix.SqlEquivalence;
import io.github.drsmin.sysmri.agent.sqlfix.SqlRewriter;
import io.github.drsmin.sysmri.agent.sqlfix.SqlSuggestion;
import io.github.drsmin.sysmri.agent.sqlfix.SqlSuggestionMaps;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.tuning.SqlSchema;
import io.github.drsmin.sysmri.core.tuning.SqlTuning;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code sql-tuning --llm <id>}(D-104): 소견 붙은 SQL 을 LLM 에게 고쳐 쓰게 하고, 시험 DB({@code --verify-db}, 없으면
 * {@code --ddl} 파일)에서 원래 SQL 과 결과를 견준다. 옵션: {@code --llm-model}·{@code --llm-limit 10}·{@code
 * --llm-attempts 2}·{@code --llm-record <폴더>}·{@code --verify-rows 20}·{@code --verify-runs
 * 4}·{@code --no-verify}.
 */
final class SqlTuningLlm {

  /** 이 기능이 더하는 값 옵션. */
  static final List<String> OPTIONS =
      List.of("llm-limit", "llm-attempts", "llm-record", "verify-db", "verify-rows", "verify-runs");

  private SqlTuningLlm() {}

  /** 제안·모델 이름·시험 DB 요약. */
  record Result(List<SqlSuggestion> suggestions, String model, String setup) {}

  /** CLI 가 아는 옵션에 이 기능의 옵션을 더한 것. */
  static Set<String> with(Set<String> options) {
    Set<String> all = new HashSet<>(options);
    all.addAll(OPTIONS);
    return Set.copyOf(all);
  }

  /** 표준 오류 요약 줄 꼬리. 없으면 빈 문자열. */
  static String summary(Result r) {
    return r == null
        ? ""
        : " · LLM 개선 SQL "
            + r.suggestions().size()
            + "건 "
            + SqlSuggestionMaps.byCheck(r.suggestions())
            + " — "
            + SqlSuggestion.LABEL;
  }

  /** {@code --llm} 이 없으면 null — 예전 출력 그대로. */
  static Result run(Args a, CodeGraph g, SqlTuning t, PrintStream err) {
    if (a.get("llm") == null) {
      for (String k :
          List.of("llm-model", "llm-limit", "llm-attempts", "llm-record", "verify-db")) {
        if (a.get(k) != null) {
          throw new CliException("--" + k + " 는 --llm 과 함께 쓴다");
        }
      }
      return null;
    }
    ChatModel model = model(a);
    List<Path> scripts =
        a.flag("no-verify") ? List.of() : scripts(a.get("verify-db", a.get("ddl")));
    String record = a.get("llm-record");
    try (SqlEquivalence verifier =
        scripts.isEmpty()
            ? null
            : new SqlEquivalence(
                scripts, a.intValue("verify-rows", 20), a.intValue("verify-runs", 4))) {
      List<SqlSuggestion> ss =
          new SqlRewriter(model, verifier, record == null ? null : Path.of(record))
              .suggest(
                  t,
                  g,
                  // 프롬프트에 싣는 테이블 정의: --ddl, 없으면 시험 DB 스크립트에서
                  a.get("ddl") != null || scripts.isEmpty()
                      ? SqlTuningCommand.schema(a)
                      : SqlSchema.load(scripts),
                  a.intValue("llm-limit", 10),
                  a.intValue("llm-attempts", 2),
                  err::println);
      return new Result(ss, model.name(), verifier == null ? "" : verifier.setupNote());
    }
  }

  private static ChatModel model(Args a) {
    Map<String, String> settings = new LinkedHashMap<>();
    for (String k : List.of("model", "effort", "max-tokens", "fallbacks")) {
      if (a.get("llm-" + k) != null) {
        settings.put(k, a.get("llm-" + k));
      }
    }
    try {
      return ChatModelProvider.open(a.get("llm"), settings);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage());
    }
  }

  /** 시험 DB 스크립트: 파일, 또는 폴더 안 {@code *.sql}(이름 순). 없으면 빈 목록. */
  private static List<Path> scripts(String csv) {
    List<Path> out = new ArrayList<>();
    if (csv == null) {
      return out;
    }
    for (Path p : SqlTuningCommand.paths(csv)) {
      if (Files.isDirectory(p)) {
        try (var s = Files.walk(p)) {
          s.filter(f -> f.toString().toLowerCase(Locale.ROOT).endsWith(".sql"))
              .sorted()
              .forEach(out::add);
        } catch (IOException e) {
          throw new CliException("시험 DB 스크립트 폴더를 못 읽었다: " + p);
        }
      } else if (Files.isRegularFile(p)) {
        out.add(p);
      } else {
        throw new CliException("시험 DB 스크립트가 없다: " + p);
      }
    }
    return out;
  }
}
