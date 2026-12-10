package io.github.drsmin.sysmri.core.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PatternReviewTest {

  @TempDir Path dir;

  private final PatternRules base = PatternRules.parse(MiniBank.RULES, "mini.rules");

  private PatternRules reload(Path file) throws IOException {
    return base.overlay(PatternRules.parse(Files.readString(file, StandardCharsets.UTF_8), "r"));
  }

  @Test
  void 변형을_승인하면_다음_분류부터_대기열에서_빠진다() throws IOException {
    Path file = dir.resolve("bank-review.rules");
    PatternReview review =
        new PatternReview(new PatternClassifier(MiniBank.query(), base), new RulesWriter(file));
    assertThat(review.approveVariant("jsp:b", null, PatternReview.now("홍길동", "단순 조회")))
        .containsExactly("STD: SCREEN > CONTROLLER > {TX} > DAO > QUERY > TABLE");
    String text = Files.readString(file, StandardCharsets.UTF_8);
    assertThat(text).contains("bundle = bank-review", "version = 1", "[variant STD]", "by = 홍길동");

    Transaction t = new PatternClassifier(MiniBank.query(), reload(file)).classify("jsp:b");
    assertThat(t.level()).isEqualTo(Transaction.Level.VARIANT);
    assertThat(t.needsReview(80)).isFalse();
    assertThat(t.flows().get(0).match().deviations())
        .extracting(Deviation::label)
        .containsExactly("SERVICE 누락");
  }

  @Test
  void 예외_표시와_새_패턴_등록은_기록과_함께_쌓이고_버전이_오른다() throws IOException {
    Path file = dir.resolve("r.rules");
    PatternReview review =
        new PatternReview(new PatternClassifier(MiniBank.query(), base), new RulesWriter(file));
    review.except("jsp:c", PatternReview.now("kim", "공지 화면이라 의도된 직접 조회 #1"));
    review.register(
        "DIRECT", "JSP 직접 SQL", "비정형", "SCREEN > QUERY > TABLE", PatternReview.now("kim", "등록"));
    String text = Files.readString(file, StandardCharsets.UTF_8);
    assertThat(text).contains("version = 2", "[exception jsp:c]", "[pattern DIRECT]");

    PatternRules r = reload(file);
    assertThat(r.exemption("jsp:c").provenance().why()).isEqualTo("공지 화면이라 의도된 직접 조회 ＃1");
    Classification c = new PatternClassifier(MiniBank.query(), r).classifyAll();
    assertThat(c.find("jsp:c").orElseThrow().patternId()).isEqualTo("DIRECT");
    assertThat(c.reviewQueue(80)).extracting(Transaction::entry).containsExactly("jsp:b");
  }

  @Test
  void 사유가_없거나_어긋남이_없으면_거절한다() {
    PatternReview review =
        new PatternReview(
            new PatternClassifier(MiniBank.query(), base), new RulesWriter(dir.resolve("x.rules")));
    assertThatThrownBy(() -> PatternReview.now("kim", " ")).hasMessageContaining("사유");
    assertThatThrownBy(() -> review.approveVariant("jsp:a", null, PatternReview.now("k", "w")))
        .hasMessageContaining("어긋난 흐름이 없다");
    assertThatThrownBy(() -> review.approveVariant("jsp:b", "NOPE", PatternReview.now("k", "w")))
        .hasMessageContaining("없는 패턴");
    assertThat(Files.exists(dir.resolve("x.rules"))).isFalse();
  }
}
