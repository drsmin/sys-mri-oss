// 영향도(FR-20·21·31, UC-1): 테이블(·컬럼) 또는 노드를 바꾸면 영향받는 화면·메서드. 항목마다 근거 경로·신뢰도·후보 표시.
import { tr } from "../i18n";
import { createColumnHelper } from "@tanstack/react-table";
import { useMemo, useState } from "react";
import { api, KIND_LABEL, type ImpactHit, type ImpactResult, type TableInfo } from "../api";
import { DataTable } from "../components/DataTable";
import { GraphView } from "../components/GraphView";
import { impactCsv, pathIds, toElements } from "../graph";
import { go, href } from "../router";
import { Card, ConfBadge, EmptyState, KindBadge, Loc, PathTail, Status, useLoad } from "../ui";

export interface ImpactParams {
  table?: string;
  column?: string;
  id?: string;
  kinds: string;
}

const col = createColumnHelper<ImpactHit>();

export function Impact(p: ImpactParams) {
  const tables = useLoad("tables", () => api<{ tables: TableInfo[] }>("tables"));
  const key = p.table || p.id ? JSON.stringify(p) : null;
  const impact = useLoad(key, () =>
    api<ImpactResult>("impact", {
      table: p.table,
      column: p.column,
      id: p.table ? undefined : p.id,
      kinds: p.kinds,
      limit: 200,
    }),
  );
  const [selected, setSelected] = useState<string>();
  const r = impact.data;
  const elements = useMemo(() => {
    if (!r) return null;
    const roles: Record<string, string> = {};
    const target = r.target.startsWith("table:") ? r.target.split(".")[0] : r.target;
    roles[target] = "target";
    return toElements(
      r.hits.map((h) => h.path),
      r.nodes,
      {},
      roles,
    );
  }, [r]);
  const highlight = useMemo(() => {
    const hit = r?.hits.find((h) => h.id === selected);
    return hit ? pathIds(hit.path) : null;
  }, [r, selected]);
  const current = tables.data?.tables.find((t) => t.name === p.table);
  const nav = (next: Partial<ImpactParams>) => {
    const q = { ...p, ...next };
    go("impact", { table: q.table, column: q.column, id: q.table ? undefined : q.id, kinds: q.kinds });
  };
  const columns = [
    col.accessor("name", {
      header: tr("영향 노드"),
      cell: (c) => (
        <div>
          <div>{c.getValue()}</div>
          <PathTail text={c.row.original.id} />
        </div>
      ),
    }),
    col.accessor("kind", { header: tr("종류"), cell: (c) => <KindBadge kind={c.getValue()} /> }),
    col.accessor("confidence", {
      header: tr("신뢰도"),
      cell: (c) => <ConfBadge confidence={c.getValue()} candidate={c.row.original.candidate} />,
    }),
    col.accessor((h) => h.path.length, { id: "hops", header: tr("홉") }),
    col.accessor("location", {
      header: tr("위치"),
      enableSorting: false,
      cell: (c) => <Loc location={c.getValue()} title={c.row.original.name} />,
    }),
    col.display({
      id: "go",
      header: "",
      cell: (c) =>
        c.row.original.kind === "ENTRYPOINT" ? (
          <a className="nowrap" href={href("flow", { entry: c.row.original.id })} onClick={(e) => e.stopPropagation()}>
            {tr("흐름 →")}
          </a>
        ) : null,
    }),
  ];
  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <label>
          {tr("테이블")}{" "}
          <select value={p.table ?? ""} onChange={(e) => nav({ table: e.target.value || undefined, column: undefined, id: undefined })}>
            <option value="">{tr("— 고른다 —")}</option>
            {tables.data?.tables.map((t) => (
              <option key={t.id} value={t.name}>
                {t.name} {tr("(읽기")} {t.reads} {tr("· 쓰기")} {t.writes})
              </option>
            ))}
          </select>
        </label>
        <label>
          {tr("컬럼")}{" "}
          <select value={p.column ?? ""} disabled={!current} onChange={(e) => nav({ column: e.target.value || undefined })}>
            <option value="">{tr("(테이블 전체)")}</option>
            {current?.columns.map((c) => (
              <option key={c} value={c}>
                {c}
              </option>
            ))}
          </select>
        </label>
        <label>
          {tr("보기")}{" "}
          <select value={p.kinds} onChange={(e) => nav({ kinds: e.target.value })}>
            <option value="ENTRYPOINT">{tr("화면만")}</option>
            <option value="ENTRYPOINT,FUNCTION">{tr("화면 + 메서드")}</option>
            <option value="all">{tr("전부(SQL 포함)")}</option>
          </select>
        </label>
        {p.id && !p.table && (
          <span className="chip">
            {tr("노드")} <span className="mono">{p.id}</span>
          </span>
        )}
        <span className="spacer" />
        {r && (
          <button onClick={() => downloadCsv(r)} title={tr("엑셀에서 열 수 있는 CSV(UTF-8)")}>
            {tr("CSV 내보내기")}
          </button>
        )}
      </div>
      {!key && <EmptyState icon="◎" title={tr("테이블(·컬럼)을 고르거나, 검색에서 노드의 \"영향도\"를 누른다.")} />}
      <Status state={impact} />
      {r && (
        <>
          <div className="summary-line">
            <strong>{r.target.replace(/^table:/, "")}</strong> {tr("을(를) 바꾸면 영향")} <strong>{r.total}</strong>{tr("건")}
            {r.truncated && <span className="badge warn">{tr("상위")} {r.hits.length}{tr("건만")}</span>}
            {" · "}
            {Object.entries(countBy(r.hits, (h) => h.kind))
              .map(([k, v]) => `${KIND_LABEL[k] ?? k} ${v}`)
              .join(" · ")}
            {" · "}
            <span className={r.hits.some((h) => h.candidate) ? "warn-text" : undefined}>
              {tr("후보")} {r.hits.filter((h) => h.candidate).length}{tr("건")}
            </span>
          </div>
          <div className="cols wide-left">
            <Card title={tr("근거 경로")} right={<span className="muted small">{tr("행을 누르면 그 경로만 강조")}</span>}>
              {elements && <GraphView elements={elements} highlight={highlight} height={460} />}
            </Card>
            <Card title={tr("영향 목록")}>
              <DataTable
                data={r.hits}
                columns={columns}
                rowKey={(h) => h.id}
                selected={selected}
                onRowClick={(h) => setSelected(selected === h.id ? undefined : h.id)}
              />
            </Card>
          </div>
        </>
      )}
    </div>
  );
}

function countBy<T>(xs: T[], key: (x: T) => string): Record<string, number> {
  const m: Record<string, number> = {};
  for (const x of xs) m[key(x)] = (m[key(x)] ?? 0) + 1;
  return m;
}

function downloadCsv(r: ImpactResult) {
  const blob = new Blob([impactCsv(r)], { type: "text/csv;charset=utf-8" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = `impact-${r.target.replace(/[^\w.-]+/g, "_")}.csv`;
  a.click();
  URL.revokeObjectURL(a.href);
}
