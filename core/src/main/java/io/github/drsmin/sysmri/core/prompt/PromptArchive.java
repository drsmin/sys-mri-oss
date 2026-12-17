package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.agent.TraceJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 묶음의 답(D-155): 웹·MCP 가 같은 지도를 돌려주고, 내려받기·CLI 는 zip(목차·prompts.json·프롬프트 md). */
public final class PromptArchive {

  /** 묶음 안 기계 판독 목차. */
  public static final String INDEX_JSON = "prompts.json";

  /** zip 항목 시각을 고정해 같은 분석이면 같은 바이트. */
  private static final FileTime EPOCH = FileTime.fromMillis(315532800000L);

  private PromptArchive() {}

  /**
   * 답 지도.
   *
   * @param markdown 프롬프트 글을 싣나(목록만이면 false)
   */
  public static Map<String, Object> answer(PromptBundle b, boolean markdown) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("format", PromptBundle.FORMAT);
    m.put("meta", new LinkedHashMap<>(b.meta()));
    Map<String, Object> sum = new LinkedHashMap<>();
    sum.put("transactions", b.transactions());
    sum.put("findings", b.findings());
    sum.put("shown", b.prompts().size());
    sum.put(
        "withAsis",
        b.prompts().stream()
            .filter(p -> p.kind() == PromptBundle.Kind.TRANSACTION && !p.asis().isEmpty())
            .count());
    m.put("summary", sum);
    List<Object> rows = new ArrayList<>();
    for (PromptBundle.Prompt p : b.prompts()) {
      Map<String, Object> r = new LinkedHashMap<>();
      r.put("kind", p.kind().id());
      r.put("id", p.id());
      r.put("file", p.file());
      r.put("title", p.title());
      r.put("level", p.level());
      if (!p.certainty().isEmpty()) {
        r.put("certainty", p.certainty());
      }
      r.put("tasks", p.tasks());
      r.put("files", p.files());
      r.put("asis", p.asis());
      r.put("lines", p.markdown().split("\n", -1).length);
      if (markdown) {
        r.put("markdown", p.markdown());
      }
      rows.add(r);
    }
    m.put("prompts", rows);
    if (markdown) {
      m.put("readme", b.readme());
    }
    return m;
  }

  /** zip 바이트: {@code README.md}·{@code prompts.json}·{@code transactions/…}·{@code findings/…}. */
  public static byte[] zip(PromptBundle b) {
    Map<String, String> files = new LinkedHashMap<>(b.files());
    files.put(INDEX_JSON, TraceJson.write(answer(b, false)) + "\n");
    return zip(files);
  }

  /** 파일 지도(경로 → 글) → zip 바이트(항목 시각 고정 — 같은 글이면 같은 바이트). 현대화 브리프(D-156)도 쓴다. */
  public static byte[] zip(Map<String, String> files) {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipOutputStream z = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
      for (Map.Entry<String, String> e : files.entrySet()) {
        ZipEntry ze = new ZipEntry(e.getKey());
        ze.setLastModifiedTime(EPOCH);
        z.putNextEntry(ze);
        z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return bytes.toByteArray();
  }
}
