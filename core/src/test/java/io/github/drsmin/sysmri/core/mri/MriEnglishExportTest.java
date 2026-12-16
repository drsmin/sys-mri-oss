package io.github.drsmin.sysmri.core.mri;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.batch.BatchMaps;
import io.github.drsmin.sysmri.core.contrib.ContribMaps;
import io.github.drsmin.sysmri.core.infra.InfraMaps;
import io.github.drsmin.sysmri.core.privacy.PrivacyMaps;
import io.github.drsmin.sysmri.core.quality.QualityMaps;
import io.github.drsmin.sysmri.core.security.SastMaps;
import io.github.drsmin.sysmri.core.size.SizeMaps;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 내보내기 표 메모의 영어 사본(D-150): 확인 수준·범위 메모는 건수와 이어 붙어도 통째로, 괄호 속 개인정보 종류도. */
class MriEnglishExportTest {

  @Test
  void 확인_수준과_범위_메모는_이어_붙어도_영어() {
    List<String> notes =
        List.of(
            SastMaps.CERTAINTY_NOTE,
            SastMaps.LIMITS,
            PrivacyMaps.CERTAINTY_NOTE,
            PrivacyMaps.LIMITS,
            BatchMaps.CERTAINTY_NOTE,
            BatchMaps.LIMITS,
            InfraMaps.CERTAINTY_NOTE,
            InfraMaps.LIMITS,
            QualityMaps.CERTAINTY_NOTE,
            QualityMaps.LIMITS,
            SizeMaps.CERTAINTY_NOTE,
            SizeMaps.LIMITS,
            ContribMaps.CERTAINTY_NOTE,
            ContribMaps.LIMITS,
            ContribMaps.REVIEW_LIMITS);
    for (String n : notes) {
      assertThat(Tr.hangul(MriEnglish.exported(n))).as(n).isFalse();
    }
    assertThat(MriEnglish.exported("소견 17건 · " + BatchMaps.CERTAINTY_NOTE))
        .startsWith("17 findings · Confirmed (measured)")
        .doesNotContainPattern("[가-힣]");
  }

  @Test
  void 괄호_속_개인정보_종류와_건수_머리() {
    assertThat(MriEnglish.exported("TB_ACCOUNT.ACCT_NO ← ?  [계좌번호]"))
        .isEqualTo("TB_ACCOUNT.ACCT_NO ← ?  [Account number]");
    assertThat(MriEnglish.exported("A.ACCT_NO = ?  [TB_ACCOUNT.ACCT_NO 계좌번호]"))
        .isEqualTo("A.ACCT_NO = ?  [TB_ACCOUNT.ACCT_NO Account number]");
    assertThat(MriEnglish.exported("점검 파일 77개 · 소견 7건")).isEqualTo("77 files checked · 7 findings");
    // 사전에 없는 원문 값은 그대로
    assertThat(MriEnglish.exported("[지점 안내]")).isEqualTo("[지점 안내]");
  }
}
