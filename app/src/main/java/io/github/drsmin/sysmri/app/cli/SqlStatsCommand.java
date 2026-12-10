package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.core.tuning.SqlStats;
import io.github.drsmin.sysmri.core.tuning.SqlStatsConvert;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * {@code sysmri sql-stats}(D-103): 운영 성능 자료(Oracle AWR 텍스트·HTML, 실행 계획 출력, 성능 뷰 CSV —
 * V$SQL·pg_stat_statements· MySQL 다이제스트, MySQL 슬로우 로그)를 {@code sysmri-sql-stats/1} 표로 바꾼다. {@code
 * --sql-stats} 는 이 자료를 그대로도 받는다 — 이 명령은 바꾼 표를 남겨 사람이 문장 id 를 채우거나 행을 고르게 할 때 쓴다. {@code
 * --src}·{@code --db} 를 주면 원문으로 확정 맞춘 행의 {@code sql} 열(문장 id)을 채운다.
 */
final class SqlStatsCommand {

  private final PrintStream out;
  private final PrintStream err;
  private final PatternCommands.GraphLoader loader;

  SqlStatsCommand(PrintStream out, PrintStream err, PatternCommands.GraphLoader loader) {
    this.out = out;
    this.err = err;
    this.loader = loader;
  }

  int run(Args a) throws IOException {
    String in = a.get("in");
    if (in == null) {
      throw new CliException("--in <AWR·실행 계획·CSV·슬로우 로그 파일>[,…] 이 필요하다");
    }
    List<SqlStats.Row> rows = new ArrayList<>();
    List<String> kinds = new ArrayList<>();
    for (String f :
        Arrays.stream(in.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList()) {
      Path p = Path.of(f);
      if (!Files.isRegularFile(p)) {
        throw new CliException("파일이 없다: " + p);
      }
      String text = Files.readString(p, StandardCharsets.UTF_8);
      SqlStatsConvert.Result r;
      try {
        r = SqlStatsConvert.convert(text, p.getFileName().toString());
      } catch (IllegalArgumentException e) {
        throw new CliException(e.getMessage());
      }
      rows.addAll(r.rows());
      kinds.add(p.getFileName() + " " + r.kind() + " " + r.rows().size() + "행");
    }
    long keyed = rows.stream().filter(r -> r.sql() != null).count();
    if (a.get("src") != null || a.get("db") != null) {
      rows = SqlStatsConvert.fillKeys(rows, loader.load(a));
      long now = rows.stream().filter(r -> r.sql() != null).count();
      err.println("문장 id 채움: " + (now - keyed) + "행(원문이 같은 것만)");
      keyed = now;
    }
    String source = a.get("source", String.join(" + ", kinds));
    String body = SqlStatsConvert.write(rows, source);
    String file = a.get("out");
    if (file == null) {
      out.print(body);
      out.flush();
    } else {
      Files.writeString(Path.of(file), body, StandardCharsets.UTF_8);
      err.println("저장: " + file);
    }
    err.println(String.join(" · ", kinds) + " → " + rows.size() + "행(문장 id 있는 행 " + keyed + ")");
    return 0;
  }
}
