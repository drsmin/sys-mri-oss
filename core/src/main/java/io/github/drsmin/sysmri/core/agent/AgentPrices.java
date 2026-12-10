package io.github.drsmin.sysmri.core.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 모델 단가표(D-114). 기본은 core 자원 {@code agent-prices.txt}(오프라인, 기준일 적힘), 결과서 기준 파일의 {@code
 * agent.price.<모델> = 입력, 출력, 캐시 읽기, 캐시 쓰기[, 대안]} 이 먼저다. 값은 1백만 토큰당 USD.
 *
 * @param date 기본표 기준일
 * @param prices 모델(소문자) → 단가. 기준 파일 값이 앞에 온다
 */
public record AgentPrices(String date, Map<String, Price> prices) {

  /**
   * 모델 하나의 단가.
   *
   * @param in 입력
   * @param out 출력
   * @param cacheRead 캐시 읽기
   * @param cacheWrite 캐시 쓰기
   * @param alt 바꿔 볼 싼 모델(없으면 빈 값)
   * @param from 기본표·기준 파일
   */
  public record Price(
      double in, double out, double cacheRead, double cacheWrite, String alt, String from) {
    static final Price FREE = new Price(0, 0, 0, 0, "", "무료(:free)");

    /** 토큰 수 → USD. */
    public double cost(long input, long cached, long output) {
      long fresh = Math.max(0, input - Math.max(0, cached));
      return (fresh * in + Math.max(0, cached) * cacheRead + Math.max(0, output) * out) / 1e6;
    }

    public boolean free() {
      return in == 0 && out == 0;
    }
  }

  /**
   * 모델 이름을 표에 맞춘 결과.
   *
   * @param key 맞은 표 이름
   * @param how 그대로·앞부분·무료·가정
   */
  public record Match(String model, String key, String how, Price price) {}

  public AgentPrices {
    prices = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(prices));
  }

  private static final String RESOURCE = "/io/github/drsmin/sysmri/core/agent/agent-prices.txt";

  /** 기본표 + 기준 파일({@code price.<모델>} 키). */
  public static AgentPrices of(AgentTuningConfig cfg) {
    Map<String, Price> m = new LinkedHashMap<>();
    cfg.values()
        .forEach(
            (k, v) -> {
              if (k.startsWith("price.")) {
                m.put(norm(k.substring("price.".length())), parse(k, v, "기준 파일"));
              }
            });
    String date = "";
    try (InputStream in = AgentPrices.class.getResourceAsStream(RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("단가 기본표가 없다: " + RESOURCE);
      }
      for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
        String l = line.strip();
        int eq = l.indexOf('=');
        if (l.isEmpty() || l.startsWith("#") || eq < 0) {
          continue;
        }
        String k = l.substring(0, eq).strip();
        String v = l.substring(eq + 1).strip();
        if (k.equals("date")) {
          date = v;
        } else {
          m.putIfAbsent(norm(k), parse(k, v, "기본표 " + date));
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return new AgentPrices(date, m);
  }

  /** {@code 입력, 출력[, 캐시 읽기[, 캐시 쓰기[, 대안]]]}. 틀리면 키와 함께 예외. */
  public static Price parse(String key, String value, String from) {
    List<String> p = List.of(value.split(",", -1)).stream().map(String::strip).toList();
    if (p.size() < 2 || p.size() > 5) {
      throw new IllegalArgumentException(
          key + " 는 '입력, 출력, 캐시 읽기, 캐시 쓰기[, 대안 모델]'(1백만 토큰당 USD) 이어야 한다: " + value);
    }
    double in = num(key, p.get(0));
    double out = num(key, p.get(1));
    double read = p.size() > 2 && !p.get(2).isEmpty() ? num(key, p.get(2)) : in * 0.1;
    double write = p.size() > 3 && !p.get(3).isEmpty() ? num(key, p.get(3)) : in;
    String alt = p.size() > 4 ? norm(p.get(4)) : "";
    return new Price(in, out, read, write, alt, from);
  }

  private static double num(String key, String s) {
    try {
      double d = Double.parseDouble(s);
      if (d < 0) {
        throw new IllegalArgumentException(key + " 의 단가는 0 이상: " + s);
      }
      return d;
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(key + " 의 단가가 숫자가 아니다: " + s, e);
    }
  }

  /** 소문자, 앞뒤 빈칸 없앰. */
  static String norm(String s) {
    return s.strip().toLowerCase(Locale.ROOT);
  }

  /**
   * 트레이스의 모델 이름 → 단가. 그대로 맞는 줄 → 끝이 {@code :free} 면 0 → 제공자 앞머리({@code openai/}·{@code
   * anthropic.}·{@code us.anthropic.}·{@code models/})를 뗀 이름의 가장 긴 앞부분. 못 맞추면 null.
   */
  public Match match(String model) {
    String n = norm(model);
    Price p = prices.get(n);
    if (p != null) {
      return new Match(model, n, "그대로", p);
    }
    String bare = bare(n);
    p = prices.get(bare);
    if (p != null) {
      return new Match(model, bare, "그대로", p);
    }
    if (n.endsWith(":free")) {
      return new Match(model, n, "무료", Price.FREE);
    }
    String best = null;
    for (String k : prices.keySet()) {
      if (bare.startsWith(k)
          && bare.length() > k.length()
          && "-:@_.".indexOf(bare.charAt(k.length())) >= 0
          && (best == null || k.length() > best.length())) {
        best = k;
      }
    }
    if (best != null) {
      return new Match(model, best, "앞부분", prices.get(best));
    }
    return null;
  }

  static String bare(String n) {
    String s = n;
    int slash = s.lastIndexOf('/');
    if (slash >= 0) {
      s = s.substring(slash + 1);
    }
    for (String pre :
        List.of("global.anthropic.", "us.anthropic.", "eu.anthropic.", "anthropic.")) {
      if (s.startsWith(pre)) {
        s = s.substring(pre.length());
        break;
      }
    }
    return s;
  }
}
