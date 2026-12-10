package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Body;
import io.github.drsmin.sysmri.lang.js.JsModel.Cls;
import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import io.github.drsmin.sysmri.lang.js.JsModel.Mount;
import io.github.drsmin.sysmri.lang.js.JsModel.ReExport;
import io.github.drsmin.sysmri.lang.js.JsModel.Route;
import io.github.drsmin.sysmri.lang.js.JsModel.SrvRoute;
import java.util.List;
import java.util.Map;

/**
 * 소스 파일 하나의 해석 결과(D-111).
 *
 * @param path 분석 루트 기준 경로
 * @param module 확장자 뗀 경로(노드 id 에 쓴다)
 * @param directive 파일 첫 줄 지시문({@code use client}·{@code use server}, 없으면 빈 값)
 * @param imports import·require
 * @param reexports 다시 내보내기
 * @param exports 이 파일 이름 → 내보낸 이름들({@code export {a as b}}·{@code export default a})
 * @param funcs 함수·메서드(원문 순)
 * @param classes 클래스·메서드 객체
 * @param routes 화면 라우트 선언
 * @param consts 모듈 수준 문자열 상수
 * @param module0 모듈 수준 코드(함수 밖 호출·HTTP)
 * @param level React·Next 코드 수준 근거 낱말 → 첫 줄({@code ReactDOM.render}·{@code createRoot} 등)
 * @param lines 줄 수
 * @param server Node 서버 라우트 등록(D-112)
 * @param mounts 라우터 붙이기(D-112)
 * @param ormDefs ORM 모델 선언(D-113)
 * @param ormRefs 저장소·모델을 담은 이름 → 모델 이름(D-113): {@code 클래스.속성}({@code @InjectRepository(User)})·모듈
 *     변수({@code getRepository(User)}). 문자열 모델 이름은 {@code 'User'}
 * @param props 클래스 속성 → 타입 이름({@code 클래스.속성}, NestJS 생성자 주입·필드)
 * @param agents LangChain.js·LangGraph.js 에이전트 선언(D-116)
 */
record JsFile(
    String path,
    String module,
    String directive,
    List<Import> imports,
    List<ReExport> reexports,
    Map<String, List<String>> exports,
    List<Func> funcs,
    List<Cls> classes,
    List<Route> routes,
    Map<String, String> consts,
    Body module0,
    Map<String, Integer> level,
    int lines,
    List<SrvRoute> server,
    List<Mount> mounts,
    List<JsModel.OrmDef> ormDefs,
    Map<String, String> ormRefs,
    Map<String, String> props,
    JsAgentScan.Decls agents) {

  JsFile {
    imports = List.copyOf(imports);
    reexports = List.copyOf(reexports);
    exports = Map.copyOf(exports);
    funcs = List.copyOf(funcs);
    classes = List.copyOf(classes);
    routes = List.copyOf(routes);
    consts = Map.copyOf(consts);
    level = Map.copyOf(level);
    server = List.copyOf(server);
    mounts = List.copyOf(mounts);
    ormDefs = List.copyOf(ormDefs);
    ormRefs = Map.copyOf(ormRefs);
    props = Map.copyOf(props);
  }

  /** 파일 이름(확장자 포함). */
  String fileName() {
    return path.substring(path.lastIndexOf('/') + 1);
  }
}
