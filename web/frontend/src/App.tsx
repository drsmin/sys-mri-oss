import { tr } from "./i18n";
import { LangTheme } from "./components/LangTheme";
import { useCallback, useEffect, useState } from "react";
import {
  api,
  chooseSystem,
  LOGIN_EVENT,
  logout,
  me as loadMe,
  selectedSystem,
  systems as loadSystems,
  type Me,
  type Status,
  type Systems,
} from "./api";
import { SourcePanel } from "./components/SourcePanel";
import { href, useRoute, type View } from "./router";
import { LauncherContext, SourceProvider, useLoad } from "./ui";
import { Branches } from "./views/Branches";
import { Run } from "./views/Run";
import { launchState } from "./launch";
import { Flow } from "./views/Flow";
import { Crud } from "./views/Crud";
import { Difficulty } from "./views/Difficulty";
import { Impact } from "./views/Impact";
import { Login } from "./views/Login";
import { Report } from "./views/Report";
import { Review } from "./views/Review";
import { Search } from "./views/Search";
import { SnapshotDiffView } from "./views/SnapshotDiff";
import { SizeView } from "./views/Size";
import { ContribView } from "./views/Contrib";
import { Summary } from "./views/Summary";
import { Vulns } from "./views/Vulns";
import { AgentWork } from "./views/AgentWork";
import { FINDING_KINDS, FindingsView, findingKind } from "./views/Findings";

type Tab = { view: View; label: string };
type NavItem = Tab | { label: string; title: string; items: Tab[] };

/** 탭이 늘어 묶음 메뉴로(D-131 점검, D-146 구조·현대화·이력). 메뉴 줄이 화면마다 줄바꿈돼 머리 높이가 바뀌지 않게. */
export const NAV: NavItem[] = [
  { view: "summary", label: tr("시스템 요약") },
  {
    label: tr("구조"),
    title: tr("업무 흐름·영향도·변경 영향·CRUD — 코드가 어떻게 이어지는지"),
    items: [
      { view: "flow", label: tr("업무 흐름 맵") },
      { view: "impact", label: tr("영향도") },
      { view: "report", label: tr("변경 영향 리포트") },
      { view: "crud", label: tr("CRUD 매트릭스") },
    ],
  },
  {
    label: tr("점검"),
    title: tr("취약점·코드 보안·개인정보·SQL 튜닝·배치·인프라·품질 소견"),
    items: [{ view: "vulns", label: tr("취약점(CVE)") }, ...FINDING_KINDS.map((k) => ({ view: k.view, label: k.label }))],
  },
  {
    label: tr("현대화"),
    title: tr("현대화 난이도·패턴 검토·시스템 규모·코드 에이전트에게 줄 지침과 작업"),
    items: [
      { view: "difficulty", label: tr("현대화 난이도") },
      { view: "review", label: tr("패턴 검토") },
      { view: "size", label: tr("시스템 규모") },
      { view: "agent", label: tr("에이전트 작업") },
    ],
  },
  {
    label: tr("이력"),
    title: tr("기여도·스냅샷 비교·브랜치 분석 — 형상 이력과 회차"),
    items: [
      { view: "contrib", label: tr("기여도·담당") },
      { view: "diff", label: tr("스냅샷 비교") },
      { view: "branches", label: tr("브랜치 분석") },
    ],
  },
  { view: "search", label: tr("검색") },
];

/** 실행 화면(D-139) — sysmri ui 로 띄웠을 때만 맨 앞에. */
const RUN_TAB: Tab = { view: "run", label: tr("새 분석") };

/** 묶음 메뉴: 고른 화면이 안에 있으면 "점검 · 코드 보안" 처럼 보이고 강조된다. 고르면 닫힌다. */
function NavGroup({ group, view }: { group: Extract<NavItem, { items: Tab[] }>; view: View }) {
  const cur = group.items.find((t) => t.view === view);
  return (
    <details className={`nav-group ${cur ? "active" : ""}`}>
      <summary title={group.title}>
        {group.label}
        {cur && <span className="nav-cur"> · {cur.label}</span>} ▾
      </summary>
      <div className="nav-menu">
        {group.items.map((t) => (
          <a key={t.view} href={href(t.view)} className={t.view === view ? "active" : undefined}>
            {t.label}
          </a>
        ))}
      </div>
    </details>
  );
}

/** 로그인을 켰으면(D-090) 들어오기 전에 로그인 칸, 꺼져 있으면 바로 화면. */
export function App() {
  const [me, setMe] = useState<Me | null>(null);
  const [systems, setSystems] = useState<Systems | null>(null);
  const [launcher, setLauncher] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const check = useCallback(() => {
    loadMe().then(
      async (m) => {
        // 여러 시스템(D-091): 고른 시스템을 볼 수 없으면 서버 기본으로 되돌리고 나서 화면을 그린다
        const s = m.auth === "on" && !m.user ? null : await loadSystems().catch(() => null);
        // 실행 화면(D-139, sysmri ui)으로 띄웠으면 "새 분석" 탭을 보이고, 분석한 것이 없으면 그 화면만
        setLauncher(await launchState().then((l) => l.enabled, () => false));
        const picked = selectedSystem();
        if (s && picked && !s.systems.some((x) => x.id === picked)) chooseSystem(undefined);
        setSystems(s);
        setMe(m);
        setError(null);
      },
      (e: Error) => setError(e.message),
    );
  }, []);
  useEffect(() => {
    check();
    window.addEventListener(LOGIN_EVENT, check);
    return () => window.removeEventListener(LOGIN_EVENT, check);
  }, [check]);
  if (error) return <div className="notice error">{error}</div>;
  if (!me) return <div className="notice">{tr("불러오는 중…")}</div>;
  if (me.auth === "on" && !me.user) return <Login me={me} onDone={check} />;
  const out = async () => {
    await logout();
    check();
  };
  return <Main key={me.user ?? ""} me={me} systems={systems} launcher={launcher} onLogout={out} />;
}

/** 고른 시스템을 바꾸면 주소에 ?system= 을 적고 다시 불러온다(화면마다 담아 둔 결과를 버리게). */
function switchSystem(id: string) {
  chooseSystem(id);
  const u = new URL(window.location.href);
  u.searchParams.set("system", id);
  window.location.assign(u.toString());
}

/** 고르개에 보일 값: 고른 것이 목록에 있으면 그것(브랜치 스냅샷 <시스템>@<스냅샷> 은 status.system 이 앞 시스템이다), 아니면 서버가 답한 시스템. */
function pickerValue(systems: Systems, served?: string): string | undefined {
  const picked = selectedSystem();
  return picked && systems.systems.some((x) => x.id === picked) ? picked : served ?? picked;
}

function SystemPicker({ systems, current }: { systems: Systems; current?: string }) {
  if (systems.systems.length < 2) return null;
  const value = current ?? systems.default ?? systems.systems[0].id;
  return (
    <label className="system-picker" title={tr("시스템(스냅샷 DB)을 고른다 — 주소의 ?system= 으로도 연다")}>
      {tr("시스템")}{" "}
      <select value={value} onChange={(e) => switchSystem(e.target.value)}>
        {systems.systems.map((x) => (
          <option key={x.id} value={x.id}>
            {x.label ? `${x.label} (${x.id})` : x.id}
          </option>
        ))}
      </select>
    </label>
  );
}

function Main({ me, systems, launcher, onLogout }: { me: Me; systems: Systems | null; launcher: boolean; onLogout: () => void }) {
  const route = useRoute();
  const empty = launcher && !!systems && systems.systems.length === 0;
  const view: View = empty ? "run" : route.view;
  const params = route.params;
  const status = useLoad(empty ? null : "app-status", () => api<Status>("status"));
  const nav: NavItem[] = empty ? [RUN_TAB] : launcher ? [RUN_TAB, ...NAV] : NAV;
  const [source, setSource] = useState<{
    location: string;
    title?: string;
  } | null>(null);
  const open = useCallback((location: string, title?: string) => setSource({ location, title }), []);
  const p = (k: string) => params.get(k) ?? undefined;
  return (
    <LauncherContext.Provider value={launcher}>
    <SourceProvider open={open}>
      <div className={`app ${source ? "with-source" : ""}`}>
        <header className="topbar">
          <a className="brand" href={href(empty ? "run" : "summary")}>
            SYS<span>·</span>MRI
          </a>
          <nav>
            {nav.map((t) =>
              "items" in t ? (
                <NavGroup key={`${t.label}:${view}`} group={t} view={view} />
              ) : (
                <a key={t.view} href={href(t.view)} className={t.view === view ? "active" : undefined}>
                  {t.label}
                </a>
              ),
            )}
          </nav>
          <span className="spacer" />
          {systems && <SystemPicker systems={systems} current={pickerValue(systems, status.data?.system)} />}
          {status.data && (
            <span className="snapshot" title={status.data.sourceRoot ?? tr("원문 루트 없음")}>
              {status.data.system} @ {status.data.snapshot}
            </span>
          )}
          <LangTheme />
          {me.user && (
            <span className="who" title={me.via === "proxy" ? tr("SSO 로 들어옴") : tr("{idleMinutes}분 쓰지 않으면 끝난다", { idleMinutes: me.idleMinutes })}>
              {me.user} · {me.role === "editor" ? tr("편집") : tr("보기 전용")}
              {me.via !== "proxy" && (
                <button className="small" onClick={onLogout}>
                  {tr("로그아웃")}
                </button>
              )}
            </span>
          )}
        </header>
        <main>
          {view === "summary" && <Summary />}
          {view === "flow" && <Flow entry={p("entry")} minConfidence={p("min") ?? "low"} />}
          {view === "impact" && <Impact table={p("table")} column={p("column")} id={p("id")} kinds={p("kinds") ?? "ENTRYPOINT,FUNCTION"} />}
          {view === "report" && <Report changes={p("changes")} base={p("base")} head={p("head")} />}
          {view === "crud" && <Crud table={p("table")} rows={p("rows") ?? "screens"} />}
          {view === "difficulty" && <Difficulty scope={p("scope") ?? "transaction"} entry={p("entry")} />}
          {view === "review" && <Review entry={p("entry")} />}
          {view === "search" && <Search q={p("q")} selected={p("node")} />}
          {view === "diff" && <SnapshotDiffView base={p("base")} head={p("head")} kind={p("kind")} list={p("list") ?? "addedNodes"} />}
          {view === "size" && <SizeView kind={p("kind")} type={p("type")} q={p("q")} />}
          {view === "contrib" && <ContribView level={p("level")} q={p("q")} units={p("units")} tab={p("tab")} from={p("from")} to={p("to")} />}
          {view === "branches" && <Branches />}
          {view === "agent" && (
            <AgentWork
              key={p("tab") ?? "guide"}
              tab={p("tab")}
              file={p("file")}
              filter={{ area: p("area"), level: p("level"), prev: p("prev"), status: p("status"), q: p("q"), id: p("id"), unit: p("unit") }}
            />
          )}
          {view === "run" && <Run empty={empty} />}
          {findingKind(view) && (
            <FindingsView
              key={view}
              kind={findingKind(view)!}
              filter={{
                level: p("level"),
                certainty: p("certainty"),
                rule: p("rule"),
                q: p("q"),
                kind: p("kind"),
                tool: p("tool"),
              }}
            />
          )}
          {view === "vulns" && <Vulns scope={p("scope") ?? "system"} q={p("q")} severity={p("severity")} />}
        </main>
        {source && <SourcePanel location={source.location} title={source.title} onClose={() => setSource(null)} />}
      </div>
    </SourceProvider>
    </LauncherContext.Provider>
  );
}
