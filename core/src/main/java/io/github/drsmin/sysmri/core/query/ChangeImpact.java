package io.github.drsmin.sysmri.core.query;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 변경 영향(FR-100~102, AC-14). 각 항목에 CRUD·신뢰도·경로 근거가 있다. 신뢰도 높은 순 → id 순.
 *
 * @param changes 입력 변경
 * @param unresolved 그래프에 없어 풀지 못한 변경(추적 불가 경고)
 * @param code 함께 고쳐야 할 코드(같은 전문 레이아웃을 박아 둔 메서드 등, DEPENDS_ON {@code change.together})
 * @param screens 영향 화면(ENTRYPOINT)
 * @param transactions 영향 거래(거래코드·MCI 인터페이스 ID). {@code id} 가 코드값, {@code name} 이 받는 메서드
 * @param tables 바뀌는 데이터(테이블과 그 거래가 하는 CRUD)
 */
public record ChangeImpact(
    List<Change> changes,
    List<String> unresolved,
    List<Item> code,
    List<Item> screens,
    List<Item> transactions,
    List<Item> tables) {

  public ChangeImpact {
    changes = List.copyOf(changes);
    unresolved = List.copyOf(unresolved);
    code = List.copyOf(code);
    screens = List.copyOf(screens);
    transactions = List.copyOf(transactions);
    tables = List.copyOf(tables);
  }

  /**
   * 영향 항목 하나.
   *
   * @param id 노드 id(거래는 코드값)
   * @param name 이름
   * @param location 위치(파일:줄)
   * @param crud 변경 지점을 거쳐 하는 CRUD(C·R·U·D 순). 모르면 빈 문자열
   * @param confidence 가장 믿을 만한 근거 경로의 신뢰도. {@link Confidence#LOW} = 후보
   * @param evidence 그 경로(이 항목 → … → 변경 지점, 테이블은 변경 지점 → … → 테이블)
   * @param crudBy CRUD 글자마다 그 글자를 만든 SQL(QUERY) id — C·R·U·D 순, 글자마다 id 순 {@value
   *     #CRUD_BY_MAX}개까지(D-086)
   */
  public record Item(
      String id,
      String name,
      String location,
      String crud,
      Confidence confidence,
      FlowPath evidence,
      Map<String, List<String>> crudBy) {

    /** 글자마다 싣는 SQL 수 상한. */
    public static final int CRUD_BY_MAX = 5;

    public Item {
      Map<String, List<String>> by = new LinkedHashMap<>();
      for (char ch : "CRUD".toCharArray()) {
        List<String> ids = crudBy.get(String.valueOf(ch));
        if (ids != null && !ids.isEmpty()) {
          List<String> sorted = ids.stream().distinct().sorted().limit(CRUD_BY_MAX).toList();
          by.put(String.valueOf(ch), sorted);
        }
      }
      crudBy = java.util.Collections.unmodifiableMap(by);
    }

    public boolean candidate() {
      return confidence == Confidence.LOW;
    }
  }

  /** 항목 수 합계. */
  public int size() {
    return code.size() + screens.size() + transactions.size() + tables.size();
  }
}
