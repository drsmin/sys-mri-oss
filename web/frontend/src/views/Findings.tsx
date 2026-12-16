// 분석 결과 소견 목록(D-131): SAST·개인정보·SQL 튜닝·배치·인프라·품질 — 서버 /api/<종류> 는 MCP 도구와 같은 답이다.
// 여섯 화면이 같은 틀 하나를 쓴다: 중요도·확인 수준·규칙·낱말로 거르고, 위치를 누르면 원문, 엑셀은 기존 /export.
// 종류마다 다른 것은 FINDING_KINDS 표 한 곳(대상 칸·범위 타일·덧붙는 표)에만 둔다.
import { ko, LOCALE, tr } from "../i18n";
import { useEffect, useState, type ReactNode } from "react";
import { api, apiUrl } from "../api";
import { go, type FindingView } from "../router";
import { Card, Loc, Status, useLoad } from "../ui";
import { Tile } from "./Size";

export interface Finding {
  rule: string;
  title: string;
  variant?: string;
  level: string;
  certainty: string;
  location?: string;
  evidence?: string;
  note?: string;
  why?: string;
  advice?: string;
  [k: string]: unknown;
}

export interface FindingsAnswer {
  total: number;
  matched: number;
  byLevel: Record<string, number>;
  byCertainty: Record<string, number>;
  byRule: Record<string, number>;
  findings: Finding[];
  truncated: boolean;
  certaintyNote?: string;
  limits?: string;
  [k: string]: unknown;
}

export interface FindingKind {
  view: FindingView;
  label: string;
  /** 화면 머리 한 줄 — 무엇을 보나 */
  blurb: string;
  /** 분석 범위 타일 */
  scope: (d: FindingsAnswer) => { label: string; value: string; note?: string };
  /** 소견의 "대상" 칸 */
  target: (f: Finding) => ReactNode;
  /** 소견 표 밑에 접어 두는 덧붙는 표(답의 배열 키 → 제목) */
  extras?: { key: string; title: string }[];
  /** 종류별 거르개(개인정보 kind) */
  kindFilter?: boolean;
  /** 도구 거르개(코드 보안, 외부 도구 결과를 합쳤을 때만 보인다 — D-144) */
  toolFilter?: boolean;
  /** 소견이 없을 때 어떻게 채우나 */
  emptyHint?: string;
}

const n = (v: unknown) => (typeof v === "number" ? v.toLocaleString(LOCALE) : String(v ?? 0));
const str = (v: unknown) => (Array.isArray(v) ? v.join(", ") : v == null ? "" : String(v));
/** 종류별 수 맵({java: 84, js: 3})이면 합과 "java 84 · js 3", 수면 그대로. */
export function countOf(v: unknown): { value: string; parts?: string } {
  if (v && typeof v === "object" && !Array.isArray(v)) {
    const e = Object.entries(v as Record<string, number>);
    return { value: n(e.reduce((a, [, x]) => a + (Number(x) || 0), 0)), parts: e.map(([k, x]) => `${k} ${n(x)}`).join(" · ") };
  }
  return { value: n(v) };
}
const Mono = ({ children }: { children: ReactNode }) => <span className="mono small breakable">{children}</span>;

export const FINDING_KINDS: FindingKind[] = [
  {
    view: "sast",
    label: tr("코드 보안"),
    blurb: tr("SQL 삽입·명령 실행·경로 조작·하드코딩 비밀값 등 — 원문 문장에서 찾은 코드 보안 소견"),
    scope: (d) => ({
      label: tr("점검 파일"),
      value: countOf(d.files ?? d.scanned).value,
      note: [tr("소견 있는 파일 {0}", { "0": n(d.filesWithFindings) }), countOf(d.scanned).parts].filter(Boolean).join(" · "),
    }),
    target: (f) => (
      <>
        {f.cwe ? <span className="badge">{str(f.cwe)}</span> : null}
        {f.owner ? <Mono> {str(f.owner)}</Mono> : null}
        {Array.isArray(f.tools) && (f.tools.length > 1 || f.tools[0] !== "sys-mri") ? (
          <div className="small">
            <span className={`badge ${f.tools.length > 1 ? "low" : ""}`}>{(f.tools as string[]).join(" + ")}</span>
            {f.toolRules ? <span className="muted mono"> {str(f.toolRules)}</span> : null}
          </div>
        ) : null}
      </>
    ),
    extras: [{ key: "tools", title: tr("외부 도구 결과") }],
    toolFilter: true,
  },
  {
    view: "privacy",
    label: tr("개인정보"),
    blurb: tr("주민번호·계좌·카드 같은 개인정보 컬럼이 어디로 흘러 나가는지, 가림(마스킹) 없이 드러나는 곳"),
    scope: (d) => ({
      label: tr("개인정보 컬럼"),
      value: countOf(d.columnsTotal).value,
      note: tr("노출 경로 {0} · 로그는 코드 보안 {1}건", { "0": n(d.exposuresTotal), "1": n(d.logsInCodeSecurity) }),
    }),
    target: (f) => (
      <>
        <span className="badge">{str(f.kindLabel ?? f.kind)}</span>
        {f.owner ? <Mono> {str(f.owner)}</Mono> : null}
        {f.law ? <div className="muted small">{str(f.law)}</div> : null}
      </>
    ),
    extras: [
      { key: "columns", title: tr("개인정보 컬럼") },
      { key: "exposures", title: tr("노출 경로") },
    ],
    kindFilter: true,
  },
  {
    view: "sql-tuning",
    label: tr("SQL 튜닝"),
    blurb: tr("느릴 수 있는 SQL 모양 — 실측(--sql-stats)·DDL(--ddl)을 붙이면 확정(실측)으로 오른다"),
    scope: (d) => ({
      label: tr("점검 SQL"),
      value: countOf(d.queries).value,
      note: tr("소견 있는 SQL {0}", { "0": n(d.sqlsWithFindings) }),
    }),
    target: (f) => (
      <>
        <Mono>{str(f.name)}</Mono>
        {f.site ? <div className="muted small">{str(f.site)}</div> : null}
        {f.measured ? <div className="small">{tr("실측")} {str(f.measured)}</div> : null}
      </>
    ),
    emptyHint: tr("SQL 이 없는 스냅샷이면 비어 있다(MyBatis·iBATIS 매퍼·JPA @Query·문자열 SQL 을 읽는다)."),
  },
  {
    view: "batch",
    label: tr("배치·스케줄"),
    blurb: tr("배치 잡·스케줄 — 온라인 시간대 겹침·같은 테이블 동시 쓰기·재시작 불가 등. 실행 이력(--batch-history)이 있으면 실측"),
    scope: (d) => ({
      label: tr("배치 잡"),
      value: countOf(d.jobsTotal).value,
      note: tr("스케줄 있음 {0} · 온라인 {1}", { "0": n(d.scheduled), "1": str(d.onlineHours) }),
    }),
    target: (f) => (
      <>
        <Mono>{str(f.job)}</Mono>
        {f.other ? <div className="muted small">↔ {str(f.other)}</div> : null}
        {Array.isArray(f.tables) && f.tables.length > 0 ? <div className="muted small">{str(f.tables)}</div> : null}
      </>
    ),
    extras: [
      { key: "jobs", title: tr("배치 잡") },
      { key: "links", title: tr("잡 사이 연결") },
      { key: "tables", title: tr("잡이 쓰는 테이블") },
    ],
    emptyHint: tr("배치 잡(Spring Batch·Quartz·@Scheduled·crontab 등)이 없으면 비어 있다."),
  },
  {
    view: "infra",
    label: tr("인프라·설정"),
    blurb: tr("Dockerfile·compose·K8s·커넥션 풀·시간 제한·세션 설정 — 운영에서 터질 값"),
    scope: (d) => {
      const c = countOf(d.facts);
      const skipped = Array.isArray(d.skipped) ? d.skipped.length : Number(d.skipped) || 0;
      return { label: tr("설정 사실"), value: c.value, note: [c.parts, skipped ? tr("건너뜀 {skipped}", { skipped }) : ""].filter(Boolean).join(" · ") };
    },
    target: (f) => (
      <>
        <span className="badge">{str(f.where)}</span> <Mono>{str(f.target)}</Mono>
      </>
    ),
    extras: [{ key: "items", title: tr("읽은 설정") }],
    emptyHint: tr("컨테이너·풀·시간 제한 설정 파일이 없으면 비어 있다."),
  },
  {
    view: "quality",
    label: tr("코드 품질"),
    blurb: tr("복잡도·중복·긴 메서드와 거래별 시험 연결 — 커버리지 파일(--coverage)이 있으면 실측"),
    scope: (d) => {
      const s = (d.summary ?? {}) as Record<string, unknown>;
      return {
        label: tr("시험 연결된 거래"),
        value: s.transactions != null ? `${n(s.testedTransactions ?? 0)} / ${n(s.transactions)}` : "—",
        note: s.lineCoverage ? tr("줄 커버리지 {0}", { "0": str(s.lineCoverage) }) : tr("중복 {0} · 복잡 함수 {1}", { "0": str(s.dupRatio ?? "—"), "1": n(s.complexOver ?? 0) }),
      };
    },
    target: (f) => <Mono>{str(f.target)}</Mono>,
    extras: [{ key: "transactions", title: tr("거래별 시험 연결") }],
  },
];

export const LEVELS = [ko("높음"), ko("중간"), ko("참고")];
const LEVEL_TONE: Record<string, string> = {
  높음: "sev-HIGH",
  중간: "sev-MEDIUM",
  참고: "sev-LOW",
};

export function findingKind(view: string): FindingKind | undefined {
  return FINDING_KINDS.find((k) => k.view === view);
}

/** 규칙 고르개: 답의 byRule(id → 수)에 소견에서 본 제목을 붙인다. 많은 순. */
export function ruleOptions(d: Pick<FindingsAnswer, "byRule" | "findings">): { id: string; label: string; count: number }[] {
  const titles = new Map<string, string>();
  for (const f of d.findings) if (!titles.has(f.rule)) titles.set(f.rule, f.title);
  return Object.entries(d.byRule ?? {})
    .filter(([, c]) => c > 0)
    .map(([id, count]) => ({ id, label: titles.get(id) ?? id, count }))
    .sort((a, b) => b.count - a.count || a.id.localeCompare(b.id));
}

/** 덧붙는 표 행: 객체 배열을 머리말 → 글자 맵으로(배열은 쉼표, 객체는 JSON 한 줄). */
export function flatRows(rows: unknown): Record<string, string>[] {
  if (!Array.isArray(rows)) return [];
  return rows.map((r) => {
    if (r === null || typeof r !== "object") return { 값: String(r) };
    const o: Record<string, string> = {};
    for (const [k, v] of Object.entries(r as Record<string, unknown>)) {
      o[k] =
        v == null
          ? ""
          : Array.isArray(v)
            ? v.map((x) => (typeof x === "object" ? JSON.stringify(x) : String(x))).join(", ")
            : typeof v === "object"
              ? JSON.stringify(v)
              : String(v);
    }
    return o;
  });
}

export interface FindingFilter {
  level?: string;
  certainty?: string;
  rule?: string;
  q?: string;
  kind?: string;
  /** 코드 보안: 도구(sys-mri·SpotBugs…)·overlap·external(D-144) */
  tool?: string;
}

export function FindingsView({ kind, filter }: { kind: FindingKind; filter: FindingFilter }) {
  const { level, certainty, rule, q } = filter;
  const piiKind = kind.kindFilter ? filter.kind : undefined;
  const tool = kind.toolFilter ? filter.tool : undefined;
  const params = { level, certainty, rule, q, kind: piiKind, tool, limit: 500 };
  const data = useLoad(kind.view + JSON.stringify(params), () => api<FindingsAnswer>(kind.view, params));
  // 고르개 목록은 거르기 전 전체 답에서(거르면 규칙·확인 수준이 사라지지 않게)
  const all = useLoad(kind.view + ":all", () => api<FindingsAnswer>(kind.view, { limit: 1000 }));
  const [text, setText] = useState(q ?? "");
  useEffect(() => setText(q ?? ""), [q]);
  const nav = (o: FindingFilter) => go(kind.view, { level, certainty, rule, q, kind: piiKind, tool, ...o });
  const d = data.data;
  const base = all.data ?? d;
  const scope = base ? kind.scope(base) : null;
  const filtered = Boolean(level || certainty || rule || q || piiKind || tool);
  const byTool = base?.byTool as Record<string, number> | undefined;
  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <h1 className="title">{kind.label}</h1>
        <span className="muted small">{kind.blurb}</span>
        <span className="spacer" />
        <a className="button" href={apiUrl(`${kind.view}/export`, { format: "xlsx" })} download>
          {tr("엑셀")}
        </a>
      </div>
      <Status state={data} />
      {base && scope && (
        <div className="kpis">
          <Tile
            label={tr("소견")}
            value={n(base.total)}
            note={LEVELS.map((l) => `${tr(l)} ${base.byLevel?.[l] ?? 0}`).join(" · ")}
            tone={(base.byLevel?.[ko("높음")] ?? 0) > 0 ? "warn" : undefined}
          />
          <Tile
            label={tr("확인 수준")}
            value={n(
              Object.entries(base.byCertainty ?? {})
                .filter(([k]) => k.startsWith(ko("확정")))
                .reduce((a, [, v]) => a + v, 0),
            )}
            note={
              Object.entries(base.byCertainty ?? {})
                .filter(([, v]) => v > 0)
                .map(([k, v]) => `${tr(k)} ${v}`)
                .join(" · ") || "—"
            }
          />
          <Tile label={tr("규칙")} value={n(Object.values(base.byRule ?? {}).filter((v) => v > 0).length)} note={tr("걸린 규칙 종류")} />
          <Tile label={scope.label} value={scope.value} note={scope.note} />
        </div>
      )}
      {d && (
        <Card
          title={tr("소견 {matched}{1}{2}", { matched: d.matched, "1": filtered ? ` / ${d.total}` : "", "2": d.truncated ? tr(" (앞부분만)") : "" })}
          right={
            <form
              className="toolbar wrap"
              onSubmit={(e) => {
                e.preventDefault();
                nav({ q: text.trim() || undefined });
              }}
            >
              <select aria-label={tr("중요도")} value={level ?? ""} onChange={(e) => nav({ level: e.target.value || undefined })}>
                <option value="">{tr("중요도 전부")}</option>
                {LEVELS.map((l) => (
                  <option key={l} value={l}>
                    {tr(l)} {tr("이상")}
                  </option>
                ))}
              </select>
              <select aria-label={tr("확인 수준")} value={certainty ?? ""} onChange={(e) => nav({ certainty: e.target.value || undefined })}>
                <option value="">{tr("확정·추정 전부")}</option>
                {Object.entries(base?.byCertainty ?? {})
                  .filter(([c, v]) => v > 0 || c === certainty)
                  .map(([c]) => (
                    <option key={c} value={c}>
                      {tr(c)}
                    </option>
                  ))}
              </select>
              <select aria-label={tr("규칙")} value={rule ?? ""} onChange={(e) => nav({ rule: e.target.value || undefined })}>
                <option value="">{tr("규칙 전부")}</option>
                {base &&
                  ruleOptions(base).map((r) => (
                    <option key={r.id} value={r.id}>
                      {r.label} ({r.count})
                    </option>
                  ))}
              </select>
              {kind.kindFilter && (
                <select aria-label={tr("개인정보 종류")} value={piiKind ?? ""} onChange={(e) => nav({ kind: e.target.value || undefined })}>
                  <option value="">{tr("종류 전부")}</option>
                  {Object.entries((base?.columnsByKind as Record<string, number>) ?? {}).map(([k, c]) => (
                    <option key={k} value={k}>
                      {k} ({c})
                    </option>
                  ))}
                </select>
              )}
              {kind.toolFilter && byTool && (
                <select aria-label={tr("도구")} value={tool ?? ""} onChange={(e) => nav({ tool: e.target.value || undefined })}>
                  <option value="">{tr("도구 전부")}</option>
                  {Object.entries(byTool).map(([k, c]) => (
                    <option key={k} value={k}>
                      {k} ({c})
                    </option>
                  ))}
                  <option value="overlap">{tr("sys-mri 와 겹침")} ({n(base?.overlap)})</option>
                  <option value="external">{tr("외부 도구만")} ({n(base?.externalOnly)})</option>
                </select>
              )}
              <input value={text} onChange={(e) => setText(e.target.value)} placeholder={tr("위치·근거 낱말")} />
              <button type="submit">{tr("거르기")}</button>
              {filtered && (
                <button type="button" className="small" onClick={() => go(kind.view)}>
                  {tr("지우기")}
                </button>
              )}
            </form>
          }
        >
          {d.findings.length === 0 && (
            <div className="muted small">
              {filtered ? tr("맞는 소견이 없다.") : tr("소견이 없다.")} {!filtered && kind.emptyHint}
            </div>
          )}
          {d.findings.length > 0 && <FindingTable kind={kind} findings={d.findings} />}
          {d.certaintyNote && <div className="muted small">{tr("확인 수준:")} {d.certaintyNote}</div>}
        </Card>
      )}
      {d &&
        kind.extras?.map((x) => {
          const rows = flatRows(d[x.key]);
          if (!rows.length) return null;
          return (
            <details className="card" key={x.key}>
              <summary>
                {x.title} {rows.length}
                {d.truncated ? "+" : ""}
              </summary>
              <ExtraTable rows={rows} />
            </details>
          );
        })}
      {d?.limits && <div className="muted small">{tr("한계:")} {d.limits}</div>}
    </div>
  );
}

function FindingTable({ kind, findings }: { kind: FindingKind; findings: Finding[] }) {
  return (
    <div className="table-wrap">
      <table className="grid compact findings">
        <thead>
          <tr>
            <th>{tr("중요도")}</th>
            <th>{tr("확인")}</th>
            <th>{tr("소견")}</th>
            <th>{tr("대상")}</th>
            <th>{tr("위치")}</th>
            <th>{tr("근거")}</th>
            <th>{tr("권고")}</th>
          </tr>
        </thead>
        <tbody>
          {findings.map((f, i) => (
            <tr key={i}>
              <td className="nowrap">
                <span className={`badge ${LEVEL_TONE[f.level] ?? ""}`}>{tr(f.level)}</span>
              </td>
              <td className="nowrap small">
                <span className={f.certainty.startsWith(ko("확정")) ? "cert-sure" : "cert-guess"}>{tr(f.certainty)}</span>
              </td>
              <td className="finding-title" title={f.why}>
                {f.title}
                {f.variant && <span className="muted small"> · {f.variant}</span>}
                <div className="muted small mono">{f.rule}</div>
              </td>
              <td className="small f-target">{kind.target(f)}</td>
              <td className="nowrap">{f.location ? <Loc location={f.location} title={f.title} /> : <span className="muted">—</span>}</td>
              <td className="small f-evidence">
                <div className="clamp" title={f.evidence} onClick={(e) => e.currentTarget.classList.toggle("open")}>
                  {f.evidence}
                </div>
                {f.note && <div className="muted">{f.note}</div>}
              </td>
              <td className="small f-advice">{f.advice}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function ExtraTable({ rows }: { rows: Record<string, string>[] }) {
  const header = Array.from(new Set(rows.flatMap((r) => Object.keys(r))));
  return (
    <div className="table-wrap">
      <table className="grid compact">
        <thead>
          <tr>
            {header.map((h) => (
              <th key={h}>{h}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.slice(0, 500).map((r, i) => (
            <tr key={i}>
              {header.map((h) => (
                <td key={h} className={/^[\d,.]+$/.test(r[h] ?? "") ? "num" : "small breakable"}>
                  {r[h]}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
