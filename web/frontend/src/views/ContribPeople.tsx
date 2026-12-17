// 사람별 기여 요약(D-138): 사후 평가·회고에서 기간 안 사람별 양을 한 표로 본다. 기간(시작~끝)·그 자리 별칭 합치기는
// 서버가 띄울 때 모은 이력으로 다시 센다(git 을 다시 부르지 않음). 열 머리를 누르면 정렬 — 처음은 이름순.
// 양 지표의 한계는 표 위에 짧게 둔다. 별칭은 이 브라우저에 남기고, 파일(sysmri-authors/1)로 내려받아 --authors 로 쓴다.
import { LOCALE, tr } from "../i18n";
import { useEffect, useMemo, useState } from "react";
import { api, apiUrl } from "../api";
import { Card, Status, useLoad } from "../ui";
import { Tile } from "./Size";
import type { ContribAnswer } from "./Contrib";

export interface Contributor {
  name: string;
  identities: number;
  active: boolean;
  commits: number;
  added: number;
  deleted: number;
  files: number;
  days: number;
  first: string;
  last: string;
  survived: number;
  survival: number | null;
  ownedLines: number;
  share: number;
  testShare: number | null;
  modules: string[];
  groups: string[];
  transactions: number;
  bulkCommits: number;
  merges: number;
  estimatedLines?: number;
  estimatedOwnedLines?: number;
  aiCommits?: number;
  aiLines?: number;
}

export interface AiUse {
  tool: string;
  commits: number;
  authored: number;
  lines: number;
  people: number;
  currentLines: number;
  share: number;
}

export interface Identity {
  name: string;
  email: string;
  person: string;
  commits: number;
}

export interface Review {
  period: string;
  whole: boolean;
  people: Contributor[];
  identities: Identity[];
  ai?: AiUse[];
  aiNote?: string;
  limits: string;
}

type Key = keyof Contributor;

interface Col {
  key: Key;
  label: string;
  num?: boolean;
  title?: string;
}

const COLS: Col[] = [
  { key: "name", label: tr("사람") },
  { key: "commits", label: tr("커밋"), num: true },
  { key: "added", label: tr("더한 줄"), num: true },
  { key: "deleted", label: tr("지운 줄"), num: true },
  { key: "files", label: tr("손댄 파일"), num: true },
  { key: "days", label: tr("커밋한 날"), num: true },
  { key: "first", label: tr("기간 첫 커밋") },
  { key: "last", label: tr("기간 마지막 커밋") },
  { key: "survived", label: tr("남은 줄"), num: true, title: tr("기간 안에 쓴 줄 중 지금 코드에 남은 줄") },
  { key: "survival", label: tr("남은 비율"), num: true, title: tr("남은 줄 ÷ 더한 줄") },
  { key: "ownedLines", label: tr("지금 줄(전체)"), num: true, title: tr("기간과 무관 — 지금 코드 중 이 사람이 마지막으로 쓴 줄") },
  { key: "testShare", label: tr("시험 코드"), num: true, title: tr("더한 줄 중 시험 코드 비율") },
  { key: "modules", label: tr("주 모듈") },
  { key: "groups", label: tr("주 업무 묶음") },
  { key: "transactions", label: tr("손댄 거래"), num: true },
  { key: "bulkCommits", label: tr("뺀 대량 커밋"), num: true, title: tr("대량·포맷·이관 커밋 — 양에 세지 않음") },
  { key: "merges", label: tr("머지한 MR"), num: true, title: tr("기간 안 머지 승인한 MR — 줄로는 세지 않음") },
  {
    key: "estimatedLines",
    label: tr("추정 줄"),
    num: true,
    title: tr("더한·지운 줄 중 스쿼시 커밋을 원래 작성자별로 나눈 몫 — 관측이 아닌 추정. 작게 보이는 수는 지금 줄 중 추정 몫"),
  },
  { key: "aiCommits", label: tr("AI 함께 쓴 커밋"), num: true, title: tr("기간 안 커밋 중 AI 도우미와 함께 쓴 것 — 줄은 이 사람 몫에 그대로 있다. 작게 보이는 수는 그 줄") },
];

const KEY = "sysmri.contrib.aliases";
const n = (v: number) => v.toLocaleString(LOCALE);
const pct = (v: number | null) => (v === null || v === undefined ? "—" : `${Math.round(v * 100)}%`);

/** 정렬: 숫자는 큰 것부터(desc), 글은 가나다순. 같으면 이름순. */
export function sortPeople(people: Contributor[], key: Key, desc: boolean): Contributor[] {
  const v = (p: Contributor) => {
    const x = p[key];
    return Array.isArray(x) ? x.join(", ") : x;
  };
  return [...people].sort((a, b) => {
    const x = v(a);
    const y = v(b);
    let c: number;
    if (typeof x === "number" || typeof y === "number" || x === null || y === null) c = Number(x ?? -1) - Number(y ?? -1);
    else if (typeof x === "boolean") c = Number(x) - Number(y);
    else c = String(x).localeCompare(String(y), "ko");
    return (desc ? -c : c) || a.name.localeCompare(b.name, "ko");
  });
}

/** 별칭 글에 "별칭 = 대표 이름" 한 줄을 넣거나 바꾼다(대표가 비면 그 줄을 뺀다). */
export function setAlias(text: string, alias: string, person: string): string {
  const k = alias.trim().toLowerCase();
  const lines = text.split(/\r?\n/).filter((l) => l.trim() !== "");
  const kept = lines.filter((l) => l.split("=")[0].trim().toLowerCase() !== k);
  if (person.trim()) kept.push(`${alias.trim()} = ${person.trim()}`);
  return kept.join("\n");
}

/** 기준 날짜(이력 마지막 커밋)에서 고르기 쉬운 기간들. */
export function presets(head: string): { label: string; from?: string; to?: string }[] {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(head)) return [{ label: tr("전체") }];
  const y = Number(head.slice(0, 4));
  const back = (months: number) => {
    const d = new Date(`${head}T00:00:00Z`);
    d.setUTCMonth(d.getUTCMonth() - months);
    d.setUTCDate(d.getUTCDate() + 1);
    return d.toISOString().slice(0, 10);
  };
  return [
    { label: tr("전체") },
    { label: tr("올해({0})", { "0": y }), from: `${y}-01-01`, to: head },
    { label: tr("작년({0})", { "0": y - 1 }), from: `${y - 1}-01-01`, to: `${y - 1}-12-31` },
    { label: tr("최근 6개월"), from: back(6), to: head },
    { label: tr("최근 1년"), from: back(12), to: head },
  ];
}

export function ContribPeople({ from, to, onPeriod }: { from?: string; to?: string; onPeriod: (from?: string, to?: string) => void }) {
  const [aliases, setAliases] = useState(() => (typeof localStorage !== "undefined" ? localStorage.getItem(KEY) ?? "" : ""));
  const [applied, setApplied] = useState(aliases);
  const params = { from, to, aliases: applied || undefined, limit: 1000 };
  const data = useLoad(JSON.stringify(params), () => api<ContribAnswer>("contrib", params));
  const [f, setF] = useState(from ?? "");
  const [t, setT] = useState(to ?? "");
  useEffect(() => setF(from ?? ""), [from]);
  useEffect(() => setT(to ?? ""), [to]);
  const [sort, setSort] = useState<{ key: Key; desc: boolean }>({ key: "name", desc: false });
  const apply = (text: string) => {
    setAliases(text);
    setApplied(text);
    localStorage.setItem(KEY, text);
  };
  const d = data.data;
  const r = d?.review;
  const rows = useMemo(() => (r ? sortPeople(r.people, sort.key, sort.desc) : []), [r, sort]);
  // 모듈이 하나뿐인 시스템이면 "주 모듈" 열은 늘 비어 숨긴다
  const cols = COLS.filter((c) => c.key !== "modules" || rows.some((p) => p.modules.length > 0));
  const total = (k: "commits" | "added" | "deleted" | "survived") => rows.reduce((a, p) => a + p[k], 0);
  const persons = useMemo(() => [...new Set((r?.people ?? []).map((p) => p.name))].sort((a, b) => a.localeCompare(b, "ko")), [r]);
  const download = () => {
    const blob = new Blob([`# sysmri-authors/1\n${aliases.trim()}\n`], { type: "text/plain;charset=utf-8" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = "authors.txt";
    a.click();
    URL.revokeObjectURL(a.href);
  };
  return (
    <div className="stack-v">
      <Card
        title={tr("기간")}
        right={
          <a className="button" href={apiUrl("contrib/export", { format: "xlsx", from, to, aliases: applied || undefined })} download>
            {tr("엑셀")}
          </a>
        }
      >
        <form
          className="toolbar wrap"
          onSubmit={(e) => {
            e.preventDefault();
            onPeriod(f || undefined, t || undefined);
          }}
        >
          <input type="date" value={f} onChange={(e) => setF(e.target.value)} aria-label={tr("시작")} />
          <span>~</span>
          <input type="date" value={t} onChange={(e) => setT(e.target.value)} aria-label={tr("끝")} />
          <button type="submit">{tr("적용")}</button>
          <span className="spacer" />
          {presets(d?.summary.to ?? "").map((p) => (
            <button key={p.label} type="button" className={p.from === from && p.to === to ? "small active" : "small"} onClick={() => onPeriod(p.from, p.to)}>
              {p.label}
            </button>
          ))}
        </form>
      </Card>
      <Status state={data} />
      {r && (
        <>
          <div className="kpis">
            <Tile label={tr("기간")} value={r.whole ? tr("이력 전체") : tr("기간 지정")} note={r.period} />
            <Tile label={tr("사람")} value={n(rows.length)} note={tr("기간 안에 센 커밋이 있는 사람")} />
            <Tile label={tr("커밋")} value={n(total("commits"))} note={tr("대량·포맷 커밋 뺌")} />
            <Tile label={tr("더한 · 지운 줄")} value={`${n(total("added"))} · ${n(total("deleted"))}`} note={tr("남은 줄 {0}", { "0": n(total("survived")) })} />
          </div>
          <div className="notice small">
            <strong>{tr("한계.")}</strong> {r.limits}
            {d.notes.map((x) => (
              <div key={x} className="warn-text">
                {x}
              </div>
            ))}
          </div>
          <Card title={tr("사람별 기여 요약 {0}명", { "0": rows.length })} right={<span className="muted small">{tr("열 머리를 누르면 정렬")}</span>}>
            {rows.length === 0 && <div className="muted small">{tr("이 기간에 센 커밋이 없다.")}</div>}
            <div className="table-wrap">
              <table className="grid compact">
                <thead>
                  <tr>
                    {cols.map((c) => (
                      <th
                        key={c.key}
                        className={`${c.num ? "num " : ""}clickable nowrap`}
                        title={c.title}
                        onClick={() => setSort((s) => ({ key: c.key, desc: s.key === c.key ? !s.desc : !!c.num }))}
                      >
                        {c.label}
                        {sort.key === c.key ? (sort.desc ? " ▼" : " ▲") : ""}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {rows.map((p) => (
                    <tr key={p.name}>
                      <td className="nowrap">
                        <span className={p.active ? undefined : "muted"} title={p.active ? tr("활동 중") : tr("최근 활동 없음")}>
                          {p.name}
                        </span>
                        {p.identities > 1 && <span className="muted small"> ({tr("이름·메일 {0}개", { "0": p.identities })})</span>}
                      </td>
                      <td className="num">{n(p.commits)}</td>
                      <td className="num">{n(p.added)}</td>
                      <td className="num">{n(p.deleted)}</td>
                      <td className="num">{n(p.files)}</td>
                      <td className="num">{n(p.days)}</td>
                      <td className="nowrap small">{p.first}</td>
                      <td className="nowrap small">{p.last}</td>
                      <td className="num">{n(p.survived)}</td>
                      <td className="num">{pct(p.survival)}</td>
                      <td className="num">
                        {n(p.ownedLines)} <span className="muted small">{pct(p.share)}</span>
                      </td>
                      <td className="num">{pct(p.testShare)}</td>
                      {cols.some((c) => c.key === "modules") && <td className="small">{p.modules.join(", ") || "—"}</td>}
                      <td className="small">{p.groups.join(", ") || "—"}</td>
                      <td className="num">{n(p.transactions)}</td>
                      <td className="num">{p.bulkCommits ? n(p.bulkCommits) : "—"}</td>
                      <td className="num">{p.merges ? n(p.merges) : "—"}</td>
                      <td className="num" title={tr("추정")}>
                        {p.estimatedLines ? n(p.estimatedLines) : "—"}
                        {!!p.estimatedOwnedLines && <span className="muted small"> {tr("지금 {0}", { "0": n(p.estimatedOwnedLines) })}</span>}
                      </td>
                      <td className="num">
                        {p.aiCommits ? n(p.aiCommits) : "—"}
                        {!!p.aiLines && <span className="muted small"> {tr("{0}줄", { "0": n(p.aiLines) })}</span>}
                      </td>
                    </tr>
                  ))}
                </tbody>
                {rows.length > 1 && (
                  <tfoot>
                    <tr>
                      <td>{tr("합계")}</td>
                      <td className="num">{n(total("commits"))}</td>
                      <td className="num">{n(total("added"))}</td>
                      <td className="num">{n(total("deleted"))}</td>
                      <td colSpan={5} />
                      <td className="num">{n(total("survived"))}</td>
                      <td colSpan={cols.length - 10} />
                    </tr>
                  </tfoot>
                )}
              </table>
            </div>
          </Card>
          {!!r.ai?.length && (
            <Card title={tr("AI 도우미 기여")}>
              <div className="muted small">{r.aiNote}</div>
              <div className="table-wrap">
                <table className="grid compact">
                  <thead>
                    <tr>
                      <th>{tr("AI 도우미")}</th>
                      <th className="num">{tr("커밋")}</th>
                      <th className="num" title={tr("AI 가 작성자인 커밋(에이전트가 직접 커밋)")}>{tr("직접 커밋")}</th>
                      <th className="num">{tr("더한·지운 줄")}</th>
                      <th className="num">{tr("함께 쓴 사람")}</th>
                      <th className="num">{tr("지금 줄")}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {r.ai.map((a) => (
                      <tr key={a.tool}>
                        <td>{a.tool}</td>
                        <td className="num">{n(a.commits)}</td>
                        <td className="num">{a.authored ? n(a.authored) : "—"}</td>
                        <td className="num">{n(a.lines)}</td>
                        <td className="num">{n(a.people)}</td>
                        <td className="num">
                          {n(a.currentLines)} <span className="muted small">{pct(a.share)}</span>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </Card>
          )}
          <details className="card" open={r.identities.length > 0 && !!applied}>
            <summary>
              {tr("작성자 별칭 합치기")} <span className="muted small">{tr("같은 사람이 다른 이름·메일로 커밋했으면 여기서 묶는다")}</span>
            </summary>
            {r.identities.length === 0 ? (
              <div className="muted small">{tr("익명으로 띄워 이름·메일을 보이지 않는다. 별칭은 아래 글로만 넣는다.")}</div>
            ) : (
              <div className="table-wrap" style={{ maxHeight: 360, overflowY: "auto" }}>
                <table className="grid compact">
                  <thead>
                    <tr>
                      <th>{tr("git 이름")}</th>
                      <th>{tr("메일")}</th>
                      <th className="num">{tr("커밋")}</th>
                      <th>{tr("묶인 사람")}</th>
                      <th>{tr("다른 사람으로 합치기")}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {r.identities.map((i) => (
                      <tr key={i.name + i.email}>
                        <td>{i.name}</td>
                        <td className="mono small">{i.email}</td>
                        <td className="num">{n(i.commits)}</td>
                        <td>{i.person}</td>
                        <td>
                          <select value="" onChange={(e) => e.target.value && apply(setAlias(aliases, i.email || i.name, e.target.value))}>
                            <option value="">{tr("고르기…")}</option>
                            {persons
                              .filter((p) => p !== i.person)
                              .map((p) => (
                                <option key={p} value={p}>
                                  {p}
                                </option>
                              ))}
                          </select>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            <div className="stack-v">
              <div className="muted small">{tr("한 줄에 하나: 별칭(메일이나 이름) = 대표 이름. 띄울 때 준 별칭 표(--authors) 위에 얹힌다.")}</div>
              <textarea rows={4} value={aliases} onChange={(e) => setAliases(e.target.value)} placeholder="kim.old@bank.kr = Kim" className="mono" />
              <div className="toolbar">
                <button type="button" onClick={() => apply(aliases)}>
                  {tr("별칭 적용")}
                </button>
                <button type="button" onClick={() => apply("")} disabled={!aliases && !applied}>
                  {tr("비우기")}
                </button>
                <button type="button" onClick={download} disabled={!aliases.trim()}>
                  {tr("별칭 표 내려받기")}
                </button>
              </div>
            </div>
          </details>
        </>
      )}
    </div>
  );
}
