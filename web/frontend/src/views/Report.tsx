// 변경 영향도 리포트(FR-100~104, UC-14): 변경요청 목록 또는 두 커밋의 git diff → 테스트 대상(위험도 순)·영향 화면(패턴)·
// 거래(MCI)·테이블 CRUD·함께 고칠 코드·경고. 심의 첨부용 Markdown·HTML·엑셀 내려받기.
import { tr } from "../i18n";
import { createColumnHelper } from "@tanstack/react-table";
import { useEffect, useMemo, useState } from "react";
import {
  apiMulti,
  apiUrl,
  type ImpactReport,
  type ReportItem,
  type ReportScreen,
  type ReportTx,
  type TestTarget,
} from "../api";
import { DataTable } from "../components/DataTable";
import { GraphView } from "../components/GraphView";
import { pathIds, toElements } from "../graph";
import { go, href } from "../router";
import { Card, ConfBadge, EmptyState, Loc, Status, useLoad } from "../ui";

export interface ReportParams {
  changes?: string;
  base?: string;
  head?: string;
}

const EXAMPLES: { label: string; text: string }[] = [
  { label: tr("컬럼 변경"), text: "column:TB_ACCOUNT.BALANCE" },
  { label: tr("Service 수정"), text: "AccountServiceImpl#getAccountList" },
  { label: tr("MCI 전문 변경"), text: "file:bank-core/src/main/resources/mci/layout/ACC0102.xml" },
  { label: tr("URL·거래코드"), text: "url:/account/balance.do\ntx:TR0201" },
];

export function Report(p: ReportParams) {
  const [text, setText] = useState(p.changes ?? "");
  const [base, setBase] = useState(p.base ?? "");
  const [head, setHead] = useState(p.head ?? "");
  useEffect(() => {
    setText(p.changes ?? "");
    setBase(p.base ?? "");
    setHead(p.head ?? "");
  }, [p.changes, p.base, p.head]);
  const specs = (p.changes ?? "").split("\n").map((s) => s.trim()).filter(Boolean);
  const params = { change: specs, base: p.base, head: p.head };
  const key = specs.length || p.base ? JSON.stringify(params) : null;
  const report = useLoad(key, () => apiMulti<ImpactReport>("impact-report", { ...params, limit: "500" }));
  const [selected, setSelected] = useState<string>();
  const r = report.data;

  const elements = useMemo(() => {
    if (!r) return null;
    const roles: Record<string, string> = {};
    for (const q of r.requests) for (const n of q.nodes) roles[n.startsWith("column:") ? "table:" + n.slice(7).split(".")[0] : n] = "target";
    const paths = [...r.screens, ...r.transactions, ...r.tables, ...r.code].map((i) => i.evidence);
    return toElements(paths, r.nodes, {}, roles);
  }, [r]);
  const highlight = useMemo(() => {
    if (!r || !selected) return null;
    const all: ReportItem[] = [...r.screens, ...r.transactions, ...r.tables, ...r.code];
    const hit = all.find((i) => i.id === selected);
    return hit ? pathIds(hit.evidence) : null;
  }, [r, selected]);

  const submit = () => go("report", { changes: text.trim() || undefined, base: base.trim() || undefined, head: head.trim() || undefined });
  const exportUrl = (format: string) => apiUrl("impact-report/export", { ...params, format });

  return (
    <div className="stack-v">
      <Card title={tr("변경 입력")} right={<span className="muted small">{tr("한 줄에 하나 · 변경 목록과 git diff 를 함께 넣어도 된다")}</span>}>
        <div className="report-input">
          <textarea
            value={text}
            onChange={(e) => setText(e.target.value)}
            rows={4}
            spellCheck={false}
            placeholder={tr("예시 — 한 줄에 하나:") + "\ncolumn:TB_ACCOUNT.BALANCE\ntable:TB_FEE_RULE\nAccountServiceImpl#getAccountList\nurl:/account/list.do\ntx:AC0101\nfile:bank-core/src/main/resources/mci/layout/ACC0102.xml"}
            onKeyDown={(e) => {
              if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) submit();
            }}
          />
          <div className="report-side">
            <label>
              git base <input value={base} onChange={(e) => setBase(e.target.value)} placeholder={tr("커밋·브랜치")} />
            </label>
            <label>
              git head <input value={head} onChange={(e) => setHead(e.target.value)} placeholder={tr("비우면 작업 트리")} />
            </label>
            <button className="primary" onClick={submit}>
              {tr("리포트 만들기")}
            </button>
            <div className="examples">
              {tr("예시:")}{" "}
              {EXAMPLES.map((x) => (
                <button key={x.label} className="link" onClick={() => setText(x.text)}>
                  {x.label}
                </button>
              ))}
            </div>
          </div>
        </div>
      </Card>
      {!key && <EmptyState icon="✎" title={tr("변경(컬럼·테이블·메서드·URL·거래코드·파일)을 적거나 git 커밋 두 개를 넣고 \"리포트 만들기\"를 누른다.")} />}
      <Status state={report} />
      {r && (
        <>
          <div className="toolbar wrap">
            <span className="summary-line">
              {Object.entries(r.meta)
                .map(([k, v]) => `${k} ${v}`)
                .join(" · ")}
            </span>
            <span className="spacer" />
            <span className="muted small">{tr("심의 첨부")}</span>
            <a className="button" href={exportUrl("xlsx")} download>
              {tr("엑셀")}
            </a>
            <a className="button" href={exportUrl("html")} download>
              HTML
            </a>
            <a className="button" href={exportUrl("md")} download>
              Markdown
            </a>
          </div>
          <div className="kpis">
            <Kpi label={tr("영향 화면")} value={r.summary.screens} note={tr("비정형 {irregular}", { irregular: r.summary.irregular })} />
            <Kpi label={tr("영향 거래")} value={r.summary.transactions} note={`MCI ${r.summary.mci}`} />
            <Kpi label={tr("테이블")} value={r.summary.tables} />
            <Kpi label={tr("함께 고칠 코드")} value={r.summary.code} tone={r.summary.code > 0 ? "warn" : undefined} />
            <Kpi label={tr("테스트 대상")} value={r.summary.tests} note={tr("위험 높음 {highRisk}", { highRisk: r.summary.highRisk })} tone={r.summary.highRisk > 0 ? "bad" : undefined} />
            <Kpi label={tr("추적 불가")} value={r.summary.unresolved} tone={r.summary.unresolved > 0 ? "warn" : undefined} />
          </div>
          {r.warnings.length > 0 && (
            <div className="notice warn-box">
              {r.warnings.map((w) => (
                <div key={w}>⚠ {w}</div>
              ))}
            </div>
          )}
          <Card title={tr("테스트 대상 — 위험도 순")} right={<span className="muted small">{tr("점수 = 화면 수×10(≤30) + 데이터 변경 40 + 비정형 20 + MCI 10")}</span>}>
            <DataTable data={r.tests} columns={testColumns} rowKey={(t) => t.id} selected={selected} onRowClick={(t) => setSelected(selected === t.id ? undefined : t.id)} />
          </Card>
          <div className="cols wide-left">
            <Card title={tr("근거 경로")} right={<span className="muted small">{tr("빨간 테두리 = 변경 지점 · 행을 누르면 그 경로만")}</span>}>
              {elements && <GraphView elements={elements} highlight={highlight} height={520} />}
            </Card>
            <Card title={tr("영향 화면 ({length})", { length: r.screens.length })}>
              <DataTable data={r.screens} columns={screenColumns} rowKey={(s) => s.id} selected={selected} onRowClick={(s) => setSelected(selected === s.id ? undefined : s.id)} />
            </Card>
          </div>
          <Card title={tr("영향 거래 ({length})", { length: r.transactions.length })}>
            <DataTable data={r.transactions} columns={txColumns} rowKey={(t) => t.id} selected={selected} onRowClick={(t) => setSelected(selected === t.id ? undefined : t.id)} />
          </Card>
          <div className="cols">
            <Card title={tr("테이블 CRUD ({length})", { length: r.tables.length })}>
              <DataTable data={r.tables} columns={itemColumns(tr("테이블"))} rowKey={(t) => t.id} selected={selected} onRowClick={(t) => setSelected(selected === t.id ? undefined : t.id)} />
            </Card>
            <Card title={tr("함께 고칠 코드 ({length})", { length: r.code.length })} right={<span className="muted small">{tr("같은 전문 길이·필드 이름을 박아 둔 곳")}</span>}>
              <DataTable data={r.code} columns={itemColumns(tr("코드"))} rowKey={(t) => t.id} selected={selected} onRowClick={(t) => setSelected(selected === t.id ? undefined : t.id)} />
            </Card>
          </div>
          <Card title={tr("변경요청 해석")}>
            <table className="grid compact">
              <thead>
                <tr>
                  <th>{tr("종류")}</th>
                  <th>{tr("변경")}</th>
                  <th>{tr("상태")}</th>
                  <th>{tr("설명")}</th>
                  <th>{tr("변경 지점")}</th>
                </tr>
              </thead>
              <tbody>
                {r.requests.map((q) => (
                  <tr key={q.spec}>
                    <td>
                      <span className="badge">{q.kind}</span>
                    </td>
                    <td className="mono small">{q.spec}</td>
                    <td>{q.resolved ? <span className="badge conf-high">{tr("풀림")}</span> : <span className="badge warn">{tr("추적 불가")}</span>}</td>
                    <td className="small">{q.note}</td>
                    <td className="mono small">{q.nodes.join(", ")}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </Card>
        </>
      )}
    </div>
  );
}

function Kpi({ label, value, note, tone }: { label: string; value: number; note?: string; tone?: "warn" | "bad" }) {
  return (
    <div className={`kpi ${tone ?? ""}`}>
      <div className="kpi-label">{label}</div>
      <div className="kpi-value">{value}</div>
      {note && <div className="kpi-note">{note}</div>}
    </div>
  );
}

const RISK_CLASS: Record<string, string> = { 높음: "risk-high", 중간: "risk-mid", 낮음: "risk-low" };

/** CRUD 글자. `by` 가 있으면 글자마다 그 글자를 만든 SQL 을 말풍선으로(D-086). */
export function CrudLetters({ crud, by }: { crud: string; by?: Record<string, string[]> }) {
  if (!crud) return <span className="muted">—</span>;
  return (
    <span className="crud">
      {crud.split("").map((c) => (
        <span key={c} className={`crud-${c}`} title={by?.[c]?.join("\n")}>
          {c}
        </span>
      ))}
    </span>
  );
}

const tc = createColumnHelper<TestTarget>();
const testColumns = [
  tc.accessor("rank", { header: "#", cell: (c) => <span className="muted">{c.getValue()}</span> }),
  tc.accessor("risk", {
    header: tr("위험도"),
    cell: (c) => (
      <span className={`badge ${RISK_CLASS[c.row.original.level]}`} title={c.row.original.factors.join("\n")}>
        {tr(c.row.original.level)} {c.getValue()}
      </span>
    ),
  }),
  tc.accessor("id", {
    header: tr("거래·화면"),
    cell: (c) => (
      <div>
        <span className={c.getValue().includes(":") ? "mono small" : "badge tx"}>{c.getValue()}</span>
        {c.row.original.candidate && <span className="badge candidate">{tr("후보")}</span>}
        <div className="muted small">{c.row.original.name}</div>
      </div>
    ),
  }),
  tc.accessor("crud", { header: "CRUD", cell: (c) => <CrudLetters crud={c.getValue()} /> }),
  tc.accessor("factors", {
    header: tr("근거"),
    enableSorting: false,
    cell: (c) => (
      <ul className="plain small">
        {c.getValue().map((f) => (
          <li key={f}>{f}</li>
        ))}
      </ul>
    ),
  }),
  tc.accessor("scenarios", {
    header: tr("확인 시나리오"),
    enableSorting: false,
    cell: (c) => (
      <ul className="plain small">
        {c.getValue().map((f) => (
          <li key={f}>{f}</li>
        ))}
      </ul>
    ),
  }),
  tc.accessor("existingTests", {
    header: tr("기존 테스트"),
    enableSorting: false,
    cell: (c) => (c.getValue().length ? <span className="mono small">{c.getValue().join(", ")}</span> : <span className="muted small">{tr("없음")}</span>),
  }),
];

const sc = createColumnHelper<ReportScreen>();
const screenColumns = [
  sc.accessor("name", {
    header: tr("화면"),
    cell: (c) => (
      <div>
        <div>{c.getValue()}</div>
        <div className="muted small mono">{c.row.original.url || c.row.original.id}</div>
      </div>
    ),
  }),
  sc.accessor("crud", { header: "CRUD", cell: (c) => <CrudLetters crud={c.getValue()} by={c.row.original.crudBy} /> }),
  sc.accessor("pattern", {
    header: tr("패턴"),
    cell: (c) => (
      <div className="small">
        {c.getValue() ? <span title={c.row.original.patternName}>{c.getValue()}</span> : <span className="muted">{tr("미분류")}</span>}{" "}
        {c.row.original.match && <span className="muted">{c.row.original.rate}%</span>}{" "}
        {c.row.original.irregular && (
          <a className="badge warn" href={href("review", { entry: c.row.original.id })} onClick={(e) => e.stopPropagation()}>
            {tr("비정형")}
          </a>
        )}
      </div>
    ),
  }),
  sc.accessor((s) => s.txCodes.join(" "), {
    id: "tx",
    header: tr("거래"),
    cell: (c) =>
      c.row.original.txCodes.map((t) => (
        <span key={t} className="badge tx">
          {t}
        </span>
      )),
  }),
  sc.accessor("confidence", { header: tr("신뢰도"), cell: (c) => <ConfBadge confidence={c.getValue()} candidate={c.row.original.candidate} /> }),
  sc.display({
    id: "go",
    header: "",
    cell: (c) => (
      <a className="nowrap" href={href("flow", { entry: c.row.original.id })} onClick={(e) => e.stopPropagation()}>
        {tr("흐름 →")}
      </a>
    ),
  }),
];

const xc = createColumnHelper<ReportTx>();
const txColumns = [
  xc.accessor("id", { header: tr("거래코드"), cell: (c) => <span className="badge tx">{c.getValue()}</span> }),
  xc.accessor("name", { header: tr("받는 코드") }),
  xc.accessor("crud", { header: "CRUD", cell: (c) => <CrudLetters crud={c.getValue()} by={c.row.original.crudBy} /> }),
  xc.accessor("mci", { header: "MCI", cell: (c) => (c.getValue() ? <span className="badge kind-QUERY">{c.getValue()}</span> : <span className="muted">—</span>) }),
  xc.accessor((t) => t.usedBy.length, { id: "used", header: tr("쓰는 화면"), cell: (c) => <span title={c.row.original.usedBy.join("\n")}>{c.getValue()}</span> }),
  xc.accessor((t) => t.touches.join(", "), { id: "tables", header: tr("테이블"), cell: (c) => <span className="small">{c.getValue().replace(/table:/g, "")}</span> }),
  xc.accessor("confidence", { header: tr("신뢰도"), cell: (c) => <ConfBadge confidence={c.getValue()} candidate={c.row.original.candidate} /> }),
  xc.accessor("location", { header: tr("위치"), enableSorting: false, cell: (c) => <Loc location={c.getValue()} title={c.row.original.name} /> }),
];

function itemColumns(what: string) {
  const ic = createColumnHelper<ReportItem>();
  return [
    ic.accessor("name", {
      header: what,
      cell: (c) => (
        <div>
          <div>{c.getValue()}</div>
          <div className="muted small mono">{c.row.original.id}</div>
        </div>
      ),
    }),
    ic.accessor("crud", { header: "CRUD", cell: (c) => <CrudLetters crud={c.getValue()} by={c.row.original.crudBy} /> }),
    ic.accessor("confidence", { header: tr("신뢰도"), cell: (c) => <ConfBadge confidence={c.getValue()} candidate={c.row.original.candidate} /> }),
    ic.accessor("location", { header: tr("위치"), enableSorting: false, cell: (c) => <Loc location={c.getValue()} title={c.row.original.name} /> }),
  ];
}
