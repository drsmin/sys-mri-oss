package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.pattern.Transaction;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 업무 묶음(D-100)을 결과서 밖에서 쓰는 창(D-152 에이전트 지침 파일). 묶는 규칙은 {@link MriGroups} 그대로 — 결과서와 지침 파일의 묶음 이름이
 * 같다.
 */
public final class MriGroupView {

  /**
   * 업무 묶음 하나.
   *
   * @param name 묶음 이름(대응표가 있으면 업무명)
   * @param folder 대표 폴더
   * @param transactions 묶음의 거래(분류 순서)
   */
  public record Group(String name, String folder, List<Transaction> transactions) {
    public Group {
      transactions = List.copyOf(transactions);
    }
  }

  private MriGroupView() {}

  /** 거래 수가 많은 묶음부터(같으면 이름 순). 위치 없는 거래는 "(위치 없음)" 묶음. */
  public static List<Group> of(MriInput in) {
    MriGroups g = MriGroups.of(in);
    Map<String, List<Transaction>> by = new TreeMap<>();
    for (Transaction t : in.patterns().transactions()) {
      by.computeIfAbsent(g.of(t.location()), k -> new ArrayList<>()).add(t);
    }
    List<Group> out = new ArrayList<>();
    by.forEach((name, ts) -> out.add(new Group(name, g.where(name), ts)));
    out.sort(
        Comparator.comparingInt((Group x) -> -x.transactions().size()).thenComparing(Group::name));
    return out;
  }

  /** 위치({@code 파일:줄})에서 파일. */
  public static String fileOf(String location) {
    return MriChapters.fileOf(location);
  }
}
