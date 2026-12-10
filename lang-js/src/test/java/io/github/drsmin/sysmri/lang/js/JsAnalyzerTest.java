package io.github.drsmin.sysmri.lang.js;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

class JsAnalyzerTest {

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JsAnalyzer.Parsed> p = new JsAnalyzer().pipeline();
    List<JsAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(p.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return p.link(parsed);
  }

  private static List<String> edges(LanguageAnalyzer.Result r, EdgeKind kind) {
    return r.edges().stream()
        .filter(e -> e.kind() == kind)
        .map(e -> e.from() + " -> " + e.to())
        .toList();
  }

  private static CodeNode node(LanguageAnalyzer.Result r, String id) {
    return r.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
  }

  private static CodeEdge edge(LanguageAnalyzer.Result r, String from, String to) {
    return r.edges().stream()
        .filter(e -> e.from().equals(from) && e.to().equals(to))
        .findFirst()
        .orElseThrow();
  }

  private static final String PKG = "{\"name\":\"web\",\"dependencies\":{\"react\":\"18.2.0\"}}";

  @Test
  void ServiceLoader_로_찾히고_소스와_설정_파일을_맡는다() {
    boolean found =
        ServiceLoader.load(LanguageAnalyzer.class).stream()
            .anyMatch(p -> p.type() == JsAnalyzer.class);
    assertThat(found).isTrue();
    JsAnalyzer a = new JsAnalyzer();
    assertThat(a.supports(Path.of("src/App.tsx"))).isTrue();
    assertThat(a.supports(Path.of("src/util/api.js"))).isTrue();
    assertThat(a.supports(Path.of("package.json"))).isTrue();
    assertThat(a.supports(Path.of("pnpm-lock.yaml"))).isTrue();
    assertThat(a.supports(Path.of("tsconfig.json"))).isTrue();
    assertThat(a.supports(Path.of("prisma/schema.prisma"))).isTrue();
    assertThat(a.supports(Path.of("src/App.test.tsx"))).isFalse();
    assertThat(a.supports(Path.of("src/types.d.ts"))).isFalse();
    assertThat(a.supports(Path.of("static/js/jquery.min.js"))).isFalse();
    assertThat(a.supports(Path.of("dist/main.js"))).isFalse();
  }

  @Test
  void 토크나이저는_JSX_글자_정규식_템플릿을_가른다() {
    List<JsToken> t =
        JsLexer.lex(
            "const a = x / 2 / y; const r = /it's/g;\n"
                + "const v = <p className=\"c\">Don't {n > 1 ? <b>many</b> : 'one'}</p>;\n"
                + "const u = `/api/${id}/x`; const g = useState<string>('');",
            true);
    List<String> kinds = t.stream().map(k -> k.kind() + ":" + k.text()).toList();
    assertThat(kinds)
        .contains(
            "REGEX:/it's/g",
            "JSX_OPEN:p",
            "JSX_ATTR:className",
            "JSX_OPEN:b",
            "TEMPLATE:/api/{id}/x",
            "STRING:one");
    assertThat(kinds).doesNotContain("STRING:t {n > 1 ? ");
    // 깨진 입력에도 예외 없이 읽은 데까지
    assertThat(JsLexer.lex("const s = 'unterminated\n<div attr={", true)).isNotEmpty();
  }

  @Test
  void import_그래프와_컴포넌트_훅_호출을_잇는다() {
    var r =
        analyze(
            "package.json",
            PKG,
            "tsconfig.json",
            "{ \"compilerOptions\": { \"baseUrl\": \".\", \"paths\": {"
                + " \"@/*\": [\"src/*\"] } } // 주석\n}",
            "src/hooks/useItems.ts",
            "import { ItemsApi } from '@/api'\n"
                + "export function useItems() {\n  const [s, set] = useState(0)\n"
                + "  return ItemsApi.list()\n}\n",
            "src/api/index.ts",
            "export * from './items'\n",
            "src/api/items.ts",
            "export const ItemsApi = {\n  list: () => fetch('/api/items'),\n"
                + "  get(id: string) { return fetch(`/api/items/${id}`) },\n}\n",
            "src/components/List.tsx",
            "import { useItems } from '../hooks/useItems'\nimport Row from './Row'\n"
                + "export default function List() {\n  const items = useItems()\n"
                + "  return <ul>{items.map(i => <Row key={i.id} item={i} />)}</ul>\n}\n",
            "src/components/Row.tsx",
            "const Row = ({ item }) => <li>{item.name}</li>\nexport default Row\n");
    assertThat(edges(r, EdgeKind.DEPENDS_ON))
        .contains(
            "file:src/components/List.tsx -> file:src/hooks/useItems.ts",
            "file:src/hooks/useItems.ts -> file:src/api/index.ts");
    assertThat(edges(r, EdgeKind.CALLS))
        .contains(
            "js:src/components/List#List -> js:src/hooks/useItems#useItems",
            "js:src/components/List#List -> js:src/components/Row#Row",
            "js:src/hooks/useItems#useItems -> js:src/api/items#ItemsApi.list");
    assertThat(edge(r, "js:src/components/List#List", "js:src/components/Row#Row").attributes())
        .containsEntry("js.call", "jsx")
        .containsEntry("loop", "map");
    assertThat(node(r, "js:src/components/List#List").attributes())
        .containsEntry("js.kind", "component");
    assertThat(node(r, "js:src/hooks/useItems#useItems").attributes())
        .containsEntry("js.kind", "hook")
        .containsEntry("js.hooks", "useState×1");
    assertThat(node(r, "js:src/api/items#ItemsApi.list").attributes())
        .containsEntry("http.calls", "GET /api/items @2");
    assertThat(node(r, "js:src/api/items#ItemsApi.get").attributes())
        .containsEntry("http.calls", "GET /api/items/{} @3");
  }

  @Test
  void Next_App_Router_화면_Route_Handler_서버_액션과_SQL() {
    var r =
        analyze(
            "package.json",
            "{\"dependencies\":{\"next\":\"15.1.0\",\"postgres\":\"^3\"}}",
            "app/(dash)/invoices/[id]/page.tsx",
            "import { fetchInvoice } from '@/app/lib/data'\n"
                + "export default async function Page({ params }) {\n"
                + "  const inv = await fetchInvoice(params.id)\n  return <div>{inv.id}</div>\n}\n",
            "app/lib/data.ts",
            "import postgres from 'postgres'\nconst sql = postgres(process.env.URL!)\n"
                + "export async function fetchInvoice(id: string) {\n"
                + "  const d = await sql<Inv[]>`SELECT * FROM invoices WHERE id = ${id}`\n"
                + "  return d[0]\n}\n",
            "app/api/invoices/route.ts",
            "export async function GET() { return Response.json([]) }\n"
                + "export async function POST(req: Request) {\n"
                + "  await db.query('INSERT INTO invoices (id) VALUES ($1)', [1])\n}\n",
            "app/lib/actions.ts",
            "'use server'\nexport async function deleteInvoice(id: string) {\n"
                + "  await sql`DELETE FROM invoices WHERE id = ${id}`\n}\n",
            "tsconfig.json",
            "{\"compilerOptions\":{\"paths\":{\"@/*\":[\"./*\"]}}}",
            "app/_private/page.tsx",
            "export default function P() { return <a/> }\n");
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains(
            "page:/invoices/{id} -> js:app/(dash)/invoices/[id]/page#Page",
            "api:/api/invoices#GET -> js:app/api/invoices/route#GET",
            "api:/api/invoices#POST -> js:app/api/invoices/route#POST",
            "action:app/lib/actions#deleteInvoice -> js:app/lib/actions#deleteInvoice");
    assertThat(node(r, "api:/api/invoices#POST").attributes())
        .containsEntry("entry.type", "api")
        .containsEntry("web.path", "/api/invoices")
        .containsEntry("http.verbs", "POST");
    assertThat(edges(r, EdgeKind.CALLS))
        .contains("js:app/(dash)/invoices/[id]/page#Page -> js:app/lib/data#fetchInvoice");
    assertThat(edges(r, EdgeKind.READS))
        .contains("sql:app/lib/data#fetchInvoice@4 -> table:INVOICES");
    assertThat(edges(r, EdgeKind.WRITES))
        .contains(
            "sql:app/api/invoices/route#POST@3 -> table:INVOICES",
            "sql:app/lib/actions#deleteInvoice@3 -> table:INVOICES");
    assertThat(r.nodes().stream().filter(n -> n.kind() == NodeKind.ENTRYPOINT).map(CodeNode::id))
        .noneMatch(id -> id.contains("_private") || id.equals("page:/"));
  }

  @Test
  void Next_가_아니면_pages_폴더를_화면으로_보지_않는다() {
    var pages = "export default function Home() { return <div/> }\n";
    var withNext =
        analyze(
            "package.json",
            "{\"dependencies\":{\"next\":\"14.2.0\"}}",
            "pages/index.tsx",
            pages,
            "pages/api/users/[id].ts",
            "export default function handler(req, res) { if (req.method === 'DELETE') {} }\n");
    assertThat(edges(withNext, EdgeKind.ROUTES_TO))
        .contains(
            "page:/ -> js:pages/index#Home",
            "api:/api/users/{id} -> js:pages/api/users/[id]#handler");
    assertThat(node(withNext, "api:/api/users/{id}").attributes())
        .containsEntry("http.verbs", "DELETE");
    var plain = analyze("package.json", PKG, "src/pages/index.tsx", pages);
    assertThat(plain.nodes().stream().filter(n -> n.kind() == NodeKind.ENTRYPOINT)).isEmpty();
  }

  @Test
  void React_Router_JSX_객체_TanStack_라우트() {
    var r =
        analyze(
            "package.json",
            PKG,
            "src/App.jsx",
            "import Home from './Home'\nimport Owner from './Owner'\n"
                + "export default () => (<Routes>\n  <Route path=\"/owners\" element={<Layout/>}>\n"
                + "    <Route path=\":ownerId\" element={<Owner/>} />\n  </Route>\n"
                + "  <Route path='/' render={(p) => <Home {...p} />} />\n</Routes>)\n"
                + "function Layout() { return <div/> }\n",
            "src/Home.jsx",
            "export default function Home() { return <h1/> }\n",
            "src/Owner.jsx",
            "export default function Owner() { return <h1/> }\n",
            "src/router.tsx",
            "import Vets from './Vets'\nexport const router = createBrowserRouter([\n"
                + "  { path: '/vets', element: <Vets />, children: [ { path: 'new', lazy: () => import('./Owner') } ] },\n])\n",
            "src/Vets.tsx",
            "export default function Vets() { return <p/> }\n",
            "src/routes/_layout/items.$id.tsx",
            "export const Route = createFileRoute('/_layout/items/$id')({ component: Item })\n"
                + "function Item() { return <div/> }\n",
            "src/routes/_layout.tsx",
            "export const Route = createFileRoute('/_layout')({ component: Shell })\n"
                + "function Shell() { return <div/> }\n");
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains(
            "page:/owners -> js:src/App#Layout",
            "page:/owners/{ownerId} -> js:src/Owner#Owner",
            "page:/ -> js:src/Home#Home",
            "page:/vets -> js:src/Vets#Vets",
            "page:/vets/new -> js:src/Owner#Owner",
            "page:/items/{id} -> js:src/routes/_layout/items.$id#Item");
    assertThat(edges(r, EdgeKind.ROUTES_TO)).noneMatch(e -> e.contains("Shell"));
  }

  @Test
  void 감싼_함수와_다른_파일_상수를_따라_URL을_찾는다() {
    var r =
        analyze(
            "package.json",
            PKG,
            "src/constants.js",
            "export const API_BASE_URL = process.env.X || 'http://localhost:8080/api';\n",
            "src/util/api.js",
            "import { API_BASE_URL } from '../constants'\n"
                + "const request = (options) => fetch(options.url, options).then(r => r.json())\n"
                + "export function getPolls(page) {\n"
                + "  return request({ url: API_BASE_URL + '/polls?page=' + page, method: 'GET' })\n}\n"
                + "export function vote(d) {\n"
                + "  return request({ url: API_BASE_URL + '/polls/' + d.id + '/votes', method: 'POST' })\n}\n",
            "src/util/http.ts",
            "const http = axios.create({ baseURL: '/api' })\n"
                + "export const submit = (method: string, path: string, body: any) =>\n"
                + "  fetch(url(path), { method: method, body })\n"
                + "export function save(o: any) {\n"
                + "  const u = o.isNew ? 'api/owners' : 'api/owners/' + o.id\n"
                + "  return submit(o.isNew ? 'POST' : 'PUT', u, o)\n}\n"
                + "export async function load(id: string) { return http.get(`/owners/${id}`) }\n");
    assertThat(node(r, "js:src/util/api#getPolls").attributes())
        .containsEntry("http.calls", "GET /api/polls @4");
    assertThat(node(r, "js:src/util/api#vote").attributes())
        .containsEntry("http.calls", "POST /api/polls/{}/votes @7");
    assertThat(node(r, "js:src/util/http#save").attributes())
        .containsEntry("http.calls", "POST /api/owners @6");
    assertThat(node(r, "js:src/util/http#load").attributes())
        .containsEntry("http.calls", "GET /owners/{} @8");
  }

  @Test
  void URL_만드는_화살표_함수와_감싼_함수의_틀을_부르는_쪽_글자로_채운다() {
    var r =
        analyze(
            "package.json",
            PKG,
            "src/game/cloud.ts",
            "const api = (path: string) => `${process.env.NEXT_PUBLIC_BASE_PATH ?? ''}/api/${path}`;\n"
                + "async function post(path: string, body: unknown) {\n"
                + "  return fetch(api(path), { method: 'POST', body: JSON.stringify(body) })\n}\n"
                + "export async function claim(code: string) { return post('save/claim', { code }) }\n"
                + "export async function me() { return fetch(api('auth/me')) }\n"
                + "export async function item(id: string) { return fetch(`/api/items/${id}`) }\n"
                + "export async function five() { return item(5) }\n");
    assertThat(node(r, "js:src/game/cloud#claim").attributes())
        .containsEntry("http.calls", "POST /api/save/claim @5");
    assertThat(node(r, "js:src/game/cloud#me").attributes())
        .containsEntry("http.calls", "GET /api/auth/me @6");
    assertThat(node(r, "js:src/game/cloud#five").attributes())
        .containsEntry("http.calls", "GET /api/items/{} @8");
    assertThat(node(r, "js:src/game/cloud#post").attributes()).doesNotContainKey("http.calls");
  }

  @Test
  void 한_저장소의_두_앱이_같은_경로와_함수_이름이면_앱_폴더로_가른다() {
    var r =
        analyze(
            "apps/web/package.json",
            "{\"name\":\"web\",\"dependencies\":{\"next\":\"15.0.0\"}}",
            "apps/admin/package.json",
            "{\"name\":\"admin\",\"dependencies\":{\"next\":\"15.0.0\"}}",
            "apps/web/src/app/page.tsx",
            "export default function Page() { return <div/> }\n",
            "apps/admin/src/app/page.tsx",
            "export default function Page() { return <div/> }\n");
    assertThat(edges(r, EdgeKind.ROUTES_TO))
        .contains(
            "page:/#Page -> js:apps/web/src/app/page#Page",
            "page:/#Page@apps/admin -> js:apps/admin/src/app/page#Page");
  }

  @Test
  void Prisma_모델과_조작을_테이블로_잇는다() {
    var r =
        analyze(
            "package.json",
            PKG,
            "prisma/schema.prisma",
            "model User {\n  id Int @id\n  @@map(\"users\")\n}\nmodel Post {\n  id Int @id\n}\n",
            "src/repo.ts",
            "export async function save(p) {\n  const u = await prisma.user.findUnique({ where: {} })\n"
                + "  return db.post.create({ data: p })\n}\n");
    assertThat(edges(r, EdgeKind.EXECUTES))
        .contains(
            "js:src/repo#save -> orm:src/repo#save@2:User",
            "js:src/repo#save -> orm:src/repo#save@3:Post");
    assertThat(edges(r, EdgeKind.READS)).contains("orm:src/repo#save@2:User -> table:USERS");
    assertThat(edges(r, EdgeKind.WRITES)).contains("orm:src/repo#save@3:Post -> table:POST");
  }

  @Test
  void package_json과_잠금_파일에서_npm_좌표_버전_Node_버전() {
    var r =
        analyze(
            "package.json",
            "{\n  \"dependencies\": {\n    \"next\": \"^14.1.0\",\n    \"react\": \"18.2.0\"\n  },\n"
                + "  \"engines\": { \"node\": \">=18.17.0\" }\n}\n",
            "package-lock.json",
            "{\"lockfileVersion\":3,\"packages\":{\"\":{},\"node_modules/next\":{\"version\":\"14.1.0\"},"
                + "\"node_modules/a/node_modules/@scope/b\":{\"version\":\"1.0.0\"}}}",
            "yarn.lock",
            "\"lodash@^4.17.0\", lodash@^4.17.20:\n  version \"4.17.21\"\n",
            "pnpm-lock.yaml",
            "lockfileVersion: '9.0'\npackages:\n  '@babel/core@7.22.0':\n    resolution: {}\n"
                + "  react-dom@18.2.0(react@18.2.0):\n    x: 1\n",
            ".nvmrc",
            "v20.11.0\n",
            "src/main.tsx",
            "import ReactDOM from 'react-dom'\nReactDOM.render(<App/>, root)\n");
    List<String> facts =
        r.nodes().stream()
            .filter(n -> n.attributes().containsKey(TechStack.NAME))
            .map(
                n ->
                    n.attributes().get(TechStack.NAME)
                        + "@"
                        + n.attributes().get(TechStack.VERSION)
                        + " "
                        + n.attributes().getOrDefault(TechStack.COORD, ""))
            .toList();
    assertThat(facts)
        .contains(
            "Next.js@- npm:next",
            "React@18.2.0 npm:react",
            "Next.js@14.1.0 npm:next",
            "@scope/b@1.0.0 npm:@scope/b",
            "lodash@4.17.21 npm:lodash",
            "@babel/core@7.22.0 npm:@babel/core",
            "React@18.2.0 npm:react-dom",
            "Node.js@18.17 ",
            "Node.js@20.11 ",
            "React 코드 수준@17 ");
  }

  @Test
  void 패키지_json_없는_레거시_js는_그래프에_넣지_않는다() {
    var r = analyze("src/main/webapp/js/app.js", "function go() { $.ajax({ url: '/a.do' }) }\n");
    // 코드 보안 점검 표식(sast-scan:)은 훑은 파일 수만 남긴다
    assertThat(r.nodes()).filteredOn(n -> !n.id().startsWith("sast-scan:")).isEmpty();
  }
}
