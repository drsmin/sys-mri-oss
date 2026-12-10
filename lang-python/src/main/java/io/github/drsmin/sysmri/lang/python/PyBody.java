package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Arg;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Func;
import io.github.drsmin.sysmri.lang.python.PyModel.SqlUse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 함수 하나를 읽는 중인 상태(D-107). 인자 주석·{@code x = Cls(...)}·{@code self.x = 인자} 로 지역 타입을, 문자열 대입으로 SQL 상수를
 * 모으고, {@code execute}·{@code text} 같은 실행 함수에 넘긴 SQL 을 {@link SqlUse} 로 남긴다.
 */
final class PyBody {

  /** SQL 문자열을 첫 인자로 받는 함수 이름(DB-API·SQLAlchemy·Django·pandas·asyncpg). */
  static final Set<String> SQL_VIA =
      Set.of(
          "execute",
          "executemany",
          "executescript",
          "text",
          "raw",
          "read_sql",
          "read_sql_query",
          "mogrify",
          "exec_driver_sql",
          "fetch",
          "fetchrow",
          "fetchval",
          "query",
          "execute_sql");

  private final String qual;
  private final String cls;
  private final int line;
  private final List<Call> decos;
  private final Map<String, String> types = new LinkedHashMap<>();
  private final Map<String, String> strs = new LinkedHashMap<>();
  private final Set<String> dynamic = new HashSet<>();

  /**
   * 이 함수에서 새로 만든 모델 객체 이름({@code x = Model(...)}·{@code Model.model_validate(...)}). add 하면 C, 아니면
   * U.
   */
  private final Set<String> created = new HashSet<>();

  private final List<Call> calls = new ArrayList<>();
  private final List<SqlUse> sqls = new ArrayList<>();
  private String returns;
  private String doc;
  private boolean started;
  private final List<String> params = new ArrayList<>();
  private final List<String> retLits = new ArrayList<>();
  private final List<Assign> assigns = new ArrayList<>();
  private final Map<String, Integer> marks = new java.util.HashMap<>();

  PyBody(String qual, String cls, int line, List<Call> decos, String path) {
    this.qual = qual;
    this.cls = cls;
    this.line = line;
    this.decos = List.copyOf(decos);
  }

  String qual() {
    return qual;
  }

  /** {@code def f(self, repo: Repo, svc=Depends(x))} 의 인자 주석 → 지역 타입. */
  void params(List<Tok> t, int open, int close) {
    for (Arg a : PyCalls.args(t, open, close)) {
      List<Tok> p = a.toks();
      int at = stars(p);
      if (at == 0) {
        param(a);
      }
      if (a.kw() != null || at + 2 >= p.size() || !p.get(at).name() || !p.get(at + 1).is(":")) {
        continue;
      }
      int end = at + 2;
      while (end < p.size() && !p.get(end).is("=")) {
        end++;
      }
      String type = PyTypes.annotation(p, at + 2, end);
      if (type != null) {
        types.put(p.get(at).text(), type);
      }
    }
  }

  private static int stars(List<Tok> p) {
    int at = 0;
    while (at < p.size() && (p.get(at).is("*") || p.get(at).is("**"))) {
      at++;
    }
    return at;
  }

  /** 인자 이름 하나(D-108, {@code self}·{@code cls} 는 뺀다). */
  private void param(Arg a) {
    List<Tok> p = a.toks();
    String pn = a.kw() != null ? a.kw() : !p.isEmpty() && p.get(0).name() ? p.get(0).text() : null;
    if (pn != null && !pn.equals("self") && !pn.equals("cls")) {
      params.add(pn);
    }
  }

  /** {@code -> T:} 를 읽고 몸체가 시작하는 {@code :} 위치를 돌려준다(없으면 -1). */
  int returns(List<Tok> t, int from) {
    int colon = -1;
    for (int i = from; i < t.size(); i++) {
      if (t.get(i).is(":")) {
        colon = i;
        break;
      }
    }
    if (from < t.size() && t.get(from).is("->") && colon > from) {
      returns = PyTypes.annotation(t, from + 1, colon);
      for (int i = from + 1; i < colon; i++) {
        if (t.get(i).kind() == io.github.drsmin.sysmri.lang.python.PyLexer.Kind.STRING) {
          retLits.add(t.get(i).text());
        }
      }
    }
    return colon;
  }

  /** 몸체 줄 하나의 표식(D-108). 안쪽 함수 줄도 바깥 함수에 센다. */
  void mark(List<Tok> t) {
    PyMarks.scan(t, marks);
  }

  /** 몸체 문장 하나. */
  void statement(List<Tok> t, int at, String loop, String path) {
    if (!started) {
      started = true;
      if (t.stream()
          .allMatch(k -> k.kind() == io.github.drsmin.sysmri.lang.python.PyLexer.Kind.STRING)) {
        StringBuilder sb = new StringBuilder();
        t.forEach(k -> sb.append(k.text()));
        doc = sb.toString().strip();
        return;
      }
    }
    Assign a = PyCalls.assign(t, at, loop);
    if (a != null) {
      remember(a, t);
      assigns.add(a);
    }
    String where = loop;
    if (where == null && comprehension(t)) {
      where = path + ":" + at;
    }
    for (Call c : PyCalls.calls(t, 0, t.size(), at, where)) {
      calls.add(c);
      if (SQL_VIA.contains(c.last())) {
        sql(c);
      }
      orm(c);
    }
  }

  private void remember(Assign a, List<Tok> t) {
    if (a.call() != null && a.type() != null && !a.call().last().equals("get")) {
      created.add(a.name());
    } else {
      created.remove(a.name());
    }
    if (a.type() != null) {
      types.put(a.name(), a.type());
    } else if (t.size() >= 3 && t.get(t.size() - 2).is("=") && t.get(t.size() - 1).name()) {
      String from = types.get(t.get(t.size() - 1).text());
      if (from != null) {
        types.put(a.name(), from);
      }
    }
    if (a.str() != null) {
      strs.put(a.name(), a.str());
      if (a.dynamic()) {
        dynamic.add(a.name());
      }
    }
  }

  private static boolean comprehension(List<Tok> t) {
    for (int i = 1; i < t.size(); i++) {
      if (t.get(i).is("for")) {
        return true;
      }
    }
    return false;
  }

  private void sql(Call c) {
    Arg a = c.positional(0);
    if (a == null) {
      a = c.keyword("sql");
    }
    if (a == null) {
      return;
    }
    PyStrings.Value v = PyStrings.value(a.toks());
    if (v != null) {
      if (PyStrings.looksLikeSql(v.text())) {
        sqls.add(new SqlUse(v.text(), null, c.line(), c.loop(), v.dynamic(), c.last()));
      }
      return;
    }
    String ref = a.dotted();
    if (ref == null) {
      return;
    }
    String local = strs.get(ref);
    if (local != null) {
      if (PyStrings.looksLikeSql(local)) {
        sqls.add(new SqlUse(local, ref, c.line(), c.loop(), dynamic.contains(ref), c.last()));
      }
    } else if (!types.containsKey(ref) && !camel(ref)) {
      sqls.add(new SqlUse(null, ref, c.line(), c.loop(), false, c.last()));
    }
  }

  /** 세션·매니저 메서드 → ORM 조작(읽기·쓰기). */
  private static final java.util.Map<String, String> SESSION_OPS =
      java.util.Map.of("add", "C", "merge", "U", "delete", "D", "get", "R", "query", "R");

  private static final java.util.Map<String, String> MANAGER_OPS =
      java.util.Map.of(
          "create",
          "C",
          "bulk_create",
          "C",
          "get_or_create",
          "CR",
          "update",
          "U",
          "update_or_create",
          "CU",
          "bulk_update",
          "U",
          "delete",
          "D");

  /**
   * ORM 조작(D-107): {@code select(Model)}·{@code session.query(Model)}·{@code session.get(Model,
   * id)} 은 읽기, {@code session.add(obj)}·{@code session.delete(obj)}·{@code obj.save()} 는 obj 타입(지역
   * 타입)으로 쓰기, Django {@code Model.objects.<메서드>}. 모델 이름만 남기고 테이블은 link 에서 모델 클래스로 푼다. {@link
   * SqlUse#via()} 가 {@code orm:<CRUD>}.
   */
  private void orm(Call c) {
    String last = c.last();
    Arg a0 = c.positional(0);
    String recv = c.receiver();
    if (recv.endsWith(".objects") || recv.equals("objects")) {
      managerOrm(recv, last, c);
    } else if (selects(last, recv) && a0 != null) {
      ormUse(modelArg(a0), "R", c);
    } else if (SESSION_OPS.containsKey(last) && a0 != null && session(recv)) {
      sessionOrm(last, a0, c);
    } else if ((last.equals("save") || last.equals("delete")) && types.containsKey(recv)) {
      ormUse(types.get(recv), last.equals("save") ? "U" : "D", c);
    }
  }

  /** Django {@code Model.objects.<메서드>(...)}. */
  private void managerOrm(String recv, String last, Call c) {
    String model =
        recv.equals("objects") ? null : recv.substring(0, recv.length() - ".objects".length());
    ormUse(model, MANAGER_OPS.getOrDefault(last, "R"), c);
  }

  private static boolean session(String recv) {
    return recv.toLowerCase(java.util.Locale.ROOT).contains("session");
  }

  private static boolean selects(String last, String recv) {
    return last.equals("select") || (last.equals("query") && !recv.isEmpty());
  }

  /** {@code session.add/merge/delete/get/query(...)}. */
  private void sessionOrm(String last, Arg a0, Call c) {
    String m = last.equals("get") ? a0.dotted() : modelArg(a0);
    String op = SESSION_OPS.get(last);
    if (last.equals("add") && a0.dotted() != null && !created.contains(a0.dotted())) {
      op = "U"; // 읽어 온 객체를 다시 add = 변경
    }
    ormUse(m, op, c);
  }

  /** 인자가 모델 이름이면 그것, {@code Model(...)} 이면 Model, 타입 아는 지역 이름이면 그 타입. */
  private String modelArg(Arg a) {
    List<Tok> t = a.toks();
    int end = PyCalls.chainEnd(t, 0, t.size());
    if (end < 0) {
      return null;
    }
    String d = PyFileParser.dotted(t, 0, end);
    if (end == t.size()) {
      return types.getOrDefault(d, d);
    }
    return t.get(end).is("(") ? d : null;
  }

  private void ormUse(String model, String op, Call c) {
    if (model != null && camel(model)) {
      sqls.add(new SqlUse(null, model, c.line(), c.loop(), false, "orm:" + op));
    }
  }

  /** 클래스 이름 모양({@code Item}·{@code models.User}) — 상수({@code USER_SQL})와 가른다. */
  static boolean camel(String dotted) {
    String n = dotted.substring(dotted.lastIndexOf('.') + 1);
    return !n.isEmpty()
        && Character.isUpperCase(n.charAt(0))
        && !n.equals(n.toUpperCase(java.util.Locale.ROOT));
  }

  Func build() {
    return new Func(
        qual,
        cls,
        decos,
        line,
        types,
        strs,
        calls,
        sqls,
        returns,
        new PyModel.FuncExtra(doc, params, retLits, assigns, marks));
  }
}
