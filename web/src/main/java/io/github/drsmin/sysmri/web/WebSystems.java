package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import java.util.List;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * 요청이 고른 시스템(D-091). {@link SystemFilter} 가 {@code ?system=} 을 보고 요청 속성에 적어 두면 컨트롤러는 {@link
 * #current()} 로 그 시스템 문맥을 받는다. 시스템을 말하지 않은 요청은 그 사람이 볼 수 있는 첫 시스템(보통 기본 시스템).
 */
final class WebSystems {

  /** 시스템을 고르는 쿼리 인자. */
  static final String PARAM = "system";

  /** 요청 속성: 고른 시스템 id. */
  static final String ATTR = "sysmri.system";

  private final SnapshotSystems systems;

  WebSystems(SnapshotSystems systems) {
    this.systems = systems;
  }

  SnapshotSystems all() {
    return systems;
  }

  /** 이 요청의 시스템 문맥. 요청 밖(시동 등)이면 기본 시스템. */
  SnapshotContext current() {
    RequestAttributes ra = RequestContextHolder.getRequestAttributes();
    Object id = ra == null ? null : ra.getAttribute(ATTR, RequestAttributes.SCOPE_REQUEST);
    return systems.get(id instanceof String s ? s : systems.defaultId());
  }

  /** 그 사람이 볼 수 있는 시스템(넣은 순서). 로그인 없으면 모두. */
  List<String> visible(AuthState.Principal p) {
    List<String> all = new java.util.ArrayList<>(systems.ids());
    all.addAll(systems.snapshotIds());
    return all.stream().filter(id -> p == null || p.sees(id)).toList();
  }

  /** 이 요청이 고른 시스템 id(브랜치 분석 스냅샷이면 {@code <시스템>@<스냅샷>}). */
  String currentId() {
    RequestAttributes ra = RequestContextHolder.getRequestAttributes();
    Object id = ra == null ? null : ra.getAttribute(ATTR, RequestAttributes.SCOPE_REQUEST);
    return id instanceof String s ? s : systems.defaultId();
  }

  /** 시스템을 말하지 않았을 때 받을 시스템. 볼 것이 없으면 null. */
  String defaultFor(AuthState.Principal p) {
    if (systems.defaultId() == null) {
      return null;
    }
    if (p == null || p.sees(systems.defaultId())) {
      return systems.defaultId();
    }
    List<String> v = visible(p);
    return v.isEmpty() ? null : v.get(0);
  }
}
