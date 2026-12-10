package io.github.drsmin.sysmri.lang.js;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code .js·.jsx·.ts·.tsx} 파일 하나를 읽은 구조(D-111). 파일 하나만 보고 만든다 — 다른 파일 참조는 {@link JsLinker} 가 푼다.
 */
final class JsModel {

  private JsModel() {}

  /**
   * import 바인딩 하나.
   *
   * @param source 모듈 지정자({@code ./a}·{@code @/lib/x}·{@code react})
   * @param local 이 파일에서 쓰는 이름(부수 효과 import·동적 import 면 null)
   * @param imported 가져온 이름({@code default}·{@code *}=이름공간·이름)
   * @param line 줄
   */
  record Import(String source, String local, String imported, int line) {}

  /**
   * 다시 내보내기({@code export {a as b} from './x'}·{@code export * from './x'}).
   *
   * @param source 모듈 지정자
   * @param imported 그 모듈 쪽 이름({@code *} = 전부)
   * @param exported 이 모듈에서 보이는 이름({@code *} = 같은 이름 전부)
   */
  record ReExport(String source, String imported, String exported) {}

  /**
   * 문자열 값 추정(URL·SQL). 모르는 조각은 {@code {}}.
   *
   * @param text 값
   * @param param 함수 인자에서 온 값이면 그 인자 자리(0부터), 아니면 -1
   */
  record Val(String text, int param) {
    static final Val UNKNOWN = new Val("{}", -1);

    /** 자리표시자({@code {}}·{@code {=이름}}) 말고 글자가 있나. */
    boolean known() {
      return !text.replaceAll("\\{[^{}]*\\}", "").isEmpty();
    }
  }

  /**
   * 호출·참조 하나.
   *
   * @param target 점으로 이은 이름({@code ItemsService.readItems}·{@code this.load}·{@code Foo})
   * @param line 줄
   * @param how {@code call}(호출)·{@code ref}(값으로 넘김)·{@code jsx}(컴포넌트로 그림)·{@code new}
   * @param args 앞 인자 몇 개의 문자열 값 추정(감싼 함수에 넘긴 URL 을 잇는 데 쓴다)
   * @param loop 반복 안이면 그 종류({@code for}·{@code map} 등), 아니면 null
   * @param verbs 인자가 객체 리터럴이면 그 {@code method} 값(대문자), 아니면 빈 값 — 인자 자리별
   */
  record Call(
      String target, int line, String how, List<Val> args, String loop, List<String> verbs) {
    Call {
      args = List.copyOf(args);
      verbs = List.copyOf(verbs);
    }

    Call(String target, int line, String how, List<Val> args, String loop) {
      this(target, line, how, args, loop, List.of());
    }
  }

  /**
   * 백엔드 HTTP 호출 하나.
   *
   * @param verb HTTP 메서드(모르면 null)
   * @param url 경로 추정(모르면 null)
   * @param line 줄
   * @param via 부른 방법({@code fetch}·{@code axios.get}·{@code client.get({url})} 등)
   * @param urlParam URL 이 이 함수 인자에서 오면 그 자리(감싼 함수), 아니면 -1
   * @param verbParam 메서드가 이 함수 인자에서 오면 그 자리, 아니면 -1
   * @param loop 반복 안이면 그 종류
   */
  record Http(
      String verb, String url, int line, String via, int urlParam, int verbParam, String loop) {}

  /**
   * SQL 실행 지점.
   *
   * @param text SQL(자리는 {@code :p})
   * @param line 줄
   * @param dynamic 문자열을 조립했나(태그 템플릿 {@code sql`…`} 은 바인드라 아니다)
   * @param via 부른 함수
   * @param loop 반복 안이면 그 종류
   */
  record Sql(String text, int line, boolean dynamic, String via, String loop) {}

  /**
   * ORM 조작({@code prisma.user.findMany()}·{@code this.userRepo.find()}·{@code
   * User.findById()}·{@code db.insert(users)}).
   *
   * @param model 모델 접근자 이름(받는 쪽 끝 마디, Prisma {@code user})
   * @param op 조작({@code findMany})
   * @param line 줄
   * @param loop 반복 안이면 그 종류
   * @param recv 모델을 가리키는 식(D-113): {@code this.userRepo}·{@code User}·{@code db.query.users}, 인자형은
   *     그 인자 이름
   */
  record Orm(String model, String op, int line, String loop, String recv) {}

  /**
   * ORM 모델 선언 하나(D-113): TypeORM {@code @Entity}·Mongoose {@code model('User',
   * s)}·{@code @Schema}·Drizzle {@code pgTable('users', …)}·Sequelize {@code define}·{@code
   * init}·{@code @Table}.
   *
   * @param name 코드에서 가리키는 이름(클래스·변수, 변수 없이 내보내면 모델 이름)
   * @param model ORM 모델 이름({@code @InjectModel('User')} 로 찾는다)
   * @param table 테이블·컬렉션 이름
   * @param lib {@code typeorm}·{@code mongoose}·{@code drizzle}·{@code sequelize}
   * @param line 줄
   * @param dflt 기본 내보내기({@code export default}·{@code module.exports =})인가
   */
  record OrmDef(String name, String model, String table, String lib, int line, boolean dflt) {}

  /**
   * 함수 본문을 읽은 결과.
   *
   * @param calls 호출·참조
   * @param https HTTP 호출
   * @param sqls SQL
   * @param orms ORM 조작
   * @param hooks 부른 훅 이름 → 횟수
   * @param jsx JSX 요소 수
   * @param useServer 본문 첫 줄이 {@code 'use server'}
   * @param verbs 본문이 비교하는 HTTP 메서드({@code req.method === 'POST'})
   * @param secrets 키처럼 보이는 문자열(가린 값)
   */
  record Body(
      List<Call> calls,
      List<Http> https,
      List<Sql> sqls,
      List<Orm> orms,
      Map<String, Integer> hooks,
      int jsx,
      boolean useServer,
      Set<String> verbs,
      List<Secret> secrets) {
    static final Body EMPTY =
        new Body(
            List.of(), List.of(), List.of(), List.of(), Map.of(), 0, false, Set.of(), List.of());
  }

  /**
   * 키처럼 보이는 문자열.
   *
   * @param name 받은 이름(변수·속성)
   * @param masked 가린 값
   * @param line 줄
   */
  record Secret(String name, String masked, int line) {}

  /**
   * 함수·메서드·컴포넌트.
   *
   * @param name 이름(이름 없는 기본 내보내기는 {@code default})
   * @param cls 속한 클래스·객체(없으면 null)
   * @param line 줄
   * @param exported 내보냈나
   * @param isDefault 기본 내보내기인가
   * @param params 인자 이름(구조 분해 등 이름 없는 자리는 {@code ?})
   * @param body 본문
   * @param lines 본문 줄 수
   */
  record Func(
      String name,
      String cls,
      int line,
      boolean exported,
      boolean isDefault,
      List<String> params,
      Body body,
      int lines) {
    Func {
      params = List.copyOf(params);
    }

    String qual() {
      return cls == null ? name : cls + "." + name;
    }
  }

  /**
   * 클래스나 메서드를 담은 객체 상수({@code export const Api = { get() {…} }}).
   *
   * @param name 이름
   * @param line 줄
   * @param exported 내보냈나
   * @param isDefault 기본 내보내기인가
   * @param base 상속({@code extends}) 이름(없으면 null)
   * @param object 객체 상수인가
   */
  record Cls(
      String name, int line, boolean exported, boolean isDefault, String base, boolean object) {}

  /**
   * 화면 라우트 선언(React Router {@code <Route path element>}·객체 {@code {path, element}}·TanStack {@code
   * createFileRoute('/x')({component})}).
   *
   * @param path 경로(자리 변수는 {@code {x}})
   * @param component 그리는 컴포넌트 이름(이 파일 기준), 지연 로딩이면 null
   * @param lazy 지연 로딩 모듈 지정자(없으면 null)
   * @param line 줄
   * @param via 선언 방식
   */
  record Route(String path, String component, String lazy, int line, String via) {}

  /**
   * Node 서버 라우트 등록 하나(D-112): Express·Koa·Fastify {@code app.get('/x', h)}, NestJS
   * {@code @Get(':id')}.
   *
   * @param verb HTTP 메서드(대문자, {@code ALL} 은 전부)
   * @param path 등록한 경로(붙이기 접두 전, NestJS 는 컨트롤러 경로를 이은 것)
   * @param receiver 받는 쪽 변수 이름(NestJS 는 컨트롤러 클래스 이름)
   * @param handler 처리 함수: 이 파일 이름 없는 함수({@code GET /x})·이름·{@code ctrl.list}·NestJS 메서드 이름
   * @param line 줄
   * @param via {@code node}·{@code nest}
   */
  record SrvRoute(
      String verb, String path, String receiver, String handler, int line, String via) {}

  /**
   * 라우터 붙이기(D-112): {@code app.use('/api', users)}·{@code fastify.register(p, {prefix})}·Koa {@code
   * new Router({prefix})}(대상 {@code self})·NestJS {@code setGlobalPrefix}(대상 {@code nest:global}).
   *
   * @param receiver 붙이는 쪽 변수
   * @param path 접두 경로
   * @param target 붙는 것: 이름·{@code require:<지정자>}·{@code self}·{@code nest:global}
   * @param line 줄
   */
  record Mount(String receiver, String path, String target, int line) {}
}
