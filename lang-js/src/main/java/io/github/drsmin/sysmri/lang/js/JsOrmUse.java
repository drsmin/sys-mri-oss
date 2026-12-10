package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Orm;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 함수 본문 하나의 ORM 조작 자리(D-113). 무엇이 모델인지는 모른다 — 받는 쪽 식만 적고 연결 단계({@link JsSql})가 모델 선언에 맞춰 본다. 그래서
 * {@code xs.find(…)} 같은 배열 메서드도 여기서는 후보로 남고, 모델로 풀리지 않으면 버려진다.
 *
 * <ul>
 *   <li>받는 쪽 형: {@code this.userRepo.find()}·{@code User.findById()}·{@code
 *       db.query.users.findMany()}· {@code db.User.findAll()}
 *   <li>인자 형: Drizzle {@code db.insert(users)}·{@code .from(users)}·TypeORM {@code
 *       manager.save(User, x)}· {@code getRepository(User).find()}
 *   <li>지역 별칭: {@code const repo = getRepository(User)}·{@code const user = await
 *       User.findById(id)} 다음 {@code user.save()}·{@code const qb =
 *       this.repo.createQueryBuilder('u')} 다음 {@code qb.getMany()}
 * </ul>
 */
final class JsOrmUse {

  private static final Set<String> READS =
      Set.of(
          "find",
          "findOne",
          "findOneBy",
          "findBy",
          "findAndCount",
          "findAndCountBy",
          "findOneOrFail",
          "findOneByOrFail",
          "findById",
          "findByIds",
          "findAll",
          "findByPk",
          "findAndCountAll",
          "findMany",
          "findFirst",
          "findUnique",
          "findUniqueOrThrow",
          "findFirstOrThrow",
          "count",
          "countBy",
          "countDocuments",
          "estimatedDocumentCount",
          "exists",
          "existsBy",
          "aggregate",
          "distinct",
          "sum",
          "max",
          "min",
          "average",
          "maximum",
          "minimum",
          "groupBy",
          "createQueryBuilder",
          "getOne",
          "getMany",
          "getRawOne",
          "getRawMany",
          "getCount",
          "getManyAndCount",
          "getOneOrFail",
          "preload",
          "from",
          "join",
          "leftJoin",
          "rightJoin",
          "innerJoin",
          "fullJoin");

  private static final Set<String> CREATES =
      Set.of(
          "create",
          "insert",
          "insertMany",
          "bulkCreate",
          "into",
          "createMany",
          "createManyAndReturn");

  private static final Set<String> UPDATES =
      Set.of(
          "update",
          "updateOne",
          "updateMany",
          "findOneAndUpdate",
          "findByIdAndUpdate",
          "findOneAndReplace",
          "replaceOne",
          "increment",
          "decrement",
          "restore",
          "softDelete",
          "softRemove",
          "recover");

  private static final Set<String> DELETES =
      Set.of(
          "delete",
          "deleteOne",
          "deleteMany",
          "remove",
          "destroy",
          "clear",
          "truncate",
          "findOneAndDelete",
          "findByIdAndDelete",
          "findOneAndRemove",
          "findByIdAndRemove");

  private static final Set<String> BOTH = Set.of("save", "upsert", "bulkWrite", "findOrCreate");

  /** 인자가 모델인 조작(Drizzle·TypeORM 질의 빌더). */
  private static final Set<String> ARG_OPS =
      Set.of(
          "insert",
          "update",
          "delete",
          "from",
          "into",
          "join",
          "leftJoin",
          "rightJoin",
          "innerJoin",
          "fullJoin");

  private final JsToks t;
  private final Map<String, String> alias = new HashMap<>();

  JsOrmUse(JsToks t) {
    this.t = t;
  }

  static boolean op(String w) {
    return READS.contains(w)
        || CREATES.contains(w)
        || UPDATES.contains(w)
        || DELETES.contains(w)
        || BOTH.contains(w);
  }

  /** 조작 → CRUD. */
  static String crud(String op) {
    if (BOTH.contains(op)) {
      return op.equals("findOrCreate") ? "CR" : "CU";
    }
    if (CREATES.contains(op)) {
      return "C";
    }
    if (UPDATES.contains(op)) {
      return "U";
    }
    return DELETES.contains(op) ? "D" : "R";
  }

  /** 지역 선언 {@code const name = <a…b>}: 오른쪽이 모델을 가리키면 별칭으로 기억한다. */
  void local(String name, int a, int b) {
    int k = t.is(a, "await") ? a + 1 : a;
    String target = t.is(k, "new") ? created(k) : null;
    if (target == null) {
      target = getter(k, b);
    }
    if (target == null) {
      target = opChain(k, b);
    }
    if (target != null) {
      alias.put(name, target);
    }
  }

  /** {@code new X(…)}·{@code new this.model(…)} → {@code X}·{@code this.model}. */
  private String created(int k) {
    if (t.at(k + 1) == null || !t.at(k + 1).ident()) {
      return null;
    }
    StringBuilder n = new StringBuilder(t.at(k + 1).text());
    for (int j = k + 2; t.is(j, ".") && t.at(j + 1) != null && t.at(j + 1).ident(); j += 2) {
      n.append('.').append(t.at(j + 1).text());
    }
    return n.toString();
  }

  /** [k, b) 안의 {@code getRepository(User)} → {@code User}. */
  private String getter(int k, int b) {
    for (int j = k; j < b; j++) {
      if (t.at(j).ident() && JsOrmScan.REPO_GETTERS.contains(t.at(j).text()) && t.is(j + 1, "(")) {
        String arg = single(new int[] {j + 2, t.close(j + 1)});
        if (arg != null) {
          return arg;
        }
      }
    }
    return null;
  }

  /** {@code User.findById(…)}·{@code this.repo.createQueryBuilder(…)} → 받는 쪽. */
  private String opChain(int k, int b) {
    List<String> segs = new ArrayList<>();
    int j = k;
    while (j < b && t.at(j).ident() && !t.is(j, "(")) {
      segs.add(t.at(j).text());
      j = t.is(j + 1, ".") || t.is(j + 1, "?.") ? j + 2 : j + 1;
    }
    if (segs.size() >= 2 && t.is(j, "(") && op(segs.get(segs.size() - 1))) {
      return recv(segs.subList(0, segs.size() - 1));
    }
    return null;
  }

  /** 호출 자리 하나. {@code close} 는 인자 괄호의 닫는 자리. */
  void call(List<String> segs, List<int[]> args, int close, int line, String lp, List<Orm> out) {
    String last = segs.get(segs.size() - 1);
    if (segs.size() >= 2 && op(last)) {
      String r = recv(segs.subList(0, segs.size() - 1));
      out.add(new Orm(segs.get(segs.size() - 2), last, line, lp, r));
    }
    String arg = args.isEmpty() ? null : single(args.get(0));
    if (arg == null) {
      return;
    }
    String op = JsOrmScan.REPO_GETTERS.contains(last) ? chained(close) : argOp(segs, last, arg);
    if (op != null) {
      out.add(new Orm(arg, op, line, lp, arg));
    }
  }

  /** {@code getRepository(User).find()} 의 {@code find}. */
  private String chained(int close) {
    int dot = close + 1;
    JsToken n = t.at(dot + 1);
    boolean member = t.is(dot, ".") || t.is(dot, "?.");
    return member && n != null && op(n.text()) ? n.text() : null;
  }

  /** 인자가 모델인 조작: Drizzle {@code db.insert(users)}·TypeORM {@code manager.save(User, x)}. */
  private static String argOp(List<String> segs, String last, String arg) {
    boolean entityArg = op(last) && segs.size() >= 2 && Character.isUpperCase(arg.charAt(0));
    return ARG_OPS.contains(last) || entityArg ? last : null;
  }

  /** 받는 쪽 마디를 잇되 첫 마디가 별칭이면 바꾼다. */
  private String recv(List<String> segs) {
    String head = alias.get(segs.get(0));
    List<String> s = new ArrayList<>(segs);
    if (head != null) {
      s.set(0, head);
    }
    return String.join(".", s);
  }

  /** 인자가 낱말 하나뿐이면 그 낱말. */
  private String single(int[] a) {
    return a[1] - a[0] == 1 && t.at(a[0]).ident() ? t.at(a[0]).text() : null;
  }
}
