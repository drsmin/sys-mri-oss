package io.github.drsmin.sysmri.core.contrib;

/**
 * 담당자·지식 분포(D-127)에 쓸 바깥 입력: 형상 이력({@code --git}·{@code --git-history}), 별칭 표({@code --authors}),
 * 익명({@code --anonymize}, 기준 키 {@code contrib.anonymize} 보다 먼저), 사람별 기여 요약 기간({@code --period},
 * D-138).
 */
public record ContribInput(
    GitHistory history, ContribAuthors authors, boolean anonymize, ContribPeriod period) {

  public ContribInput {
    history = history == null ? GitHistory.none() : history;
    authors = authors == null ? ContribAuthors.none() : authors;
    period = period == null ? ContribPeriod.ALL : period;
  }

  public ContribInput(GitHistory history, ContribAuthors authors, boolean anonymize) {
    this(history, authors, anonymize, ContribPeriod.ALL);
  }

  public static ContribInput none() {
    return new ContribInput(GitHistory.none(), ContribAuthors.none(), false);
  }

  /** null 이면 빈 입력. */
  public static ContribInput orNone(ContribInput c) {
    return c == null ? none() : c;
  }

  public boolean empty() {
    return history.empty();
  }

  /** 기준에 익명 덮어쓰기를 얹는다. */
  public ContribConfig config(ContribConfig base) {
    return anonymize ? base.with("anonymize", "true") : base;
  }

  /** 기간만 바꾼 사본(웹·MCP 요청마다, 이력은 그대로). */
  public ContribInput withPeriod(ContribPeriod p) {
    return new ContribInput(history, authors, anonymize, p);
  }

  /** 별칭 표를 더 얹은 사본(웹에서 그 자리에서 합쳐 보기). 같은 별칭이면 더한 쪽이 이긴다. */
  public ContribInput withAliases(ContribAuthors more) {
    return more == null || !more.hasAliases()
        ? this
        : new ContribInput(history, authors.plus(more), anonymize, period);
  }
}
