package io.github.drsmin.sysmri.agent;

import java.beans.IntrospectionException;
import java.beans.Introspector;
import java.beans.PropertyDescriptor;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 원본·새 코드의 거래 결과를 비교할 수 있는 한 모양으로 바꾼다(D-026): 객체 → 키 정렬 맵(JavaBean getter·record 구성 요소·Map), 컬렉션·배열
 * → 리스트, 숫자 → 끝 0 을 뗀 {@link BigDecimal}, 날짜 → 문자열. 값이 null 인 키는 뺀다 — "null 필드"와 "없는 필드"를 같게
 * 본다(JSON 직렬화가 null 을 빼는 관행). 객체는 다른 클래스로더에서 왔을 수 있어 리플렉션만 쓴다.
 */
public final class Canonical {

  private static final int MAX_DEPTH = 16;
  private static final Object NOT_SCALAR = new Object();

  private Canonical() {}

  public static Object of(Object value) {
    return of(value, 0, null);
  }

  /**
   * 거래가 도는 동안({@code since}~{@code to}) 찍힌 시각(SYSDATE·{@code now()})은 값 대신 {@link DbState#NOW} 로
   * 본다(D-030) — 원본과 새 코드는 다른 순간에 돌기 때문이다. 문자열 속 시각은 형식을 남겨 가린다({@link TimeText}, D-032). 그 밖의
   * 시각(시드에 든 값)은 그대로 비교한다. 모은 프로젝트의 공통 테스트 지원 패키지(D-064)에서도 쓰도록 public.
   *
   * <p>이 파일은 AS-IS(Java 8) 프로젝트에 넣는 회귀 테스트에도 그대로 실린다(D-098) — Java 8 문법만 쓴다.
   */
  public static Object of(Object value, Instant since, Instant to) {
    return of(value, 0, new Window(since, to));
  }

  private static final class Window {
    private final Instant since;
    private final Instant to;

    Window(Instant since, Instant to) {
      this.since = since;
      this.to = to;
    }

    boolean holds(Instant at) {
      return !at.isBefore(since) && !at.isAfter(to);
    }
  }

  private static Object of(Object v, int depth, Window w) {
    if (depth > MAX_DEPTH) {
      throw new IllegalArgumentException("결과가 너무 깊다(순환 참조?)");
    }
    if (w != null) {
      Instant at = instant(v);
      if (at != null && w.holds(at)) {
        return DbState.NOW;
      }
      if (v instanceof String) {
        return TimeText.mask((String) v, w.since, w.to);
      }
    }
    Object s = scalar(v);
    if (s != NOT_SCALAR) {
      return s;
    }
    Object list = container(v, depth, w);
    if (list != NOT_SCALAR) {
      return list;
    }
    return isRecord(v.getClass()) ? record(v, depth, w) : bean(v, depth, w);
  }

  /** Map·컬렉션·배열이면 정리한 값, 아니면 {@link #NOT_SCALAR}. */
  private static Object container(Object v, int depth, Window w) {
    if (v instanceof Map<?, ?>) {
      Map<String, Object> out = new TreeMap<String, Object>();
      for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
        put(out, String.valueOf(e.getKey()), e.getValue(), depth, w);
      }
      return out;
    }
    if (v instanceof Collection<?>) {
      List<Object> out = new ArrayList<Object>();
      for (Object x : (Collection<?>) v) {
        out.add(of(x, depth + 1, w));
      }
      return out;
    }
    if (v.getClass().isArray()) {
      List<Object> out = new ArrayList<Object>();
      for (int i = 0; i < Array.getLength(v); i++) {
        out.add(of(Array.get(v, i), depth + 1, w));
      }
      return out;
    }
    return NOT_SCALAR;
  }

  private static Object scalar(Object v) {
    if (v == null || v instanceof String || v instanceof Boolean) {
      return v;
    }
    if (v instanceof Number) {
      return number((Number) v);
    }
    if (v instanceof Enum<?>) {
      return ((Enum<?>) v).name();
    }
    if (v instanceof CharSequence
        || v instanceof Character
        || v instanceof Date
        || v instanceof TemporalAccessor) {
      return v.toString();
    }
    return NOT_SCALAR;
  }

  private static BigDecimal number(Number n) {
    BigDecimal d = n instanceof BigDecimal ? (BigDecimal) n : new BigDecimal(n.toString());
    BigDecimal s = d.stripTrailingZeros();
    return s.scale() < 0 ? s.setScale(0) : s;
  }

  private static void put(Map<String, Object> out, String key, Object raw, int depth, Window w) {
    Object v = of(raw, depth + 1, w);
    if (v != null) {
      out.put(key, v);
    }
  }

  /** record 인가 — Java 8 에서도 컴파일되게 리플렉션으로 묻는다(Java 16 미만이면 늘 false). */
  private static boolean isRecord(Class<?> type) {
    try {
      return (Boolean) Class.class.getMethod("isRecord").invoke(type);
    } catch (ReflectiveOperationException e) {
      return false;
    }
  }

  private static Object record(Object v, int depth, Window w) {
    Map<String, Object> out = new TreeMap<String, Object>();
    try {
      Object[] parts = (Object[]) Class.class.getMethod("getRecordComponents").invoke(v.getClass());
      for (Object rc : parts) {
        String name = (String) rc.getClass().getMethod("getName").invoke(rc);
        Method accessor = (Method) rc.getClass().getMethod("getAccessor").invoke(rc);
        put(out, name, invoke(accessor, v), depth, w);
      }
    } catch (ReflectiveOperationException e) {
      throw new IllegalArgumentException("결과 record 를 읽지 못했다: " + v.getClass().getName(), e);
    }
    return out;
  }

  private static Object bean(Object v, int depth, Window w) {
    Map<String, Object> out = new TreeMap<String, Object>();
    try {
      for (PropertyDescriptor pd :
          Introspector.getBeanInfo(v.getClass(), Object.class).getPropertyDescriptors()) {
        if (pd.getReadMethod() != null) {
          put(out, pd.getName(), invoke(pd.getReadMethod(), v), depth, w);
        }
      }
    } catch (IntrospectionException e) {
      throw new IllegalArgumentException("결과 객체를 읽지 못했다: " + v.getClass().getName(), e);
    }
    return out;
  }

  private static Object invoke(Method m, Object target) {
    try {
      m.setAccessible(true);
      return m.invoke(target);
    } catch (IllegalAccessException e) {
      throw new IllegalArgumentException("값을 읽지 못했다: " + m, e);
    } catch (InvocationTargetException e) {
      throw new IllegalArgumentException("값을 읽지 못했다: " + m, e);
    }
  }

  /** 시각 값의 순간. 시각이 아니면 null. 날짜만 있는 값은 그날 0시(시스템 시간대). */
  static Instant instant(Object v) {
    ZoneId zone = ZoneId.systemDefault();
    if (v instanceof java.sql.Timestamp) {
      return ((java.sql.Timestamp) v).toInstant();
    }
    if (v instanceof java.sql.Date) {
      return ((java.sql.Date) v).toLocalDate().atStartOfDay(zone).toInstant();
    }
    if (v instanceof LocalDateTime) {
      return ((LocalDateTime) v).atZone(zone).toInstant();
    }
    if (v instanceof LocalDate) {
      return ((LocalDate) v).atStartOfDay(zone).toInstant();
    }
    if (v instanceof OffsetDateTime) {
      return ((OffsetDateTime) v).toInstant();
    }
    if (v instanceof ZonedDateTime) {
      return ((ZonedDateTime) v).toInstant();
    }
    if (v instanceof Instant) {
      return (Instant) v;
    }
    if (v instanceof java.util.Date) {
      return ((java.util.Date) v).toInstant();
    }
    return null;
  }
}
