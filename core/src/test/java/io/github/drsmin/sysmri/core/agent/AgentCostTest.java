package io.github.drsmin.sysmri.core.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import io.github.drsmin.sysmri.core.agent.AgentCost.AgentCostStat;
import io.github.drsmin.sysmri.core.agent.AgentCost.Saving;
import io.github.drsmin.sysmri.core.agent.AgentCost.Segment;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 비용·지연 추정(D-114). 트레이스는 {@link AgentTracesTest#langsmith()}: gpt-4o-mini 호출 6번, 입력 200·600…2,200,
 * 출력 20.
 */
class AgentCostTest {

  private static AgentCost cost(String criteria) {
    MriCriteria k = MriCriteria.parse("format = sysmri-mri-criteria/1\n" + criteria, "t");
    return AgentTuning.of(
            AgentTracesTest.graph(),
            k.agentTuning(),
            AgentTraces.of(AgentTracesTest.langsmith(), "runs.json"))
        .measured()
        .cost();
  }

  @Test
  void 트레이스_토큰에_단가를_곱해_실행당_비용을_낸다() {
    AgentCost c = cost("");
    assertThat(c.priceDate()).isNotEmpty();
    AgentCostStat a = c.agents().get(0);
    assertThat(a.runs()).isEqualTo(1);
    // 입력 7,200 × $0.15 + 출력 120 × $0.60 (1백만 토큰당)
    assertThat(a.total()).isCloseTo(0.001152, within(1e-9));
    assertThat(c.models().get(0).how()).isEqualTo("그대로");
    assertThat(c.unpriced()).isEmpty();
    // 실행 50초 중 모델 18초·도구 6초
    assertThat(a.share(a.llmMs())).isCloseTo(0.36, within(1e-9));
    assertThat(a.share(a.toolMs())).isCloseTo(0.12, within(1e-9));
    Segment top = c.segments().get(0);
    assertThat(top.kind()).isEqualTo("llm");
    assertThat(top.node()).isEqualTo("agent");
    assertThat(top.costShare()).isCloseTo(1.0, within(1e-9));
    assertThat(AgentCostMaps.summary(c)).contains("실행 1번", "1천 회당", "원");
  }

  @Test
  void 같은_대화_앞_호출_입력을_캐시로_읽으면_얼마나_주는지_어림한다() {
    AgentCost c = cost("");
    Saving s = c.savings().stream().filter(x -> x.kind().equals("cache")).findFirst().orElseThrow();
    // 1,024 토큰 이상인 앞부분만: 1,400 + 1,800 = 3,200 토큰 × ($0.15 - $0.075)
    assertThat(s.tokens()).isEqualTo(3200);
    assertThat(s.saved()).isCloseTo(0.00024, within(1e-9));
    // 최소 길이를 낮추면 더 많이 걸린다
    Saving low =
        cost("agent.cost.cache.min = 100\n").savings().stream()
            .filter(x -> x.kind().equals("cache"))
            .findFirst()
            .orElseThrow();
    assertThat(low.tokens()).isEqualTo(200 + 600 + 1000 + 1400 + 1800);
  }

  @Test
  void 출력이_짧은_구간은_단가표_대안_모델로_다시_매긴다() {
    AgentCost c = cost("");
    Saving s = c.savings().stream().filter(x -> x.kind().equals("model")).findFirst().orElseThrow();
    assertThat(s.to()).isEqualTo("gpt-5-nano");
    assertThat(s.tokens()).isEqualTo(20); // 평균 출력
    assertThat(s.after()).isCloseTo(0.000408, within(1e-9));
    // 가벼운 일 경계를 낮추면 후보가 아니다
    assertThat(cost("agent.limit.trace.light.out = 10\n").savings())
        .noneMatch(x -> x.kind().equals("model"));
  }

  @Test
  void 기준_파일_단가가_기본표보다_먼저고_원_환율과_월_실행_수를_쓴다() {
    AgentCost c =
        cost(
            "agent.price.gpt-4o-mini = 1, 2, 0.5, 1.25\nagent.cost.krw = 1000\nagent.cost.runs = 10000\n");
    assertThat(c.agents().get(0).total()).isCloseTo((7200 * 1.0 + 120 * 2.0) / 1e6, within(1e-12));
    assertThat(c.models().get(0).price().from()).isEqualTo("기준 파일");
    assertThat(c.savings()).noneMatch(x -> x.kind().equals("model")); // 대안을 안 적었다
    assertThat(AgentCostMaps.sheets(c).get(0).header()).contains("월 10,000회");
    assertThat(AgentCostMaps.money(0.00744, 1000)).isEqualTo("$0.0074 (7.44원)");
  }

  @Test
  void 단가표_이름_맞추기() {
    AgentPrices p = AgentPrices.of(MriCriteria.defaults().agentTuning());
    assertThat(p.match("gpt-5-mini-2025-08-07").key()).isEqualTo("gpt-5-mini");
    assertThat(p.match("openai/gpt-4o-mini").how()).isEqualTo("그대로");
    assertThat(p.match("us.anthropic.claude-sonnet-5-5").key()).isEqualTo("claude-sonnet-5-5");
    assertThat(p.match("claude-opus-5-5").key())
        .isEqualTo("claude-opus-5-5"); // claude-opus-5 가 아니다
    assertThat(p.match("nvidia/nemotron-3.5-super-vl:free").how()).isEqualTo("무료");
    assertThat(p.match("openai/gpt-5-mini:free").price().free()).isTrue();
    assertThat(p.match("my-inhouse-llm")).isNull();
  }

  @Test
  void 무료_모델은_가정_모델_값으로_매기고_못_찾은_모델은_따로_적는다() {
    String free =
        AgentTracesTest.langsmith()
            .replace("\"gpt-4o-mini\"", "\"nvidia/nemotron-3.5-super-vl:free\"");
    MriCriteria k =
        MriCriteria.parse("format = sysmri-mri-criteria/1\nagent.cost.assume = gpt-5.4\n", "t");
    AgentCost c =
        AgentTuning.of(AgentTracesTest.graph(), k.agentTuning(), AgentTraces.of(free, "r.json"))
            .measured()
            .cost();
    assertThat(c.models().get(0).how()).isEqualTo("가정(gpt-5.4)");
    assertThat(c.total()).isCloseTo((7200 * 2.5 + 120 * 15) / 1e6, within(1e-12));

    String unknown = AgentTracesTest.langsmith().replace("\"gpt-4o-mini\"", "\"bank-llm-7b\"");
    AgentCost u =
        AgentTuning.of(
                AgentTracesTest.graph(),
                MriCriteria.defaults().agentTuning(),
                AgentTraces.of(unknown, "r.json"))
            .measured()
            .cost();
    assertThat(u.unpriced()).containsExactly("bank-llm-7b");
    assertThat(u.total()).isZero();
    assertThat(AgentCostMaps.summary(u)).contains("단가 없는 모델 bank-llm-7b");
  }

  @Test
  void 틀린_단가_키는_기준_파일을_읽을_때_막는다() {
    assertThatThrownBy(
            () -> MriCriteria.parse("format = sysmri-mri-criteria/1\nagent.price.x = 1\n", "t"))
        .hasMessageContaining("agent.price.x");
    assertThatThrownBy(
            () -> MriCriteria.parse("format = sysmri-mri-criteria/1\nagent.price.x = a, 2\n", "t"))
        .hasMessageContaining("숫자");
    assertThatThrownBy(() -> cost("agent.cost.assume = no-such-model\n"))
        .hasMessageContaining("agent.cost.assume");
  }

  @Test
  void 트레이스가_없으면_비어_있고_JSON_은_안내만() {
    AgentTuning t =
        AgentTuning.of(
            AgentTracesTest.graph(), MriCriteria.defaults().agentTuning(), AgentTraces.none());
    assertThat(t.measured().cost().isEmpty()).isTrue();
    assertThat(AgentCostMaps.answer(t.measured().cost())).containsKey("note");
    Map<String, Object> a = AgentCostMaps.answer(cost(""));
    assertThat(a).containsKeys("summary", "perRunUsd", "tables");
  }
}
