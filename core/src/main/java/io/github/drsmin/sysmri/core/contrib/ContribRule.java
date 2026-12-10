package io.github.drsmin.sysmri.core.contrib;

import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.Arrays;
import java.util.List;

/**
 * 담당자·지식 분포 규칙(D-127). 소견을 낼지·확인 수준은 코드가, 중요도·끄기는 결과서 기준 파일({@code
 * contrib.<id>.level[.<갈래>]}·{@code .off})이 정한다. 사람을 매기는 규칙은 없다 — 모두 "이 코드를 아는 사람이 몇인가" 를 본다.
 */
public enum ContribRule {
  KNOWLEDGE_SYSTEM(
      "knowledge.system",
      "시스템 전체를 한두 사람이 안다",
      Certainty.INFERRED,
      "지금 코드 줄의 절반 넘게를 한(두) 사람이 마지막으로 썼다(버스 팩터 = 줄 절반을 덮는 최소 인원). 그 사람이 자리를 비우면 장애 분석·변경 영향 판단이 멈춘다.",
      "주 담당자와 함께 짝 검토·짝 작업으로 두 번째 담당자를 세우고, 거래 흐름·테이블 쓰기는 결과서·그래프(sysmri)로 문서화해 사람 머리 밖에 둔다."),
  KNOWLEDGE_SINGLE(
      "knowledge.single",
      "한 사람만 아는 업무",
      Certainty.INFERRED,
      "업무 묶음·모듈의 지금 줄 대부분(contrib.single.share 이상)을 한 사람이 썼다. 그 업무의 변경·장애는 그 사람에게 몰린다.",
      "그 묶음의 다음 변경은 다른 사람이 맡고 주 담당자가 검토한다. 테이블을 쓰는 거래부터 회귀 테스트(sysmri asis-tests)로 동작을 고정해 둔다."),
  KNOWLEDGE_GONE(
      "knowledge.gone",
      "아는 사람이 떠난 코드",
      Certainty.INFERRED,
      "업무 묶음·모듈의 지금 줄 중 최근(contrib.active.days)에 커밋한 사람이 쓴 줄이 기준(contrib.gone.share)보다 적다. 쓴 사람이 떠났거나 손을 놓아, 고칠 때 의도를 물어볼 사람이 없다.",
      "변경 전에 그 묶음을 맡을 사람을 정하고, 결과서의 거래 흐름·CRUD 로 구조를 먼저 익힌 뒤 특성 테스트로 지금 동작을 고정한다. 떠난 담당자에게 연락이 닿으면 인수인계 문서를 받는다."),
  CHURN_HOTSPOT(
      "churn.hotspot",
      "자주 바뀌는 복잡한 파일",
      Certainty.MEASURED,
      "최근(contrib.churn.days) 커밋이 많은 파일(상위 contrib.churn.top·contrib.churn.min 번 이상)에 복잡한 메서드(순환 복잡도 contrib.complexity 이상)가 있다. 자주 고치는데 고치기 어려운 곳이라 결함이 가장 많이 나는 자리다.",
      "이 파일부터 회귀 테스트로 동작을 고정하고 복잡한 메서드를 나눈다. 변경이 몰리는 까닭(설정·코드표를 코드에 박음 등)을 찾아 밖으로 뺀다."),
  CHURN_SCATTERED(
      "churn.scattered",
      "주인 없이 여럿이 고치는 파일",
      Certainty.MEASURED,
      "최근 여러 사람(contrib.scatter.authors 이상)이 고쳤는데 가장 많이 쓴 사람의 줄도 contrib.scatter.share 에 못 미친다. 책임자가 흐려 서로의 변경이 충돌하고 설계가 흩어진다.",
      "파일(또는 그 업무)의 담당자를 정해 검토를 맡기고, 여럿이 함께 고치는 까닭이 거대 클래스면 업무 단위로 나눈다."),
  HISTORY_SHORT(
      "history.short",
      "이력이 짧아 판단이 약하다",
      Certainty.MEASURED,
      "얕은 복제(shallow clone)이거나, 지금 줄의 상당 부분(contrib.short.share 이상)이 대량 이관·포맷 커밋에서 왔다(예: SVN·CVS 에서 옮기며 한 번에 올림). 그 앞의 실제 작성자는 이력에 없다.",
      "전체 이력으로 다시 모은다(git fetch --unshallow, 이관 전 저장소의 이력 이관: git svn·svn2git). 그럴 수 없으면 담당자 표를 사람이 보완한다(--authors).");

  private final String id;
  private final String title;
  private final Certainty certainty;
  private final String why;
  private final String advice;

  ContribRule(String id, String title, Certainty certainty, String why, String advice) {
    this.id = id;
    this.title = title;
    this.certainty = certainty;
    this.why = why;
    this.advice = advice;
  }

  public String id() {
    return id;
  }

  public String title() {
    return title;
  }

  public Certainty certainty() {
    return certainty;
  }

  public String why() {
    return why;
  }

  public String advice() {
    return advice;
  }

  public static ContribRule of(String id) {
    for (ContribRule r : values()) {
      if (r.id.equals(id)) {
        return r;
      }
    }
    throw new IllegalArgumentException(
        "모르는 담당자·지식 분포 규칙: " + id + " (있는 것: " + String.join(", ", ids()) + ")");
  }

  public static List<String> ids() {
    return Arrays.stream(values()).map(ContribRule::id).toList();
  }
}
