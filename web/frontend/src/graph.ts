// 경로(홉 목록) → Cytoscape 요소. 화면과 분리한 순수 함수라 vitest 로 검사한다.
import { tr } from "./i18n";
import type { Conf, Hop, ImpactResult, NodeSummary } from "./api";

export interface GraphNode {
  data: { id: string; label: string; kind: string; location: string; role?: string };
  classes?: string;
}

export interface GraphEdge {
  data: {
    id: string;
    source: string;
    target: string;
    kind: string;
    label: string;
    confidence: Conf;
    location: string;
  };
  classes?: string;
}

export interface Elements {
  nodes: GraphNode[];
  edges: GraphEdge[];
}

const RANK: Record<Conf, number> = { high: 3, medium: 2, low: 1 };

/** 두 신뢰도 중 강한 쪽. 같은 엣지가 여러 경로에 나오면 가장 강한 근거를 보인다. */
export function stronger(a: Conf, b: Conf): Conf {
  return RANK[a] >= RANK[b] ? a : b;
}

/** 노드 라벨: 메서드는 "클래스.메서드" 를 두 줄로, 화면 경로는 마지막 조각만. */
export function nodeLabel(n: NodeSummary | undefined, id: string): string {
  const name = n?.name ?? id.replace(/^[a-z]+:/, "");
  if (n?.kind === "FUNCTION" && name.includes(".")) {
    const i = name.lastIndexOf(".");
    return `${name.slice(0, i)}\n.${name.slice(i + 1)}`;
  }
  if (n?.kind === "ENTRYPOINT" && name.includes("/")) {
    return name.slice(name.lastIndexOf("/") + 1);
  }
  return name;
}

function edgeLabel(h: Hop): string {
  if (h.tx) return h.tx;
  if (h.kind === "READS") return "R";
  if (h.kind === "WRITES") return "W";
  return "";
}

/**
 * 경로 묶음을 한 그래프로 합친다. 같은 (from, kind, to) 는 한 엣지(가장 강한 신뢰도).
 * @param crud 테이블 id → CRUD 글자(끝점). 라벨에 붙인다
 * @param roles 노드 id → 역할 클래스(target·entry 등 강조)
 */
export function toElements(
  paths: Hop[][],
  nodes: Record<string, NodeSummary>,
  crud: Record<string, string> = {},
  roles: Record<string, string> = {},
): Elements {
  const seenNodes = new Map<string, GraphNode>();
  const seenEdges = new Map<string, GraphEdge>();
  const addNode = (id: string) => {
    if (seenNodes.has(id)) return;
    const n = nodes[id];
    let label = nodeLabel(n, id);
    if (crud[id]) label += `\n(${crud[id]})`;
    const role = roles[id];
    seenNodes.set(id, {
      data: { id, label, kind: n?.kind ?? "CONTAINER", location: n?.location ?? "", role },
      classes: [n?.kind ?? "CONTAINER", role].filter(Boolean).join(" "),
    });
  };
  for (const hops of paths) {
    for (const h of hops) {
      addNode(h.from);
      addNode(h.to);
      const key = `${h.from}|${h.kind}|${h.to}`;
      const prev = seenEdges.get(key);
      const confidence = prev ? stronger(prev.data.confidence, h.confidence) : h.confidence;
      const label = prev?.data.label || edgeLabel(h);
      seenEdges.set(key, {
        data: {
          id: key,
          source: h.from,
          target: h.to,
          kind: h.kind,
          label,
          confidence,
          location: prev?.data.location ?? h.location,
        },
        classes: `${h.kind} conf-${confidence}`,
      });
    }
  }
  return { nodes: [...seenNodes.values()], edges: [...seenEdges.values()] };
}

/** 경로 하나에 든 노드·엣지 id(선택한 영향 항목의 경로를 강조할 때). */
export function pathIds(hops: Hop[]): Set<string> {
  const ids = new Set<string>();
  for (const h of hops) {
    ids.add(h.from);
    ids.add(h.to);
    ids.add(`${h.from}|${h.kind}|${h.to}`);
  }
  return ids;
}

/** "파일:줄" → [파일, 줄]. 줄이 없으면 1. */
export function splitLocation(loc: string): [string, number] {
  const m = /^(.*?):(\d+)(?::\d+)?$/.exec(loc);
  return m ? [m[1], Number(m[2])] : [loc, 1];
}

/** 영향 목록 CSV(엑셀 한글 깨짐 방지 BOM). 경로는 "종류 → 대상 (파일:줄)" 을 ' | ' 로 잇는다. */
export function impactCsv(r: ImpactResult): string {
  const esc = (s: string | number | boolean) => `"${String(s).replace(/"/g, '""')}"`;
  const head = [tr("대상"), tr("영향 노드"), "id", tr("종류"), tr("신뢰도"), tr("후보"), tr("위치"), tr("근거 경로")];
  const rows = r.hits.map((h) => [
    r.target,
    h.name,
    h.id,
    h.kind,
    h.confidence,
    h.candidate ? "Y" : "",
    h.location,
    h.path.map((x) => `${x.kind} → ${r.nodes[x.to]?.name ?? x.to} (${x.location})`).join(" | "),
  ]);
  return "\uFEFF" + [head, ...rows].map((row) => row.map(esc).join(",")).join("\r\n") + "\r\n";
}
