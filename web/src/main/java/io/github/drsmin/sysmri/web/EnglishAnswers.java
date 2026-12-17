package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.mri.MriEnglish;
import io.github.drsmin.sysmri.core.text.EnglishTexts;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * 영어 화면용 소견 문구(D-147·D-151). {@code ?lang=en}(없으면 Accept-Language)일 때 점검 영역 {@code /api/<영역>} 답의 규칙
 * 문구를 {@link EnglishTexts} 로, 모든 /api 답의 보이기만 하는 칸({@link #DISPLAY}: 메모·근거·한계 …)을 결과서와 같은 사전({@link
 * MriEnglish#exported})으로 바꾼다. 거르고 견주는 값(중요도·확인 수준·id·이름·경로)은 그대로 — 화면이 그 값으로 거른다. 사전에 없는 원문
 * 값(이름·소스 조각)도 그대로. 웹 화면은 고른 말을 늘 {@code lang} 으로 보낸다. MCP(/mcp)는 한국어 그대로.
 */
@ControllerAdvice
class EnglishAnswers implements ResponseBodyAdvice<Object> {

  /** /api 경로 끝 → 영어 문구 영역. */
  private static final Map<String, String> AREAS =
      Map.of(
          "/api/sast", "sast",
          "/api/privacy", "privacy",
          "/api/sql-tuning", "sql",
          "/api/batch", "batch",
          "/api/infra", "infra",
          "/api/quality", "quality",
          "/api/contrib", "contrib");

  /** 보이기만 하는 칸 — 거르거나 견주는 데 쓰지 않는다. */
  static final Set<String> DISPLAY =
      Set.of(
          "note",
          "limits",
          "aiNote",
          "where",
          "kindLabel",
          "basis",
          "category",
          "state",
          "stored",
          "masked",
          "reason",
          "message",
          "scenario",
          "scenarios",
          "factors",
          "actions",
          "warnings",
          "label",
          "summary",
          "detail",
          "why",
          "advice",
          "certaintyNote",
          "caveat",
          "hint",
          "error",
          "method",
          "costNote",
          "deviations",
          "patternName",
          "formula",
          "log");

  /** 점검 영역 답은 근거(evidence)도 — 거기서는 노드 id 가 아니라 원문 줄·만든 문장이다. */
  private static final Set<String> AREA_DISPLAY = union(DISPLAY, "evidence");

  /** 답마다 더 보이기만 하는 칸(다른 답에서는 거르는 값이라 전역에 두지 않는다). */
  private static final Map<String, Set<String>> MORE =
      Map.of(
          "/api/patterns", union(DISPLAY, "name", "group"),
          "/api/stack", union(DISPLAY, "name"),
          "/api/impact-report", union(DISPLAY, "kind"));

  private static Set<String> union(Set<String> a, String... more) {
    Set<String> s = new java.util.HashSet<>(a);
    s.addAll(List.of(more));
    return Set.copyOf(s);
  }

  private static final Pattern HANGUL = Pattern.compile("[\\uac00-\\ud7a3]");

  @Override
  public boolean supports(
      MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
    return true; // 몸통이 맵일 때만 바꾼다(ResponseEntity·오류 처리기 답 포함)
  }

  @Override
  @SuppressWarnings("unchecked")
  public Object beforeBodyWrite(
      Object body,
      MethodParameter returnType,
      MediaType contentType,
      Class<? extends HttpMessageConverter<?>> converterType,
      ServerHttpRequest request,
      ServerHttpResponse response) {
    if (!(body instanceof Map<?, ?>) || !(request instanceof ServletServerHttpRequest r)) {
      return body;
    }
    String path = r.getServletRequest().getRequestURI();
    if (!path.contains("/api/")
        || !EnglishTexts.wantsEnglish(
            r.getServletRequest().getParameter("lang"),
            r.getServletRequest().getHeader("Accept-Language"))) {
      return body;
    }
    Map<String, Object> answer = (Map<String, Object>) body;
    Set<String> keys = DISPLAY;
    for (Map.Entry<String, Set<String>> e : MORE.entrySet()) {
      if (path.endsWith(e.getKey())) {
        keys = e.getValue();
      }
    }
    for (Map.Entry<String, String> e : AREAS.entrySet()) {
      if (path.endsWith(e.getKey())) {
        answer = EnglishTexts.localize(e.getValue(), answer);
        keys = AREA_DISPLAY;
      }
    }
    return display(answer, keys);
  }

  /** 필터가 직접 쓰는 오류 문장: 영어 화면이면 사전으로 바꾼다(사전에 없으면 한국어 그대로). */
  static String say(jakarta.servlet.http.HttpServletRequest req, String ko) {
    return EnglishTexts.wantsEnglish(req.getParameter("lang"), req.getHeader("Accept-Language"))
        ? MriEnglish.exported(ko)
        : ko;
  }

  /** 보이기만 하는 칸의 한국어를 사전으로 바꾼 사본(원본은 캐시된 답일 수 있어 건드리지 않는다). */
  static Map<String, Object> display(Map<?, ?> in, Set<String> keys) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (Map.Entry<?, ?> e : in.entrySet()) {
      String k = String.valueOf(e.getKey());
      // 한국어 열쇠 줄(표 모양 답의 한 줄)은 칸 값이 보이기만 하는 글이다
      boolean shown = keys.contains(k) || HANGUL.matcher(k).find();
      out.put(k, shown ? text(e.getValue(), keys) : nested(e.getValue(), keys));
    }
    return out;
  }

  private static Object nested(Object v, Set<String> keys) {
    if (v instanceof Map<?, ?> m) {
      return display(m, keys);
    }
    if (v instanceof List<?> l) {
      List<Object> out = new ArrayList<>(l.size());
      l.forEach(x -> out.add(nested(x, keys)));
      return out;
    }
    return v;
  }

  private static Object text(Object v, Set<String> keys) {
    if (v instanceof String s) {
      return HANGUL.matcher(s).find() ? MriEnglish.exported(s) : s;
    }
    if (v instanceof List<?> l) {
      List<Object> out = new ArrayList<>(l.size());
      l.forEach(x -> out.add(text(x, keys)));
      return out;
    }
    if (v instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      m.forEach((k, x) -> out.put(String.valueOf(k), text(x, keys)));
      return out;
    }
    return v;
  }
}
