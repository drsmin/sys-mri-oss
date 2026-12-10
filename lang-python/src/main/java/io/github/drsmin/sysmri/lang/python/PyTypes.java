package io.github.drsmin.sysmri.lang.python;

import io.github.drsmin.sysmri.lang.python.PyLexer.Kind;
import io.github.drsmin.sysmri.lang.python.PyLexer.Tok;
import java.util.List;
import java.util.Set;

/** 타입 주석 → 이름 하나(D-107). 호출 대상을 고르는 데만 쓰므로 컬렉션·합 타입은 버린다. */
final class PyTypes {

  /** 안의 첫 타입을 보는 감싸개. */
  private static final Set<String> WRAPPERS =
      Set.of("Optional", "Annotated", "Union", "Final", "ClassVar", "Type", "type");

  /** 컬렉션(원소 타입은 호출 대상이 아니다). */
  private static final Set<String> COLLECTIONS =
      Set.of(
          "List",
          "list",
          "Dict",
          "dict",
          "Set",
          "set",
          "Tuple",
          "tuple",
          "Sequence",
          "Iterable",
          "Iterator",
          "Mapping",
          "Callable",
          "Any",
          "str",
          "int",
          "float",
          "bool",
          "bytes");

  private PyTypes() {}

  /** {@code t[from, to)} 의 주석이 가리키는 타입 이름(모르면 null). */
  static String annotation(List<Tok> t, int from, int to) {
    if (from >= to) {
      return null;
    }
    Tok first = t.get(from);
    if (first.kind() == Kind.STRING) {
      String s = first.text().strip();
      return s.matches("[A-Za-z_][\\w.]*") && !COLLECTIONS.contains(s) ? s : null;
    }
    int j = PyCalls.chainEnd(t, from, to);
    if (j < 0) {
      return null;
    }
    String name = PyFileParser.dotted(t, from, j);
    String last = name.substring(name.lastIndexOf('.') + 1);
    if (WRAPPERS.contains(last) && j < to && t.get(j).is("[")) {
      return annotation(t, j + 1, to);
    }
    return COLLECTIONS.contains(last) || name.equals("None") ? null : name;
  }
}
