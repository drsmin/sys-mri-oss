package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import io.github.drsmin.sysmri.lang.python.PyModel.Assign;
import io.github.drsmin.sysmri.lang.python.PyModel.Call;
import io.github.drsmin.sysmri.lang.python.PyModel.Cls;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 클래스 하나를 읽는 중인 상태(D-107): 속성 타입과 ORM 테이블 이름. */
final class PyClassBuilder {

  private final String qual;
  private final List<String> bases;
  private final List<Call> decos;
  private final int line;
  private final Map<String, String> types = new LinkedHashMap<>();
  private final Map<String, String> strs = new LinkedHashMap<>();
  private String table;

  PyClassBuilder(String qual, List<String> bases, List<Call> decos, int line) {
    this.qual = qual;
    this.bases = List.copyOf(bases);
    this.decos = List.copyOf(decos);
    this.line = line;
  }

  String qual() {
    return qual;
  }

  private String simpleName() {
    return qual.substring(qual.lastIndexOf('.') + 1);
  }

  /** 클래스 몸체 문장. {@code parent} 는 이 클래스를 담은 클래스(Django {@code Meta} 용). */
  void statement(List<Tok> t, PyClassBuilder parent) {
    Assign a = PyCalls.assign(t, t.get(0).line(), null);
    if (a == null) {
      return;
    }
    if (a.name().equals("__tablename__") && a.str() != null) {
      table = a.str();
    } else if (isMetaOf(parent) && a.name().equals("db_table") && a.str() != null) {
      parent.table = a.str();
    } else {
      if (a.type() != null) {
        types.put(a.name(), a.type());
      }
      if (a.str() != null && !a.dynamic()) {
        strs.put(a.name(), a.str());
      }
    }
  }

  /** 명시한 이름이 없을 때 쓸 테이블 이름(SQLModel {@code table=True}). */
  void defaultTable(String name) {
    if (table == null) {
      table = name;
    }
  }

  /** Django 모델 안의 {@code class Meta} 인가. */
  boolean isMetaOf(PyClassBuilder parent) {
    return parent != null && simpleName().equals("Meta");
  }

  Cls build() {
    return new Cls(qual, bases, decos, line, types, table, strs);
  }
}
