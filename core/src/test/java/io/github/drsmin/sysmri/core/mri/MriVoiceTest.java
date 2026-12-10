package io.github.drsmin.sysmri.core.mri;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 결과서 말투(D-110): 중립 바탕, 기준 파일이 이김, 말투 파일 형식. */
class MriVoiceTest {

  @Test
  void 프로필이_없으면_중립_바탕() {
    MriVoice v = MriVoice.none();
    assertThat(v.profiles()).isEmpty();
    assertThat(v.term("screen")).isEqualTo("진입점");
    assertThat(v.stage("CH_CONTROLLER")).isEqualTo("컨트롤러");
    assertThat(v.shows("P05", 0)).isTrue(); // 아무 프로필도 패턴을 말하지 않으면 전부
    assertThat(v.glossary()).extracting(r -> r.get(0)).doesNotContain("거래코드", "MCI");
    MriCriteria k = MriCriteria.defaults().voiced(v);
    assertThat(k.text("overview.method")).doesNotContain("JSP").doesNotContain("MCI");
    assertThat(k.hash()).isEqualTo(MriCriteria.defaults().hash());
    assertThat(k.changes()).isEmpty();
  }

  @Test
  void 기준_파일로_바꾼_문장은_말투가_덮지_않는다() {
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\ntext.structure.intro = 은행 문장\n", "bank.criteria");
    MriCriteria v = k.voiced(MriVoice.none());
    assertThat(v.text("structure.intro")).isEqualTo("은행 문장");
    assertThat(v.text("flows.intro", java.util.Map.of("transactions", "1"))).startsWith("진입점마다");
  }

  @Test
  void 말투_파일_형식() {
    List<MriVoice.Section> s =
        MriVoice.parse(
            "format = sysmri-report-voice/1\n[go]\nwhen = language:go\nlabel = Go\npatterns = GO*\nterm.screen = 핸들러\n",
            "t");
    assertThat(s).hasSize(1);
    assertThat(s.get(0).when()).containsExactly("language:go");
    assertThat(s.get(0).patterns()).containsExactly("GO*");
    assertThatThrownBy(() -> MriVoice.parse("[x]\nwhen = a\n", "t")).hasMessageContaining("format");
    assertThatThrownBy(() -> MriCriteria.checkVoiced("grade.low", "10"))
        .hasMessageContaining("말투로 바꿀 수 없는 키");
  }
}
