// CRUD 매트릭스(FR-23·36, UC-5): 화면 또는 거래코드 × 테이블. 칸을 누르면 그 칸의 컬럼별 CRUD 와 SQL(컬럼 드릴다운).
import { tr } from "../i18n";
import { useState } from "react";
import { api, apiUrl, type CrudMatrix, type CrudRow } from "../api";
import { go, href } from "../router";
import { Card, Loc, PathTail, Status, useLoad } from "../ui";
import { CrudLetters } from "./Report";

export interface CrudParams {
  table?: string;
  rows: string;
}

export function Crud(p: CrudParams) {
  const matrix = useLoad("crud", () => api<CrudMatrix>("crud-matrix"));
  const [cell, setCell] = useState<{ row: string; table: string }>();
  const detail = useLoad(cell ? cell.table : null, () =>
    api<CrudMatrix>("crud-matrix", { table: cell!.table, columns: "true" }),
  );
  const m = matrix.data;
  const rows: CrudRow[] = m ? (p.rows === "transactions" ? m.transactions : m.screens) : [];
  const tables = m ? (p.table ? m.tables.filter((t) => t === p.table) : m.tables) : [];
  const shown = p.table ? rows.filter((r) => r.cells[p.table!]) : rows;
  const detailRow = detail.data && cell ? [...detail.data.screens, ...detail.data.transactions].find((r) => r.id === cell.row) : undefined;
  const detailCell = detailRow && cell ? detailRow.cells[cell.table] : undefined;
  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <div className="seg">
          <button className={p.rows !== "transactions" ? "on" : undefined} onClick={() => go("crud", { rows: "screens", table: p.table })}>
            {tr("화면 × 테이블")}
          </button>
          <button className={p.rows === "transactions" ? "on" : undefined} onClick={() => go("crud", { rows: "transactions", table: p.table })}>
            {tr("거래 × 테이블")}
          </button>
        </div>
        <label>
          {tr("테이블")}{" "}
          <select value={p.table ?? ""} onChange={(e) => go("crud", { rows: p.rows, table: e.target.value || undefined })}>
            <option value="">{tr("전체")}</option>
            {m?.tables.map((t) => (
              <option key={t} value={t}>
                {t.replace(/^table:/, "")}
              </option>
            ))}
          </select>
        </label>
        <span className="crud-legend small">
          <CrudLetters crud="CRUD" /> {tr("등록·조회·변경·삭제 ·")} <span className="cand-mark">?</span> {tr("후보")}
        </span>
        <span className="spacer" />
        <a className="button" href={apiUrl("crud-matrix/export", { format: "xlsx" })} download>
          {tr("엑셀(컬럼 포함)")}
        </a>
        <a className="button" href={apiUrl("crud-matrix/export", { format: "csv", rows: p.rows })} download>
          CSV
        </a>
      </div>
      <Status state={matrix} />
      {m && (
        <div className={`cols main-side ${cell ? "" : "idle"}`}>
          <Card title={tr("{0} {length} × 테이블 {length2}", { "0": p.rows === "transactions" ? tr("거래") : tr("화면"), length: shown.length, length2: tables.length })}>
            <div className="table-wrap tall">
              <table className="grid matrix">
                <thead>
                  <tr>
                    <th className="sticky-col">{p.rows === "transactions" ? tr("거래코드") : tr("화면")}</th>
                    {tables.map((t) => (
                      <th key={t} className="center">
                        <a href={href("impact", { table: t.replace(/^table:/, ""), kinds: "ENTRYPOINT" })} title={tr("이 테이블의 영향도")}>
                          {t.replace(/^table:/, "")}
                        </a>
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {shown.map((r) => (
                    <tr key={r.id}>
                      <td className="sticky-col">
                        {p.rows === "transactions" ? (
                          <>
                            <span className="badge tx">{r.id}</span> <span className="muted small">{r.name}</span>
                          </>
                        ) : (
                          <a href={href("flow", { entry: r.id })} title={r.id}>
                            {r.name}
                            <PathTail text={r.id} />
                          </a>
                        )}
                      </td>
                      {tables.map((t) => {
                        const c = r.cells[t];
                        const on = cell?.row === r.id && cell?.table === t;
                        return (
                          <td
                            key={t}
                            className={`center cell ${c ? "has" : ""} ${on ? "on" : ""}`}
                            onClick={c ? () => setCell(on ? undefined : { row: r.id, table: t }) : undefined}
                          >
                            {c && (
                              <>
                                <CrudLetters crud={c.crud} />
                                {c.candidate && <span className="cand-mark">?</span>}
                              </>
                            )}
                          </td>
                        );
                      })}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Card>
          <Card title={tr("컬럼 드릴다운")}>
            {!cell && <div className="muted">{tr("칸을 누르면 그 화면·거래가 그 테이블의 어떤 컬럼을 무엇으로 쓰는지 보인다.")}</div>}
            {cell && <Status state={detail} />}
            {cell && detailCell && (
              <div className="stack-v">
                <div>
                  <strong>{detailRow!.name}</strong> → <strong>{cell.table.replace(/^table:/, "")}</strong> <CrudLetters crud={detailCell.crud} />
                </div>
                <table className="grid compact">
                  <thead>
                    <tr>
                      <th>{tr("컬럼")}</th>
                      <th>CRUD</th>
                    </tr>
                  </thead>
                  <tbody>
                    {Object.entries(detailCell.columns ?? {}).map(([col, crud]) => (
                      <tr key={col}>
                        <td className="mono">{col === "*" ? tr("* (전체 컬럼)") : col}</td>
                        <td>
                          <CrudLetters crud={crud} />
                        </td>
                      </tr>
                    ))}
                    {Object.keys(detailCell.columns ?? {}).length === 0 && (
                      <tr>
                        <td colSpan={2} className="muted">
                          {tr("컬럼을 모른다(SQL 을 정규식으로만 읽었다)")}
                        </td>
                      </tr>
                    )}
                  </tbody>
                </table>
                <div className="small">
                  <div className="muted">SQL</div>
                  {(detailCell.queries ?? []).map((q) => (
                    <div key={q} className="mono">
                      {q}
                    </div>
                  ))}
                </div>
                <div className="small">
                  {tr("위치")} <Loc location={detailRow!.location} title={detailRow!.name} />
                </div>
              </div>
            )}
          </Card>
        </div>
      )}
    </div>
  );
}
