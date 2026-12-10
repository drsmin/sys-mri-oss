package io.github.drsmin.sysmri.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 고를 수 있는 시스템 목록(D-091) — MCP list_systems 와 같은 항목, 로그인했으면 그 사람이 볼 수 있는 것만. */
@RestController
@RequestMapping("/api")
class SystemController {

  private final WebSystems systems;

  SystemController(WebSystems systems) {
    this.systems = systems;
  }

  @GetMapping("/systems")
  Map<String, Object> list(
      HttpServletRequest req,
      @org.springframework.web.bind.annotation.RequestParam(required = false) String system) {
    AuthState.Principal p =
        req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal x ? x : null;
    if (system != null && system.indexOf('@') > 0 && (p == null || p.sees(system))) {
      // 저장해 둔 브랜치 스냅샷(D-130)을 주소로 다시 열 때: 있으면 목록에 올린다
      systems.all().has(system.strip());
    }
    String def = systems.defaultFor(p);
    List<Object> l = new ArrayList<>();
    for (String id : systems.visible(p)) {
      Map<String, Object> d = systems.all().describe(id);
      d.put("default", id.equals(def));
      l.add(d);
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("default", def);
    m.put("systems", l);
    return m;
  }
}
