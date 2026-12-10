package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModel.OrmDef;
import io.github.drsmin.sysmri.lang.js.JsToken.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 파일 하나의 ORM 모델 선언과 저장소 주입(D-113). 선언: TypeORM·MikroORM {@code @Entity('t')} 클래스, Mongoose {@code
 * mongoose.model('User', s)}·NestJS {@code @Schema()} 클래스, Drizzle {@code pgTable('users', …)},
 * Sequelize {@code sequelize.define('User', …, {tableName})}·{@code User.init(…,
 * {tableName})}·{@code @Table} 클래스. 주입: {@code @InjectRepository(User) private
 * repo}·{@code @InjectModel(Cat.name) private catModel}·{@code repo: Repository<User>}·{@code const
 * userRepo = AppDataSource.getRepository(User)}. 테이블 이름 기본값은 각 ORM 의 기본 규칙 (TypeORM 은 snake_case,
 * Mongoose 는 소문자 복수형, Sequelize 는 복수형)을 따른다.
 */
final class JsOrmScan {

  static final Set<String> DRIZZLE =
      Set.of("pgTable", "mysqlTable", "sqliteTable", "singlestoreTable", "gelTable");

  static final Set<String> REPO_GETTERS =
      Set.of("getRepository", "getMongoRepository", "getTreeRepository", "getCustomRepository");

  private static final Set<String> REPO_TYPES =
      Set.of(
          "Repository",
          "MongoRepository",
          "TreeRepository",
          "Model",
          "ModelStatic",
          "ModelCtor",
          "EntityRepository",
          "PaginateModel",
          "SoftDeleteModel");

  private static final Set<String> MODIFIERS =
      Set.of("private", "public", "protected", "readonly", "declare", "override");

  private record Range(String name, String base, int open, int close) {}

  private final JsToks t;
  private final Set<String> libs;
  private final List<Range> classes = new ArrayList<>();
  final List<OrmDef> defs = new ArrayList<>();
  final Map<String, String> refs = new HashMap<>();
  final Map<String, String> props = new HashMap<>();

  JsOrmScan(JsToks t, List<Import> imports) {
    this.t = t;
    this.libs = imports.stream().map(Import::source).collect(Collectors.toSet());
  }

  JsOrmScan scan() {
    classRanges();
    classes.forEach(this::props);
    for (int k = 0; k < t.size(); k++) {
      JsToken x = t.at(k);
      if (x.kind() != Kind.IDENT) {
        continue;
      }
      switch (x.text()) {
        case "@Entity" -> decorated(k, "typeorm");
        case "@Schema" -> decorated(k, "mongoose");
        case "@Table" -> {
          if (lib("sequelize")) {
            decorated(k, "sequelize");
          }
        }
        case "@InjectRepository", "@InjectModel" -> inject(k);
        case "model" -> mongoose(k);
        case "define" -> define(k);
        case "init" -> init(k);
        default -> other(k, x.text());
      }
    }
    return this;
  }

  private void other(int k, String w) {
    if (DRIZZLE.contains(w) && t.is(k + 1, "(") && t.str(k + 2)) {
      String name = declName(k);
      add(name == null ? t.at(k + 2).text() : name, null, t.at(k + 2).text(), "drizzle", k);
    } else if (REPO_GETTERS.contains(w) && t.is(k + 1, "(") && single(k + 2)) {
      repoVar(k);
    } else if (REPO_TYPES.contains(w) && t.is(k + 1, "<") && single(k + 2) && t.is(k + 3, ">")) {
      typed(k);
    }
  }

  /** {@code const userRepo = AppDataSource.getRepository(User)}. */
  private void repoVar(int k) {
    String name = declName(k);
    if (name != null) {
      refs.putIfAbsent(name, t.at(k + 2).text());
    }
  }

  private boolean lib(String part) {
    return libs.stream().anyMatch(s -> s.contains(part));
  }

  // ---- 선언 ----

  /** {@code @Entity('t')}·{@code @Schema({collection})}·{@code @Table({tableName})} 다음 클래스. */
  private void decorated(int k, String orm) {
    int after = k + 1;
    String given = null;
    if (t.is(after, "(")) {
      int close = t.close(after);
      given = option(after, close, orm.equals("typeorm") ? "name" : nameKey(orm));
      if (given == null && orm.equals("typeorm") && t.str(after + 1)) {
        given = t.at(after + 1).text();
      }
      after = close + 1;
    }
    String cls = nextClass(after);
    if (cls == null) {
      return;
    }
    add(cls, cls, given != null ? given : defaultTable(orm, cls), orm, k);
  }

  private static String nameKey(String orm) {
    return orm.equals("mongoose") ? "collection" : "tableName";
  }

  /** 데코레이터·{@code export}·{@code default}·{@code abstract} 를 넘어 {@code class X} 의 이름. */
  private String nextClass(int k) {
    for (int j = k; j < Math.min(t.size(), k + 40); j++) {
      JsToken x = t.at(j);
      if (x.is("class")) {
        return t.at(j + 1) != null && t.at(j + 1).ident() ? t.at(j + 1).text() : null;
      }
      if (x.text().startsWith("@") && t.is(j + 1, "(")) {
        j = t.close(j + 1);
      } else if (!(x.text().startsWith("@")
          || x.is("export")
          || x.is("default")
          || x.is("abstract"))) {
        return null;
      }
    }
    return null;
  }

  /** {@code mongoose.model('User', s, 'coll')}·{@code model<IUser>('User', s)}. */
  private void mongoose(int k) {
    if (!lib("mongoose")) {
      return;
    }
    int open = t.is(k + 1, "<") ? t.skipAngles(k + 1) : k + 1;
    if (!t.is(open, "(") || !t.str(open + 1) || !receiverOk(k)) {
      return;
    }
    List<int[]> args = t.split(open, t.close(open));
    if (args.size() < 2) {
      return; // mongoose.model('User') 은 이미 등록된 모델을 꺼내는 것
    }
    String model = t.at(open + 1).text();
    String coll = args.size() >= 3 && t.str(args.get(2)[0]) ? t.at(args.get(2)[0]).text() : null;
    String name = declName(k);
    add(
        name == null ? model : name,
        model,
        coll != null ? coll : plural(model).toLowerCase(Locale.ROOT),
        "mongoose",
        k);
  }

  /** {@code model(} 이 맨 이름이거나 {@code 이름.model(} 인가. */
  private boolean receiverOk(int k) {
    return !t.is(k - 1, ".") || (t.at(k - 2) != null && t.at(k - 2).ident());
  }

  /** {@code sequelize.define('User', {…}, {tableName})}. */
  private void define(int k) {
    if (!t.is(k - 1, ".") || t.at(k - 2) == null || !t.is(k + 1, "(") || !t.str(k + 2)) {
      return;
    }
    String recv = t.at(k - 2).text().toLowerCase(Locale.ROOT);
    if (!recv.contains("sequelize") && !recv.equals("db") && !lib("sequelize")) {
      return;
    }
    int close = t.close(k + 1);
    List<int[]> args = t.split(k + 1, close);
    String model = t.at(k + 2).text();
    String table = args.size() >= 3 ? sequelizeTable(args.get(2), model) : plural(model);
    String name = declName(k);
    add(name == null ? model : name, model, table, "sequelize", k);
  }

  /** {@code class User extends Model {}} 의 {@code User.init({…}, {sequelize, tableName})}. */
  private void init(int k) {
    if (!t.is(k - 1, ".") || t.at(k - 2) == null || !t.is(k + 1, "(")) {
      return;
    }
    String cls = t.at(k - 2).text();
    boolean model =
        classes.stream().anyMatch(r -> r.name().equals(cls) && "Model".equals(r.base()));
    if (!model) {
      return;
    }
    List<int[]> args = t.split(k + 1, t.close(k + 1));
    String table = args.size() >= 2 ? sequelizeTable(args.get(1), cls) : plural(cls);
    add(cls, cls, table, "sequelize", k);
  }

  private String sequelizeTable(int[] opts, String model) {
    if (!t.is(opts[0], "{")) {
      return plural(model);
    }
    int close = t.close(opts[0]);
    String table = option(opts[0], close, "tableName");
    if (table != null) {
      return table;
    }
    String m = option(opts[0], close, "modelName");
    String base = m != null ? m : model;
    return t.any(opts[0], close, "freezeTableName") ? base : plural(base);
  }

  private void add(String name, String model, String table, String orm, int k) {
    String m = model == null ? name : model;
    defs.add(new OrmDef(name, m, table, orm, t.at(k).line(), dflt(k)));
  }

  // ---- 주입 ----

  /** {@code @InjectRepository(User) private readonly repo: Repository<User>}. */
  private void inject(int k) {
    if (!t.is(k + 1, "(")) {
      return;
    }
    int close = t.close(k + 1);
    String ref;
    if (t.str(k + 2)) {
      ref = "'" + t.at(k + 2).text() + "'";
    } else if (t.at(k + 2) != null && t.at(k + 2).ident()) {
      ref = t.at(k + 2).text();
    } else {
      return;
    }
    int j = close + 1;
    while (t.at(j) != null && MODIFIERS.contains(t.at(j).text())) {
      j++;
    }
    if (t.at(j) != null && t.at(j).ident() && (t.is(j + 1, ":") || t.is(j + 1, "?"))) {
      prop(j, t.at(j).text(), ref);
    }
  }

  /** {@code repo: Repository<User>} — 앞에 주입 데코레이터가 없을 때. */
  private void typed(int k) {
    if (!t.is(k - 1, ":") || t.at(k - 2) == null || !t.at(k - 2).ident()) {
      return;
    }
    String ref = t.at(k + 2).text();
    if (ref.endsWith("Document") && ref.length() > "Document".length()) {
      ref = ref.substring(0, ref.length() - "Document".length());
    }
    prop(k - 2, t.at(k - 2).text(), ref);
  }

  private void prop(int at, String prop, String ref) {
    Range c = enclosing(at);
    refs.putIfAbsent(c == null ? prop : c.name() + "." + prop, ref);
  }

  // ---- 속성 타입 ----

  /**
   * 클래스 속성 → 타입(NestJS 생성자 주입 {@code constructor(private readonly users: UsersService)}·필드 {@code
   * users: UsersService;}). 호출 {@code this.users.find()} 를 그 클래스 메서드로 잇는 데 쓴다.
   */
  private void props(Range c) {
    int d = 0;
    for (int k = c.open() + 1; k < c.close(); k++) {
      JsToken x = t.at(k);
      if (JsToks.open(x)) {
        d++;
      } else if (JsToks.close(x)) {
        d--;
      } else if (x.ident() && t.is(k + 1, ":") && typeName(k + 2) && member(k, d == 0)) {
        props.putIfAbsent(c.name() + "." + x.text(), t.at(k + 2).text());
      }
    }
  }

  /** {@code k} 의 {@code 이름:} 이 속성 선언인가: 접근 수식어가 앞에 있거나, 클래스 본문 맨 위에서 문장을 시작한다. */
  private boolean member(int k, boolean top) {
    JsToken p = t.at(k - 1);
    if (mod(p)) {
      return true;
    }
    return top && (p.is(";") || p.is("{") || p.is("}") || t.at(k).nl());
  }

  private boolean typeName(int k) {
    JsToken x = t.at(k);
    return x != null
        && x.ident()
        && Character.isUpperCase(x.text().charAt(0))
        && !t.is(k + 1, ".")
        && !t.is(k + 1, "<");
  }

  private static boolean mod(JsToken p) {
    return MODIFIERS.contains(p.text()) && p.ident();
  }

  // ---- 도우미 ----

  private void classRanges() {
    for (int k = 0; k + 2 < t.size(); k++) {
      if (!t.is(k, "class") || !t.at(k + 1).ident()) {
        continue;
      }
      String base = t.is(k + 2, "extends") && t.at(k + 3) != null ? t.at(k + 3).text() : null;
      int open = k + 2;
      while (open < t.size() && !t.is(open, "{")) {
        open++;
      }
      if (open < t.size()) {
        classes.add(new Range(t.at(k + 1).text(), base, open, t.close(open)));
      }
    }
  }

  private Range enclosing(int k) {
    Range best = null;
    for (Range r : classes) {
      if (r.open() < k && k < r.close() && (best == null || r.open() > best.open())) {
        best = r;
      }
    }
    return best;
  }

  /** {@code (}·{@code {} 다음이 낱말 하나뿐인 인자인가({@code getRepository(User)}). */
  private boolean single(int k) {
    JsToken x = t.at(k);
    return x != null && x.ident() && (t.is(k + 1, ")") || t.is(k + 1, ">"));
  }

  /** [open, close] 객체·인자 안 {@code key: '값'}. */
  private String option(int open, int close, String key) {
    for (int j = open + 1; j + 2 < close; j++) {
      if (t.is(j, key) && t.is(j + 1, ":") && t.str(j + 2)) {
        return t.at(j + 2).text();
      }
    }
    return null;
  }

  /** {@code const NAME = …k…} 의 이름(같은 문장, 12 토큰 안). */
  private String declName(int k) {
    for (int j = k - 1; j >= Math.max(0, k - 14); j--) {
      JsToken x = t.at(j);
      if (x.is(";") || x.is("{") || x.is("}")) {
        return null;
      }
      boolean named = j >= 1 && t.at(j - 1).ident();
      if (named && (x.is("=") || x.is(":"))) {
        // const User = model(…) · const User: Model<IUser> = model(…)
        return declWord(j - 2) ? t.at(j - 1).text() : null;
      }
    }
    return null;
  }

  private boolean declWord(int j) {
    return t.is(j, "const") || t.is(j, "let") || t.is(j, "var");
  }

  /** 기본 내보내기: {@code export default model(…)}·{@code module.exports = model(…)}. */
  private boolean dflt(int k) {
    for (int j = k - 1; j >= Math.max(0, k - 8); j--) {
      if (t.is(j, ";") || t.is(j, "}")) {
        return false;
      }
      if (t.is(j, "default") && t.is(j - 1, "export")) {
        return true;
      }
      if (t.is(j, "exports") && t.is(j - 1, ".") && t.is(j - 2, "module")) {
        return true;
      }
    }
    return false;
  }

  private static String defaultTable(String orm, String cls) {
    return switch (orm) {
      case "typeorm" -> snake(cls);
      case "mongoose" -> plural(cls).toLowerCase(Locale.ROOT);
      default -> plural(cls);
    };
  }

  static String snake(String s) {
    return s.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
  }

  /** 영어 복수형(Mongoose·Sequelize 기본 규칙의 흔한 경우). */
  static String plural(String s) {
    String l = s.toLowerCase(Locale.ROOT);
    if (l.endsWith("s") || l.endsWith("data") || l.endsWith("people")) {
      return s;
    }
    if (l.endsWith("person")) {
      return s.substring(0, s.length() - 6)
          + (Character.isUpperCase(s.charAt(s.length() - 6)) ? "People" : "people");
    }
    if (l.matches(".*[^aeiou]y")) {
      return s.substring(0, s.length() - 1) + "ies";
    }
    if (l.matches(".*(x|ch|sh|z)")) {
      return s + "es";
    }
    return s + "s";
  }
}
