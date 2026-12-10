package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModel.OrmDef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 프로젝트 전체 ORM 모델 선언과 받는 쪽 식 → 모델 풀기(D-113). 순서: {@code this.속성} 은 그 클래스의 주입 표, 맨 이름은 이 파일의 저장소 변수 →
 * 이 파일 선언 → import 한 파일의 선언(기본 내보내기 포함) → 프로젝트에 그 이름의 모델이 하나뿐이면 그것. 여러 마디({@code db.User}·{@code
 * db.query.users})는 끝 마디로 찾는다.
 */
final class JsOrmModels {

  /** 선언과 그 파일. */
  record Found(JsFile file, OrmDef def) {}

  private final JsModules mods;
  private final Map<String, List<Found>> byName = new HashMap<>();
  private final Map<String, List<Found>> byModel = new HashMap<>();
  private final List<Found> all = new ArrayList<>();

  JsOrmModels(JsModules mods) {
    this.mods = mods;
    for (JsFile f : mods.files().values()) {
      for (OrmDef d : f.ormDefs()) {
        Found x = new Found(f, d);
        all.add(x);
        byName.computeIfAbsent(d.name(), k -> new ArrayList<>()).add(x);
        byModel.computeIfAbsent(d.model(), k -> new ArrayList<>()).add(x);
      }
    }
  }

  List<Found> all() {
    return all;
  }

  /** 받는 쪽 식 → 모델(못 풀면 null). */
  Found resolve(JsFile f, Func fn, String recv) {
    String[] segs = recv.split("\\.");
    if (segs[0].equals("this")) {
      if (segs.length < 2 || fn == null || fn.cls() == null) {
        return null;
      }
      String ref = f.ormRefs().get(fn.cls() + "." + segs[1]);
      return ref == null ? null : name(f, ref, 0);
    }
    if (segs.length == 1) {
      String ref = f.ormRefs().get(segs[0]);
      return name(f, ref != null ? ref : segs[0], 0);
    }
    if (segs[0].equals("?")) {
      return null;
    }
    return name(f, segs[segs.length - 1], 0);
  }

  /** 파일 {@code f} 에서 보이는 이름 → 모델. */
  private Found name(JsFile f, String n, int depth) {
    if (n.startsWith("'")) {
      return unique(byModel.get(n.substring(1, n.length() - 1)));
    }
    for (OrmDef d : f.ormDefs()) {
      if (d.name().equals(n)) {
        return new Found(f, d);
      }
    }
    Found viaImport = depth < 4 ? imported(f, n, depth) : null;
    if (viaImport != null) {
      return viaImport;
    }
    Found u = unique(byName.get(n));
    if (u == null && n.endsWith("Document")) {
      u = unique(byName.get(n.substring(0, n.length() - "Document".length())));
    }
    return u;
  }

  private Found imported(JsFile f, String n, int depth) {
    for (Import im : f.imports()) {
      if (!n.equals(im.local())) {
        continue;
      }
      JsFile target = mods.resolve(f, im.source());
      if (target == null) {
        return null;
      }
      if (im.imported().equals("default") || im.imported().equals("cjs")) {
        return dflt(target);
      }
      String ref = target.ormRefs().get(im.imported());
      return name(target, ref != null ? ref : im.imported(), depth + 1);
    }
    return null;
  }

  /** 기본 내보내기 모델: {@code module.exports = model(…)}·{@code export default User}. */
  private static Found dflt(JsFile target) {
    for (OrmDef d : target.ormDefs()) {
      List<String> ex = target.exports().get(d.name());
      if (d.dflt() || (ex != null && ex.contains("default"))) {
        return new Found(target, d);
      }
    }
    return target.ormDefs().size() == 1 ? new Found(target, target.ormDefs().get(0)) : null;
  }

  private static Found unique(List<Found> xs) {
    return xs != null && xs.size() == 1 ? xs.get(0) : null;
  }
}
