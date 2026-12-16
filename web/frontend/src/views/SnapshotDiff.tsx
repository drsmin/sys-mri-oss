// 스냅샷 비교(D-088): 같은 시스템 두 스냅샷의 그래프 차이(MCP diff_snapshots 와 같은 답) + 결과서 단위 비교(mri-diff, serve --prev).
import { tr } from "../i18n";
import { useEffect, useState } from "react";
import {
  api,
  EDGE_LABEL,
  KIND_LABEL,
  type DiffEdge,
  type DiffNode,
  type DiffTotals,
  type MriDiff,
  type SnapshotChoices,
  type SnapshotDiff,
} from "../api";
import { go, href } from "../router";
import { Card, ConfBadge, EmptyState, KindBadge, Loc, Status, useLoad } from "../ui";
import { DiffCard } from "./Summary";
import { short } from "./Difficulty";

export type ListKey = "addedNodes" | "removedNodes" | "changedNodes" | "addedEdges" | "removedEdges" | "changedEdges";

export const LISTS: { key: ListKey; label: string; group: "nodes" | "edges"; part: keyof DiffTotals }[] = [
  { key: "addedNodes", label: tr("노드 추가"), group: "nodes", part: "added" },
  { key: "removedNodes", label: tr("노드 삭제"), group: "nodes", part: "removed" },
  { key: "changedNodes", label: tr("노드 변경"), group: "nodes", part: "changed" },
  { key: "addedEdges", label: tr("연결 추가"), group: "edges", part: "added" },
  { key: "removedEdges", label: tr("연결 삭제"), group: "edges", part: "removed" },
  { key: "changedEdges", label: tr("연결 변경"), group: "edges", part: "changed" },
];

/** 종류별 표 행: 노드 종류 먼저, 연결 종류 다음. 셋 다 0 인 종류는 뺀다. */
export function kindRows(d: SnapshotDiff): { kind: string; label: string; edge: boolean; t: DiffTotals }[] {
  const rows: { kind: string; label: string; edge: boolean; t: DiffTotals }[] = [];
  const add = (m: Record<string, DiffTotals> | undefined, edge: boolean) => {
    for (const [kind, t] of Object.entries(m ?? {})) {
      if (t.added + t.removed + t.changed === 0) continue;
      rows.push({ kind, label: (edge ? EDGE_LABEL : KIND_LABEL)[kind] ?? kind, edge, t });
    }
  };
  add(d.nodesByKind, false);
  add(d.edgesByKind, true);
  return rows;
}

/** 탭 이름 옆 수: 거르개가 없으면 전체 수, 있으면 실린 행 수(잘렸으면 +). */
export function listCount(d: SnapshotDiff, key: ListKey, filtered: boolean): string {
  const spec = LISTS.find((l) => l.key === key)!;
  const rows = d[key]?.length ?? 0;
  if (!filtered) return String(d[spec.group]?.[spec.part] ?? rows);
  return d.truncated && rows > 0 ? `${rows}+` : String(rows);
}

const NODE_WHAT: Record<string, string> = { name: tr("이름"), file: tr("파일"), kind: tr("종류"), language: tr("언어"), attributes: tr("속성") };

export interface SnapshotDiffParams {
  base?: string;
  head?: string;
  kind?: string;
  list: string;
}

export function SnapshotDiffView(p: SnapshotDiffParams) {
  const choices = useLoad("snapshots", () => api<SnapshotChoices>("snapshots"));
  const params = { base: p.base, head: p.head, kind: p.kind, limit: 200 };
  const diff = useLoad(JSON.stringify(params), () => api<SnapshotDiff>("snapshot-diff", params));
  const mri = useLoad("mri-diff", () => api<MriDiff>("mri-diff"));
  const [base, setBase] = useState(p.base ?? "");
  const [head, setHead] = useState(p.head ?? "");
  const [kind, setKind] = useState(p.kind ?? "");
  useEffect(() => {
    setBase(p.base ?? "");
    setHead(p.head ?? "");
    setKind(p.kind ?? "");
  }, [p.base, p.head, p.kind]);
  const list = (LISTS.find((l) => l.key === p.list) ?? LISTS[0]).key;
  const nav = (o: Partial<Record<"base" | "head" | "kind" | "list", string>>) =>
    go("diff", { base: p.base, head: p.head, kind: p.kind, list, ...o });
  const c = choices.data;
  const d = diff.data;
  const headIsCurrent = !!d && !!c && d.head === c.current;
  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <h1 className="title">{tr("스냅샷 비교")}</h1>
        <label className="small">
          {tr("기준")}{" "}
          <select value={base} onChange={(e) => setBase(e.target.value)}>
            <option value="">{autoBaseLabel(c)}</option>
            {c?.snapshots.map((s) => (
              <option key={s.id} value={s.id}>
                {s.id} · {s.savedAt.slice(0, 10)}
              </option>
            ))}
          </select>
        </label>
        <span className="muted">→</span>
        <label className="small">
          {tr("대상")}{" "}
          <select value={head} onChange={(e) => setHead(e.target.value)}>
            <option value="">{c ? tr("지금 스냅샷 ({current})", { current: c.current }) : tr("지금 스냅샷")}</option>
            {c?.snapshots
              .filter((s) => !s.current)
              .map((s) => (
                <option key={s.id} value={s.id}>
                  {s.id} · {s.savedAt.slice(0, 10)}
                </option>
              ))}
          </select>
        </label>
        <label className="small">
          {tr("목록 종류")}{" "}
          <select value={kind} onChange={(e) => setKind(e.target.value)}>
            <option value="">{tr("전부")}</option>
            <optgroup label={tr("노드")}>
              {Object.entries(KIND_LABEL).map(([k, l]) => (
                <option key={k} value={k}>
                  {l}
                </option>
              ))}
            </optgroup>
            <optgroup label={tr("연결")}>
              {Object.entries(EDGE_LABEL).map(([k, l]) => (
                <option key={k} value={k}>
                  {l}
                </option>
              ))}
            </optgroup>
          </select>
        </label>
        <button
          className="primary"
          onClick={() => nav({ base: base || undefined, head: head || undefined, kind: kind || undefined })}
        >
          {tr("비교")}
        </button>
        <span className="muted small">
          {tr("노드는 id, 연결은 출발·종류·도착으로 짝짓는다. 같은 파일 안 줄만 옮긴 것은 변화가 아니다 — MCP diff_snapshots 와 같은 답")}
        </span>
      </div>
      <Status state={choices} />
      <Status state={diff} />
      {d && !d.available && (
        <EmptyState
          icon="⇄"
          title={tr("비교할 지난 스냅샷이 없습니다")}
          hint={
            d.snapshots && d.snapshots.length > 0 ? (
              <>
                {tr("저장된 스냅샷:")} {d.snapshots.join(", ")}
              </>
            ) : undefined
          }
          runHint={tr("새 분석에서 같은 시스템을 한 번 더 분석 →")}
          detail={d.hint}
        />
      )}
      {d?.available && (
        <>
          <div className="kpis">
            {LISTS.map((l) => {
              const v = d[l.group]?.[l.part] ?? 0;
              return (
                <a
                  key={l.key}
                  className={`kpi ${v > 0 && l.part !== "added" ? "warn" : ""}`}
                  href={href("diff", { base: p.base, head: p.head, kind: p.kind, list: l.key })}
                >
                  <div className="kpi-label">{l.label}</div>
                  <div className="kpi-value">{v}</div>
                  <div className="kpi-note">
                    {d.base} → {d.head}
                  </div>
                </a>
              );
            })}
          </div>
          {d.same ? (
            <div className="notice">
              {tr("두 스냅샷의 그래프가 같다(")}{d.base} → {d.head}{tr("). 줄 번호만 옮긴 것은 변화로 보지 않는다.")}
            </div>
          ) : (
            <div className="cols">
              <Card title={tr("종류별 차이")} right={<span className="muted small">{tr("누르면 그 종류만 목록에 싣는다 · 수는 늘 전체")}</span>}>
                <KindTable d={d} active={p.kind} onPick={(k) => nav({ kind: k === p.kind ? undefined : k })} />
              </Card>
              <Card
                title={LISTS.find((l) => l.key === list)!.label}
                right={
                  <div className="seg">
                    {LISTS.map((l) => (
                      <button key={l.key} className={l.key === list ? "on" : undefined} onClick={() => nav({ list: l.key })}>
                        {l.label} {listCount(d, l.key, !!p.kind)}
                      </button>
                    ))}
                  </div>
                }
              >
                {d.truncated && (
                  <p className="warn-text small">{tr("갈래마다 200행까지만 실었다 — 목록 종류로 좁혀 본다.")}</p>
                )}
                {list.endsWith("Nodes") ? (
                  <NodeRows rows={d[list] as DiffNode[]} changed={list === "changedNodes"} link={headIsCurrent && list !== "removedNodes"} />
                ) : (
                  <EdgeRows rows={d[list] as DiffEdge[]} changed={list === "changedEdges"} />
                )}
              </Card>
            </div>
          )}
        </>
      )}
      {mri.data?.available ? (
        <DiffCard d={mri.data} />
      ) : (
        mri.data && (
          <div className="notice small">
            {tr("결과서 단위 비교(지난 분석 대비)는")} <code>{tr("serve --web --prev <지난 스냅샷.db | 지난 원문 폴더 | 요지 파일>")}</code> {tr("로 띄우면 여기에 함께 보인다.")}
          </div>
        )
      )}
    </div>
  );
}

function autoBaseLabel(c?: SnapshotChoices): string {
  if (!c) return tr("자동");
  if (c.previous) return tr("자동 — 지난 분석 ({previous})", { previous: c.previous });
  if (c.defaultBase) return tr("자동 — 바로 앞 스냅샷 ({defaultBase})", { defaultBase: c.defaultBase });
  return tr("자동 — 견줄 스냅샷 없음");
}

function KindTable({ d, active, onPick }: { d: SnapshotDiff; active?: string; onPick: (k: string) => void }) {
  const rows = kindRows(d);
  return (
    <table className="grid compact">
      <thead>
        <tr>
          <th>{tr("종류")}</th>
          <th>{tr("추가")}</th>
          <th>{tr("삭제")}</th>
          <th>{tr("변경")}</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((r) => (
          <tr key={r.kind} className={`clickable ${r.kind === active ? "selected" : ""}`} onClick={() => onPick(r.kind)}>
            <td>
              {r.edge ? <span className="badge">{r.label}</span> : <KindBadge kind={r.kind} />}
            </td>
            <td className="mono">{r.t.added}</td>
            <td className="mono">{r.t.removed}</td>
            <td className="mono">{r.t.changed}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function NodeRows({ rows, changed, link }: { rows: DiffNode[]; changed: boolean; link: boolean }) {
  if (rows.length === 0) return <div className="notice">{tr("없다.")}</div>;
  return (
    <table className="grid compact">
      <thead>
        <tr>
          <th>{tr("종류")}</th>
          <th>{tr("이름")}</th>
          {changed && <th>{tr("바뀐 것")}</th>}
          <th>{tr("위치")}</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((n) => (
          <tr key={n.id}>
            <td>
              <KindBadge kind={n.kind} />
            </td>
            <td>
              {link ? <a href={href("search", { node: n.id })}>{n.name}</a> : n.name}
              {changed && n.before !== undefined && <span className="muted small"> {tr("(지난")} {n.before})</span>}
              <div className="mono small muted">{n.id}</div>
            </td>
            {changed && <td className="small">{(n.what ?? []).map((w) => NODE_WHAT[w] ?? w).join(", ")}</td>}
            <td>
              <Loc location={n.location} title={n.name} />
              {n.beforeLocation && <div className="small muted">{tr("지난")} {n.beforeLocation}</div>}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function EdgeRows({ rows, changed }: { rows: DiffEdge[]; changed: boolean }) {
  if (rows.length === 0) return <div className="notice">{tr("없다.")}</div>;
  return (
    <table className="grid compact">
      <thead>
        <tr>
          <th>{tr("출발")}</th>
          <th>{tr("연결")}</th>
          <th>{tr("도착")}</th>
          <th>{tr("신뢰도")}</th>
          <th>{tr("근거")}</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((e) => (
          <tr key={`${e.from}|${e.kind}|${e.to}`}>
            <td className="mono small" title={e.from}>
              {short(e.from)}
            </td>
            <td className="nowrap">
              {EDGE_LABEL[e.kind] ?? e.kind}
              {e.crud && <span className="muted small"> {e.crud}</span>}
            </td>
            <td className="mono small" title={e.to}>
              {short(e.to)}
            </td>
            <td className="nowrap">
              {changed && e.beforeConfidence && (
                <>
                  <ConfBadge confidence={e.beforeConfidence} /> →{" "}
                </>
              )}
              <ConfBadge confidence={e.confidence} />
            </td>
            <td>
              <Loc location={e.location} />
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
