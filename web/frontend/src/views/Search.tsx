// 검색(FR-24·28·37): 이름 찾기와 본문 전문검색(SQL·URL·거래코드)을 한 번에. 결과에서 바로 흐름·영향도·원문으로.
import { tr } from "../i18n";
import { useState } from "react";
import { api, type FindResult, type NodeDetail, type NodeSummary, type SearchResult } from "../api";
import { go, href } from "../router";
import { Card, EmptyState, KindBadge, Loc, Status, useLoad, useOpenSource } from "../ui";

export function Search({ q, selected }: { q?: string; selected?: string }) {
  const [text, setText] = useState(q ?? "");
  const byName = useLoad(q ? `n|${q}` : null, () => api<FindResult>("nodes", { q, limit: 50 }));
  const byText = useLoad(q ? `t|${q}` : null, () => api<SearchResult>("search", { text: q, limit: 50 }));
  const detail = useLoad(selected ?? null, () => api<NodeDetail>("node", { id: selected }));
  return (
    <div className="stack-v">
      <form
        className="searchbar"
        onSubmit={(e) => {
          e.preventDefault();
          go("search", { q: text.trim() });
        }}
      >
        <input
          autoFocus
          value={text}
          onChange={(e) => setText(e.target.value)}
          placeholder={tr("클래스·메서드·화면·테이블 이름, 컬럼명, URL 조각(tx.do), 거래코드(ACC0102)…")}
        />
        <button type="submit">{tr("검색")}</button>
      </form>
      {!q && <EmptyState icon="⌕" title={tr("이름에 없으면 SQL 본문·화면이 부르는 URL·거래코드 문자열에서도 찾는다.")} />}
      {q && (
        <div className="cols">
          <Card title={tr("이름이 맞는 노드 {0}", { "0": byName.data?.total ?? "" })}>
            <Status state={byName} />
            {byName.data && <Hits nodes={byName.data.nodes} q={q} selected={selected} />}
          </Card>
          <Card title={tr("본문에서 맞은 곳 {0}{1}", { "0": byText.data?.hits.length ?? "", "1": byText.data?.truncated ? "+" : "" })}>
            <Status state={byText} />
            {byText.data && <Hits nodes={byText.data.hits} q={q} selected={selected} />}
          </Card>
        </div>
      )}
      {selected && <Status state={detail} />}
      {detail.data && <Detail n={detail.data} q={q} />}
    </div>
  );
}

function Hits({
  nodes,
  q,
  selected,
}: {
  nodes: (NodeSummary & { field?: string; snippet?: string })[];
  q: string;
  selected?: string;
}) {
  if (!nodes.length) return <div className="muted">{tr("없다")}</div>;
  return (
    <ul className="hits">
      {nodes.map((n) => (
        <li key={n.id + (n.field ?? "")} className={n.id === selected ? "selected" : undefined}>
          <div className="row">
            <KindBadge kind={n.kind} />
            <a href={href("search", { q, node: n.id })}>{n.name}</a>
            <span className="spacer" />
            <Actions n={n} />
          </div>
          <div className="muted small mono">{n.id}</div>
          {n.snippet && (
            <div className="snippet">
              <span className="badge">{n.field}</span> {highlight(n.snippet, q)}
            </div>
          )}
          <Loc location={n.location} title={n.name} />
        </li>
      ))}
    </ul>
  );
}

function Actions({ n }: { n: NodeSummary }) {
  return (
    <span className="actions">
      {n.kind === "ENTRYPOINT" && <a href={href("flow", { entry: n.id })}>{tr("흐름")}</a>}
      {n.kind === "TABLE" ? (
        <a href={href("impact", { table: n.name })}>{tr("영향도")}</a>
      ) : (
        <a href={href("impact", { id: n.id, kinds: "ENTRYPOINT,FUNCTION" })}>{tr("영향도")}</a>
      )}
    </span>
  );
}

function Detail({ n, q }: { n: NodeDetail; q?: string }) {
  const open = useOpenSource();
  const names = Object.fromEntries(n.neighbors.nodes.map((x) => [x.id, x]));
  return (
    <Card
      title={n.name}
      right={
        <span className="row">
          <KindBadge kind={n.kind} />
          <Actions n={n} />
          <button onClick={() => open(n.location, n.name)}>{tr("원문")}</button>
        </span>
      }
    >
      <div className="muted small mono">{n.id}</div>
      <div className="cols">
        <div>
          <h3>{tr("속성")}</h3>
          <table className="grid compact">
            <tbody>
              {Object.entries(n.attributes).map(([k, v]) => (
                <tr key={k}>
                  <td className="mono small">{k}</td>
                  <td className="mono small breakable">{v}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div>
          <h3>{tr("이웃")} {n.neighbors.edges.length}</h3>
          <table className="grid compact">
            <tbody>
              {n.neighbors.edges.map((e, i) => {
                const outgoing = e.from === n.id;
                const other = outgoing ? e.to : e.from;
                return (
                  <tr key={i}>
                    <td className="muted small">{outgoing ? "→" : "←"}</td>
                    <td className="mono small">
                      {e.kind}
                      {e.crud ? ` ${e.crud}` : ""}
                    </td>
                    <td>
                      <a href={href("search", { q, node: other })}>{names[other]?.name ?? other}</a>
                    </td>
                    <td>
                      <Loc location={e.location} title={tr("연결 근거")} />
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </div>
    </Card>
  );
}

function highlight(s: string, q: string) {
  const w = q.trim().split(/\s+/)[0];
  if (!w) return s;
  const i = s.toLowerCase().indexOf(w.toLowerCase());
  if (i < 0) return s;
  return (
    <>
      {s.slice(0, i)}
      <mark>{s.slice(i, i + w.length)}</mark>
      {s.slice(i + w.length)}
    </>
  );
}
