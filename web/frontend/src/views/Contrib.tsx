// 담당자·지식 분포(D-127): git 커밋·blame 을 업무 묶음·모듈·거래에 겹쳐 지식이 어디에 몰렸는지 본다.
// 사람 순위표가 아니다 — 화면은 버스 팩터·위험 소견·묶음별 담당을 앞에 두고, 사람 표는 이름순으로 접어 둔다.
// 이름은 서버가 준 그대로(--anonymize 로 띄우면 익명). /api/contrib 는 MCP code_ownership 과 같은 답.
import { ko, LOCALE, tr } from "../i18n";
import { useEffect, useState } from "react";
import { api, apiUrl } from "../api";
import { go } from "../router";
import { Card, EmptyState, Status, useLoad } from "../ui";
import { Tile } from "./Size";
import { ContribPeople, type Review } from "./ContribPeople";

export interface Share {
  name: string;
  lines: number;
  share: number;
  active: boolean;
}

export interface ContribUnit {
  kind: string;
  name: string;
  files: number;
  lines: number;
  knownLines: number;
  owners: Share[];
  people: number;
  busFactor: number;
  activeShare: number;
  recentCommits: number;
  lastChange: string;
  writes: boolean;
}

export interface ContribFinding {
  rule: string;
  title: string;
  variant?: string;
  level: string;
  certainty: string;
  target: string;
  evidence: string;
  note?: string;
  why: string;
  advice: string;
}

export interface ContribAnswer {
  summary: {
    commits: number;
    counted: number;
    bulkCommits: number;
    people: number;
    activePeople: number;
    files: number;
    lines: number;
    unknownLines: number;
    busFactor: number;
    activeShare: number;
    from: string;
    to: string;
    shallow: boolean;
  };
  total: number;
  byLevel: Record<string, number>;
  byRule: Record<string, number>;
  matched: number;
  findings: ContribFinding[];
  people: {
    name: string;
    active: boolean;
    ownedLines: number;
    share: number;
    commits: number;
    files: number;
    first: string;
    last: string;
    mainGroups: string[];
  }[];
  groups: ContribUnit[];
  modules: ContribUnit[];
  transactions: ContribUnit[];
  hotspots: {
    path: string;
    recentCommits: number;
    authors: number;
    lines: number;
    complexity: number;
    owner: Share | null;
    lastChange: string;
  }[];
  excludedCommits: { commit: string; date: string; author: string; files: number; lines: number; reason: string }[];
  truncated: boolean;
  notes: string[];
  certaintyNote: string;
  limits: string;
  review: Review;
}

const LEVELS = [ko("높음"), ko("중간"), ko("참고")];
const LEVEL_TONE: Record<string, string> = { 높음: "sev-HIGH", 중간: "sev-MEDIUM", 참고: "sev-LOW" };
const UNIT_TABS: { key: "groups" | "modules" | "transactions"; label: string }[] = [
  { key: "groups", label: tr("업무 묶음") },
  { key: "modules", label: tr("모듈") },
  { key: "transactions", label: tr("거래") },
];

const n = (v: number) => v.toLocaleString(LOCALE);
export const pct = (v: number) => `${Math.round(v * 100)}%`;

/** 이력이 없는 스냅샷인가(서버를 --git·--git-history 없이 띄움). */
export function noHistory(d: ContribAnswer): boolean {
  return d.summary.commits === 0 && d.people.length === 0;
}

/** 위험한 단위 먼저: 버스 팩터 낮은 순, 같으면 줄 많은 순. 0(주인 모름뿐)은 맨 뒤. */
export function riskOrder(units: ContribUnit[]): ContribUnit[] {
  const bf = (u: ContribUnit) => (u.busFactor <= 0 ? Number.MAX_SAFE_INTEGER : u.busFactor);
  return [...units].sort((a, b) => bf(a) - bf(b) || b.lines - a.lines || a.name.localeCompare(b.name));
}

/** 사람 표는 순위가 아니게 이름순(활동 중 먼저). */
export function byName<T extends { name: string; active: boolean }>(people: T[]): T[] {
  return [...people].sort((a, b) => Number(b.active) - Number(a.active) || a.name.localeCompare(b.name, "ko"));
}

/** 두 갈래: 지식 분포(D-127, 기본) · 사람별 기여 요약(D-138, tab=people — 사후 평가·회고용 양 지표). */
export function ContribView({ level, q, units, tab, from, to }: { level?: string; q?: string; units?: string; tab?: string; from?: string; to?: string }) {
  const people = tab === "people";
  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <h1 className="title">{tr("기여도·담당")}</h1>
        <button className={people ? "small" : "small active"} onClick={() => go("contrib", {})}>
          {tr("지식 분포")}
        </button>
        <button className={people ? "small active" : "small"} onClick={() => go("contrib", { tab: "people", from, to })}>
          {tr("사람별 기여")}
        </button>
        <span className="muted small">
          {people ? tr("기간 안 사람별 커밋·줄·남은 코드·주 업무 — 평가 참고용 양 지표") : tr("사람 평가가 아니라 지식이 어디에 몰렸는지 — 누구에게 묻나, 누가 빠지면 멈추나")}
        </span>
        <span className="spacer" />
        {!people && (
          <a className="button export-btn" href={apiUrl("contrib/export", { format: "xlsx" })} download>
            {tr("엑셀")}
          </a>
        )}
      </div>
      {people ? (
        <ContribPeople from={from} to={to} onPeriod={(f, t) => go("contrib", { tab: "people", from: f, to: t })} />
      ) : (
        <Knowledge level={level} q={q} units={units} />
      )}
    </div>
  );
}

function Knowledge({ level, q, units }: { level?: string; q?: string; units?: string }) {
  const params = { level, q, limit: 500 };
  const data = useLoad(JSON.stringify(params), () => api<ContribAnswer>("contrib", params));
  const [text, setText] = useState(q ?? "");
  useEffect(() => setText(q ?? ""), [q]);
  const tab = UNIT_TABS.find((t) => t.key === units) ?? UNIT_TABS[0];
  const nav = (o: { level?: string; q?: string; units?: string }) => go("contrib", { level, q, units: tab.key, ...o });
  const d = data.data;
  const s = d?.summary;
  return (
    <div className="stack-v">
      <Status state={data} />
      {d && s && noHistory(d) && (
        <EmptyState
          icon="⎇"
          title={tr("형상(git) 이력이 없어 담당·지식 분포를 낼 수 없습니다")}
          hint={tr("git 저장소를 분석하거나 형상 이력 파일을 붙이면 이 화면이 채워집니다.")}
          runHint={tr("새 분석에서 \"형상 이력\" 켜고 다시 분석 →")}
          detail={
            <>
              {tr("형상 이력이 붙지 않았다. 서버를 띄울 때")} <span className="mono">--src</span> {tr("가 git 저장소이거나")}{" "}
              <span className="mono">{tr("--git <저장소>")}</span>·<span className="mono">{tr("--git-history <이력.txt>")}</span> {tr("를 주면 이 화면이 채워진다. 이름을 가리려면")} <span className="mono">--anonymize</span>.
              {d.notes.map((x) => (
                <div key={x} className="small warn-text">
                  {x}
                </div>
              ))}
              <div className="muted small">{d.limits}</div>
            </>
          }
        />
      )}
      {d && s && !noHistory(d) && (
        <>
          <div className="kpis">
            <Tile
              label={tr("버스 팩터(시스템)")}
              value={String(s.busFactor)}
              note={tr("지금 줄 절반을 덮는 최소 인원")}
              tone={s.busFactor <= 2 ? "warn" : undefined}
            />
            <Tile label={tr("활동 중 사람")} value={`${n(s.activePeople)} / ${n(s.people)}`} note={tr("활동 중 사람이 가진 줄 {0}", { "0": pct(s.activeShare) })} />
            <Tile
              label={tr("주인 모름 줄")}
              value={pct(s.lines ? s.unknownLines / s.lines : 0)}
              note={tr("{0} / {1}줄 · 대량 커밋 {2}건 뺌", { "0": n(s.unknownLines), "1": n(s.lines), "2": n(s.bulkCommits) })}
            />
            <Tile label={tr("이력")} value={tr("{0}커밋", { "0": n(s.counted) })} note={`${s.from} ~ ${s.to}${s.shallow ? tr(" · 얕은 복제") : ""}`} />
            <Tile
              label={tr("위험 소견")}
              value={String(d.total)}
              note={LEVELS.map((l) => `${tr(l)} ${d.byLevel[l] ?? 0}`).join(" · ")}
              tone={(d.byLevel[ko("높음")] ?? 0) > 0 ? "warn" : undefined}
            />
          </div>
          <div className="notice">
            <strong>{tr("읽는 법.")}</strong> {tr("줄·커밋 수는 실력이나 성과가 아니다. 검토·설계·운영·장애 대응은 이력에 남지 않는다. 이 화면은 지식 쏠림과 공백을 찾는 데만 쓴다.")}
          </div>
          <Card
            title={tr("위험 소견 {matched}{1}", { matched: d.matched, "1": d.truncated ? "+" : "" })}
            right={
              <form
                className="toolbar"
                onSubmit={(e) => {
                  e.preventDefault();
                  nav({ q: text.trim() || undefined });
                }}
              >
                <select value={level ?? ""} onChange={(e) => nav({ level: e.target.value || undefined })}>
                  <option value="">{tr("중요도 전부")}</option>
                  {LEVELS.map((l) => (
                    <option key={l} value={l}>
                      {tr(l)} {tr("이상")}
                    </option>
                  ))}
                </select>
                <input value={text} onChange={(e) => setText(e.target.value)} placeholder={tr("묶음·파일·이름 낱말")} />
                <button type="submit">{tr("거르기")}</button>
              </form>
            }
          >
            {d.findings.length === 0 && <div className="muted small">{tr("맞는 소견이 없다.")}</div>}
            <div className="table-wrap">
              <table className="grid compact">
                <thead>
                  <tr>
                    <th>{tr("중요도")}</th>
                    <th>{tr("소견")}</th>
                    <th>{tr("대상")}</th>
                    <th>{tr("근거")}</th>
                    <th>{tr("권고")}</th>
                  </tr>
                </thead>
                <tbody>
                  {d.findings.map((f, i) => (
                    <tr key={i}>
                      <td className="nowrap">
                        <span className={`badge ${LEVEL_TONE[f.level] ?? ""}`}>{tr(f.level)}</span>
                      </td>
                      <td title={f.why}>
                        {f.title}
                        {f.variant && <span className="muted small"> · {f.variant}</span>}
                        <div className="muted small mono">{f.rule}</div>
                      </td>
                      <td className="breakable">{f.target}</td>
                      <td className="small">
                        {f.evidence}
                        {f.note && <div className="muted">{f.note}</div>}
                      </td>
                      <td className="small">{f.advice}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Card>
          <Card
            title={tr("지식 분포")}
            right={
              <div className="toolbar">
                {UNIT_TABS.map((t) => (
                  <button key={t.key} className={t.key === tab.key ? "small active" : "small"} onClick={() => nav({ units: t.key })}>
                    {t.label} {d[t.key].length}
                  </button>
                ))}
              </div>
            }
          >
            <div className="muted small">{tr("버스 팩터가 낮은 것부터. 막대는 지금 줄을 가진 사람의 몫(빗금 = 떠난 사람, 빈칸 = 주인 모름).")}</div>
            <UnitTable units={riskOrder(d[tab.key])} />
          </Card>
          <Card title={tr("자주 바뀐 파일 {length}", { length: d.hotspots.length })} right={<span className="muted small">{tr("최근 커밋 많은 순 · 복잡도 함께")}</span>}>
            <div className="table-wrap">
              <table className="grid compact">
                <thead>
                  <tr>
                    <th>{tr("파일")}</th>
                    <th className="num">{tr("최근 커밋")}</th>
                    <th className="num">{tr("사람")}</th>
                    <th className="num">{tr("지금 줄")}</th>
                    <th className="num">{tr("최대 복잡도")}</th>
                    <th>{tr("주 담당")}</th>
                    <th>{tr("마지막 변경")}</th>
                  </tr>
                </thead>
                <tbody>
                  {d.hotspots.slice(0, 50).map((h) => (
                    <tr key={h.path}>
                      <td className="mono small breakable">{h.path}</td>
                      <td className="num">{h.recentCommits}</td>
                      <td className="num">{h.authors}</td>
                      <td className="num">{n(h.lines)}</td>
                      <td className="num">{h.complexity || "—"}</td>
                      <td>{h.owner ? <Owner s={h.owner} /> : <span className="muted">—</span>}</td>
                      <td className="nowrap small">{h.lastChange}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Card>
          <details className="card">
            <summary>
              {tr("사람별 이력")} {d.people.length}{tr("명")} <span className="muted small">{tr("(이름순 — 순위 아님)")}</span>
            </summary>
            <div className="table-wrap">
              <table className="grid compact">
                <thead>
                  <tr>
                    <th>{tr("사람")}</th>
                    <th>{tr("활동")}</th>
                    <th className="num">{tr("손댄 파일")}</th>
                    <th>{tr("첫 커밋")}</th>
                    <th>{tr("마지막 커밋")}</th>
                    <th>{tr("주 담당 묶음")}</th>
                  </tr>
                </thead>
                <tbody>
                  {byName(d.people).map((p) => (
                    <tr key={p.name}>
                      <td>{p.name}</td>
                      <td>{p.active ? tr("활동 중") : <span className="muted">{tr("떠남")}</span>}</td>
                      <td className="num">{n(p.files)}</td>
                      <td className="nowrap small">{p.first}</td>
                      <td className="nowrap small">{p.last}</td>
                      <td className="small">{p.mainGroups.join(", ") || "—"}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </details>
          {d.excludedCommits.length > 0 && (
            <details className="card">
              <summary>{tr("기여로 세지 않은 커밋")} {d.excludedCommits.length}{tr("건")}</summary>
              <table className="grid compact">
                <thead>
                  <tr>
                    <th>{tr("커밋")}</th>
                    <th>{tr("날짜")}</th>
                    <th>{tr("작성자")}</th>
                    <th className="num">{tr("파일")}</th>
                    <th>{tr("까닭")}</th>
                  </tr>
                </thead>
                <tbody>
                  {d.excludedCommits.map((e) => (
                    <tr key={e.commit}>
                      <td className="mono small">{e.commit.slice(0, 10)}</td>
                      <td className="small nowrap">{e.date}</td>
                      <td>{e.author}</td>
                      <td className="num">{n(e.files)}</td>
                      <td className="small">{e.reason}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </details>
          )}
          <div className="notice">
            {d.notes.map((x) => (
              <div key={x} className="small">
                {x}
              </div>
            ))}
            <div className="muted small">{d.limits}</div>
          </div>
        </>
      )}
    </div>
  );
}

function Owner({ s }: { s: Share }) {
  return (
    <span className={s.active ? undefined : "muted"} title={s.active ? tr("활동 중") : tr("떠난 사람")}>
      {s.name} <span className="muted small">{pct(s.share)}</span>
    </span>
  );
}

function UnitTable({ units }: { units: ContribUnit[] }) {
  if (!units.length) return <div className="muted small">{tr("없음")}</div>;
  return (
    <div className="table-wrap">
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("이름")}</th>
            <th className="num">{tr("버스 팩터")}</th>
            <th>{tr("지금 줄의 몫")}</th>
            <th className="num">{tr("사람")}</th>
            <th className="num">{tr("활동 중 몫")}</th>
            <th className="num">{tr("파일 · 줄")}</th>
            <th>{tr("마지막 변경")}</th>
          </tr>
        </thead>
        <tbody>
          {units.map((u) => (
            <tr key={u.kind + u.name}>
              <td className="breakable">
                {u.name}
                {u.writes && <span className="badge tx" title={tr("테이블에 쓰는 처리가 있다")}>{tr("쓰기")}</span>}
              </td>
              <td className="num">
                <span className={u.busFactor === 1 ? "badge sev-HIGH" : u.busFactor === 2 ? "badge sev-MEDIUM" : undefined}>
                  {u.busFactor || "—"}
                </span>
              </td>
              <td>
                <ShareBar u={u} />
              </td>
              <td className="num">{u.people}</td>
              <td className="num">{pct(u.activeShare)}</td>
              <td className="num nowrap">
                {n(u.files)} · {n(u.lines)}
              </td>
              <td className="nowrap small">{u.lastChange}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** 위 세 사람 몫을 한 줄 막대로. 나머지 사람은 회색 한 칸, 주인 모름은 빈칸. */
function ShareBar({ u }: { u: ContribUnit }) {
  const top = u.owners.slice(0, 3);
  const rest = u.owners.slice(3).reduce((a, s) => a + s.share, 0);
  return (
    <div className="share">
      <div className="share-track">
        {top.map((s, i) => (
          <span
            key={s.name}
            className={`share-seg s${i} ${s.active ? "" : "gone"}`}
            style={{ width: `${s.share * 100}%` }}
            title={`${s.name} ${pct(s.share)}${s.active ? "" : tr(" (떠남)")}`}
          />
        ))}
        {rest > 0 && <span className="share-seg rest" style={{ width: `${rest * 100}%` }} title={tr("그 밖 {0}", { "0": pct(rest) })} />}
      </div>
      <div className="small">
        {top.map((s, i) => (
          <span key={s.name} className={s.active ? undefined : "muted"}>
            {i > 0 && " · "}
            {s.name} {pct(s.share)}
          </span>
        ))}
      </div>
    </div>
  );
}
