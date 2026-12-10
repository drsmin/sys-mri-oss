package io.github.drsmin.sysmri.core.snapshot;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 서버가 요청마다 골라 여는 시스템들(D-091). 시스템 하나 = 스냅샷 문맥 하나({@link SnapshotContext}). 처음 물을 때 열고(저장소·그래프 적재)
 * 닫을 때까지 둔다. 기본 시스템은 시스템을 말하지 않은 요청이 받는다 — 시스템 하나로 띄우면 지금까지와 똑같다.
 */
public final class SnapshotSystems implements AutoCloseable {

  /** 연 문맥과 그것을 닫을 일(저장소). */
  public record Opened(SnapshotContext ctx, AutoCloseable closer) {
    public Opened {
      Objects.requireNonNull(ctx, "ctx");
    }
  }

  /** 시스템 하나를 연다. */
  @FunctionalInterface
  public interface Opener {
    Opened open() throws IOException;
  }

  /** 시스템 하나의 설명(목록용). */
  public record Info(String id, String label, boolean opened) {}

  private record Entry(String label, Opener opener) {}

  /** 같은 저장소의 다른 스냅샷을 시스템처럼 연 것(D-130): {@code <시스템>@<스냅샷>}. */
  private record Derived(String base, String snapshot, String label, Path root) {}

  /** 시스템 id 와 스냅샷 id 를 잇는 글자(스냅샷 id 에는 쓰지 못하는 글자다). */
  public static final char SNAPSHOT_SEPARATOR = '@';

  private final Map<String, Derived> derived = new LinkedHashMap<>();

  private final Map<String, Entry> entries;
  private volatile String defaultId;

  /** 띄운 뒤에도 시스템을 더하고 갈아 끼울 수 있나(D-139 실행 화면). */
  private final boolean dynamic;

  private final Map<String, Opened> opened = new LinkedHashMap<>();
  private final List<Consumer<SnapshotContext>> onOpen = new ArrayList<>();

  private SnapshotSystems(Map<String, Entry> entries, String defaultId) {
    this(entries, defaultId, false);
  }

  private SnapshotSystems(Map<String, Entry> entries, String defaultId, boolean dynamic) {
    this.entries = entries;
    this.defaultId = defaultId;
    this.dynamic = dynamic;
  }

  /**
   * 빈 채로 띄워 분석이 끝날 때마다 시스템을 더하는 목록(D-139, {@code sysmri ui}). 비어 있는 동안 기본 시스템은 없다({@link
   * #defaultId()} null).
   */
  public static SnapshotSystems dynamic() {
    return new SnapshotSystems(new LinkedHashMap<>(), null, true);
  }

  /**
   * 시스템을 더하거나(이미 있으면) 갈아 끼운다 — {@link #dynamic()} 목록만. 갈아 끼우면 연 문맥을 닫고 다음에 물을 때 새로 연다. 더한 시스템이 기본
   * 시스템이 된다(방금 분석한 것을 바로 보게).
   */
  public void put(String id, String label, Opener opener) {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(opener, "opener");
    if (!dynamic) {
      throw new IllegalStateException("띄운 뒤 시스템을 더할 수 없는 목록이다");
    }
    Opened old;
    synchronized (this) {
      entries.remove(id);
      entries.put(id, new Entry(label, opener));
      old = opened.remove(id);
      derived.keySet().removeIf(k -> baseOf(k).equals(id));
      opened.keySet().removeIf(k -> !entries.containsKey(k) && !derived.containsKey(k));
      defaultId = id;
    }
    closeQuietly(old);
  }

  /** 시스템이 하나도 없나(빈 채로 띄운 {@link #dynamic()} 목록). */
  public synchronized boolean isEmpty() {
    return entries.isEmpty();
  }

  private static void closeQuietly(Opened o) {
    if (o == null || o.closer() == null) {
      return;
    }
    try {
      o.closer().close();
    } catch (Exception e) {
      // 갈아 끼운 옛 저장소 — 닫지 못해도 새 것은 연다
    }
  }

  /** 이미 연 문맥 하나(닫는 것은 부른 쪽 몫) — 지금까지의 단일 스냅샷 서버. */
  public static SnapshotSystems single(SnapshotContext ctx) {
    Objects.requireNonNull(ctx, "ctx");
    String id = ctx.ref().systemId();
    SnapshotSystems s =
        new SnapshotSystems(Map.of(id, new Entry(null, () -> new Opened(ctx, null))), id);
    s.opened.put(id, new Opened(ctx, null));
    return s;
  }

  /** 여러 시스템을 담는다. */
  public static Builder builder() {
    return new Builder();
  }

  /** 시스템을 하나씩 더한다(넣은 순서가 목록 순서). */
  public static final class Builder {
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, Opened> ready = new LinkedHashMap<>();
    private String defaultId;

    /** 처음 물을 때 열 시스템. */
    public Builder add(String id, String label, Opener opener) {
      Objects.requireNonNull(opener, "opener");
      if (entries.putIfAbsent(Objects.requireNonNull(id, "id"), new Entry(label, opener)) != null) {
        throw new IllegalArgumentException("시스템이 두 번 나온다: " + id);
      }
      return this;
    }

    /** 이미 연 시스템(닫는 것은 부른 쪽 몫). */
    public Builder addOpened(String id, String label, SnapshotContext ctx) {
      Opened o = new Opened(ctx, null);
      add(id, label, () -> o);
      ready.put(id, o);
      return this;
    }

    /** 시스템을 말하지 않은 요청이 받을 시스템. 주지 않으면 첫 시스템. */
    public Builder defaultSystem(String id) {
      this.defaultId = id;
      return this;
    }

    public SnapshotSystems build() {
      if (entries.isEmpty()) {
        throw new IllegalArgumentException("시스템이 하나도 없다");
      }
      String d = defaultId == null ? entries.keySet().iterator().next() : defaultId;
      if (!entries.containsKey(d)) {
        throw new IllegalArgumentException("기본 시스템 " + d + " 이 목록에 없다: " + entries.keySet());
      }
      SnapshotSystems s =
          new SnapshotSystems(Collections.unmodifiableMap(new LinkedHashMap<>(entries)), d);
      s.opened.putAll(ready);
      return s;
    }
  }

  /** 시스템 id 들(넣은 순서). */
  public synchronized List<String> ids() {
    return List.copyOf(entries.keySet());
  }

  public String defaultId() {
    return defaultId;
  }

  /** 시스템이 둘 이상인가(아니면 지금까지의 단일 스냅샷 서버). */
  public synchronized boolean multiple() {
    return entries.size() > 1;
  }

  /** 그런 시스템이 있나. */
  public boolean has(String id) {
    if (id == null) {
      return false;
    }
    synchronized (this) {
      if (entries.containsKey(id) || derived.containsKey(id)) {
        return true;
      }
    }
    return savedSnapshot(id);
  }

  /**
   * 같은 저장소의 다른 스냅샷을 {@code <시스템>@<스냅샷>} 으로 골라 열 수 있게 한다(D-130). 이미 있으면 이름·원문 폴더를 고치고, 연 문맥은 버려 다음에
   * 물을 때 저장소에서 다시 읽는다(같은 스냅샷을 다시 분석했을 때).
   *
   * @param label 목록에 보일 이름(예: 브랜치 이름)
   * @param root 그 스냅샷의 원문 폴더(모르면 null)
   * @return 고를 id
   */
  public synchronized String addSnapshot(String base, String snapshot, String label, Path root) {
    if (!entries.containsKey(base)) {
      throw new IllegalArgumentException("모르는 시스템: " + base);
    }
    String id = base + SNAPSHOT_SEPARATOR + snapshot;
    derived.put(id, new Derived(base, snapshot, label, root));
    opened.remove(id);
    return id;
  }

  /** {@link #addSnapshot} 로 더한 id 들(더한 순서). */
  public synchronized List<String> snapshotIds() {
    return List.copyOf(derived.keySet());
  }

  /** {@code <시스템>@<스냅샷>} 이면 앞 시스템, 아니면 그대로. */
  public static String baseOf(String id) {
    int at = id == null ? -1 : id.indexOf(SNAPSHOT_SEPARATOR);
    return at < 0 ? id : id.substring(0, at);
  }

  /** 등록하지 않은 {@code <시스템>@<스냅샷>} 이라도 그 시스템 저장소에 스냅샷이 있으면 등록한다(서버를 다시 띄운 뒤 주소로 열 때). */
  private boolean savedSnapshot(String id) {
    String base = baseOf(id);
    boolean known;
    synchronized (this) {
      known = entries.containsKey(base);
    }
    if (base.equals(id) || !known) {
      return false;
    }
    String snap = id.substring(base.length() + 1);
    SnapshotContext b;
    try {
      b = get(base);
    } catch (UncheckedIOException | IllegalArgumentException e) {
      return false;
    }
    boolean saved =
        b.store().snapshots(b.ref().systemId()).stream()
            .anyMatch(s -> s.ref().snapshotId().equals(snap));
    if (saved) {
      synchronized (this) {
        derived.putIfAbsent(id, new Derived(base, snap, null, null));
      }
    }
    return saved;
  }

  /** 기본 시스템 문맥. */
  public SnapshotContext defaultContext() {
    String d = defaultId;
    if (d == null) {
      throw new IllegalArgumentException("아직 분석한 시스템이 없다");
    }
    return get(d);
  }

  /**
   * 시스템 문맥 — 처음이면 연다. 없는 id 면 {@link IllegalArgumentException}(있는 것을 함께 말한다).
   *
   * @throws UncheckedIOException 열지 못했을 때
   */
  public SnapshotContext get(String id) {
    Entry e;
    synchronized (this) {
      e = entries.get(id);
    }
    if (e == null && has(id)) {
      return openSnapshot(id);
    }
    if (e == null) {
      throw new IllegalArgumentException("모르는 시스템: " + id + ". 있는 것: " + ids());
    }
    synchronized (this) {
      // 그 사이 갈아 끼웠으면(put) 새 것을 연다
      e = entries.getOrDefault(id, e);
      Opened o = opened.get(id);
      if (o != null) {
        return o.ctx();
      }
      try {
        o = e.opener().open();
      } catch (IOException ex) {
        throw new UncheckedIOException("시스템 " + id + " 을 열지 못했다: " + ex.getMessage(), ex);
      }
      opened.put(id, o);
      for (Consumer<SnapshotContext> c : onOpen) {
        c.accept(o.ctx());
      }
      return o.ctx();
    }
  }

  private synchronized SnapshotContext openSnapshot(String id) {
    Opened o = opened.get(id);
    if (o != null) {
      return o.ctx();
    }
    Derived d = derived.get(id);
    SnapshotContext base = get(d.base());
    SnapshotRef ref = new SnapshotRef(base.ref().systemId(), d.snapshot());
    CodeGraph g =
        base.store().load(ref).orElseThrow(() -> new IllegalArgumentException("스냅샷이 없다: " + ref));
    SnapshotContext ctx = base.sibling(ref, g, d.root());
    opened.put(id, new Opened(ctx, null));
    for (Consumer<SnapshotContext> c : onOpen) {
      c.accept(ctx);
    }
    return ctx;
  }

  /** 문맥을 새로 열 때마다(이미 연 것에도 지금 한 번) 할 일 — 예: 예외 목록·캐시 크기. */
  public synchronized SnapshotSystems onOpen(Consumer<SnapshotContext> action) {
    onOpen.add(Objects.requireNonNull(action, "action"));
    opened.values().forEach(o -> action.accept(o.ctx()));
    return this;
  }

  /** 지금까지 연 문맥들. */
  public synchronized List<SnapshotContext> openedContexts() {
    return opened.values().stream().map(Opened::ctx).toList();
  }

  /** 목록(넣은 순서). */
  public synchronized List<Info> infos() {
    List<Info> l = new ArrayList<>();
    for (String id : ids()) {
      l.add(new Info(id, entries.get(id).label(), opened.containsKey(id)));
    }
    return l;
  }

  /** 시스템 하나의 목록 항목 — 연 것이면 스냅샷·크기까지. */
  public Map<String, Object> describe(String id) {
    Entry e;
    synchronized (this) {
      e = entries.get(id);
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", id);
    if (e != null && e.label() != null) {
      m.put("label", e.label());
    }
    Derived d;
    synchronized (this) {
      d = derived.get(id);
    }
    if (d != null) {
      m.put("label", (d.label() != null ? d.label() : d.snapshot()) + " (" + d.base() + ")");
      m.put("base", d.base());
      m.put("snapshotOf", d.snapshot());
    }
    m.put("default", id.equals(defaultId));
    Opened o;
    synchronized (this) {
      o = opened.get(id);
    }
    m.put("opened", o != null);
    if (o != null) {
      m.put("snapshot", o.ctx().ref().snapshotId());
      m.put("nodes", o.ctx().graph().nodes().size());
      m.put("edges", o.ctx().graph().edges().size());
    }
    return m;
  }

  /** 연 저장소를 닫는다. 닫다 실패하면 모두 닫아 본 뒤 첫 실패를 {@link IllegalStateException} 으로. */
  @Override
  public synchronized void close() {
    Exception first = null;
    for (Opened o : opened.values()) {
      if (o.closer() == null) {
        continue;
      }
      try {
        o.closer().close();
      } catch (Exception ex) {
        if (first == null) {
          first = ex;
        }
      }
    }
    opened.clear();
    if (first != null) {
      throw new IllegalStateException("시스템 저장소를 닫지 못했다: " + first.getMessage(), first);
    }
  }
}
