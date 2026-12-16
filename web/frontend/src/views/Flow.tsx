// 업무 흐름 맵(FR-30, UC-2): 화면 하나 → 메서드 → SQL → 테이블, 왼쪽에서 오른쪽으로. 홉마다 근거 파일:줄·신뢰도.
import { tr } from "../i18n";
import { useMemo, useState } from "react";
import { api, type FindResult, type TraceResult } from "../api";
import { GraphView } from "../components/GraphView";
import { toElements } from "../graph";
import { go, href } from "../router";
import { Card, ConfBadge, EmptyState, Loc, PathTail, Status, useLoad, useOpenSource } from "../ui";

export function Flow({ entry, minConfidence }: { entry?: string; minConfidence: string }) {
  const entries = useLoad("entries", () => api<FindResult>("nodes", { kind: "ENTRYPOINT", limit: 500 }));
  const [filter, setFilter] = useState("");
  const trace = useLoad(entry ? `${entry}|${minConfidence}` : null, () =>
    api<TraceResult>("trace", { entry, minConfidence, limit: 100 }),
  );
  const openSource = useOpenSource();
  const t = trace.data;
  const elements = useMemo(() => {
    if (!t) return null;
    const crud = Object.fromEntries(t.endpoints.map((e) => [e.table, e.crud]));
    return toElements(
      t.paths.map((p) => p.hops),
      t.nodes,
      crud,
      { [t.entry]: "entry" },
    );
  }, [t]);
  const list = (entries.data?.nodes ?? []).filter(
    (n) => !filter || (n.name + n.id).toLowerCase().includes(filter.toLowerCase()),
  );
  return (
    <div className="split">
      <aside className="picker">
        <input placeholder={tr("화면 이름·경로로 거르기")} value={filter} onChange={(e) => setFilter(e.target.value)} />
        <Status state={entries} />
        <ul>
          {list.map((n) => (
            <li key={n.id}>
              <a className={n.id === entry ? "active" : undefined} href={href("flow", { entry: n.id, min: minConfidence })}>
                <div>{n.name}</div>
                <PathTail text={n.id.replace(/^[a-z]+:/, "")} />
              </a>
            </li>
          ))}
        </ul>
      </aside>
      <div className="stack-v grow">
        {!entry && <EmptyState icon="←" title={tr("왼쪽에서 화면을 고르면 테이블까지 흐름을 그린다.")} />}
        {entry && (
          <>
            <div className="toolbar">
              <h2 className="title">{t?.nodes[entry]?.name ?? entry}</h2>
              <span className="muted mono small">{entry}</span>
              <span className="spacer" />
              <label className="muted small">
                {tr("신뢰도 하한")}{" "}
                <select value={minConfidence} onChange={(e) => go("flow", { entry, min: e.target.value })}>
                  <option value="low">{tr("낮음(후보 포함)")}</option>
                  <option value="medium">{tr("중간")}</option>
                  <option value="high">{tr("높음만")}</option>
                </select>
              </label>
              <a className="button" href={href("review", { entry })}>
                {tr("패턴 판정 보기")}
              </a>
            </div>
            <Status state={trace} />
            {elements && (
              <GraphView
                elements={elements}
                onNode={(id) => {
                  const loc = t?.nodes[id]?.location;
                  if (loc) openSource(loc, t?.nodes[id]?.name);
                }}
                onEdge={(loc) => loc && openSource(loc, tr("연결 근거"))}
              />
            )}
            {t && (
              <div className="cols">
                <Card title={tr("끝점 테이블 {length}", { length: t.endpoints.length })}>
                  <table className="grid compact">
                    <thead>
                      <tr>
                        <th>{tr("테이블")}</th>
                        <th>CRUD</th>
                        <th>{tr("신뢰도")}</th>
                        <th />
                      </tr>
                    </thead>
                    <tbody>
                      {t.endpoints.map((e) => (
                        <tr key={e.table}>
                          <td>{t.nodes[e.table]?.name ?? e.table}</td>
                          <td className="mono strong">{e.crud}</td>
                          <td>
                            <ConfBadge confidence={e.confidence} candidate={e.confidence === "low"} />
                          </td>
                          <td>
                            <a href={href("impact", { table: t.nodes[e.table]?.name })}>{tr("영향도 →")}</a>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </Card>
                <Card title={tr("경로 {length}{1}", { length: t.paths.length, "1": t.truncated ? tr("+ (잘림)") : "" })}>
                  <ol className="paths">
                    {t.paths.map((p, i) => (
                      <li key={i}>
                        <ConfBadge confidence={p.confidence} candidate={p.confidence === "low"} />
                        <ol className="hops">
                          {p.hops.map((h, j) => (
                            <li key={j}>
                              <span className="hop-kind">{h.kind}</span>
                              {h.tx && <span className="badge tx">{h.tx}</span>}
                              <span>{t.nodes[h.to]?.name ?? h.to}</span>
                              <Loc location={h.location} title={tr("연결 근거")} />
                              {h.confidence !== "high" && <ConfBadge confidence={h.confidence} />}
                            </li>
                          ))}
                        </ol>
                      </li>
                    ))}
                  </ol>
                </Card>
              </div>
            )}
            {t?.sqlWithoutTables && t.sqlWithoutTables.length > 0 && (
              <Card title={tr("테이블 없는 SQL {length}", { length: t.sqlWithoutTables.length })}>
                <p className="muted small">
                  {tr("이 화면에서 닿지만 테이블로 이어지지 않아 흐름 그림에는 없는 SQL — 채번 시퀀스·프로시저·동적 SQL 이다.")}
                </p>
                <table className="grid compact">
                  <thead>
                    <tr>
                      <th>SQL</th>
                      <th>{tr("까닭")}</th>
                      <th>{tr("부르는 곳")}</th>
                      <th>{tr("신뢰도")}</th>
                      <th />
                    </tr>
                  </thead>
                  <tbody>
                    {t.sqlWithoutTables.map((q) => (
                      <tr key={q.sql}>
                        <td className="mono">
                          {t.nodes[q.sql]?.name ?? q.sql}
                          {q.type && <span className="muted small"> {q.type}</span>}
                        </td>
                        <td>{q.reason}</td>
                        <td className="mono small">{t.nodes[q.via]?.name ?? q.via}</td>
                        <td>
                          <ConfBadge confidence={q.confidence} candidate={q.confidence === "low"} />
                        </td>
                        <td>
                          <Loc location={q.location} title={t.nodes[q.sql]?.name ?? "SQL"} />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </Card>
            )}
          </>
        )}
      </div>
    </div>
  );
}
