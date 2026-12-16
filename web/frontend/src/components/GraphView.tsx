// Cytoscape.js + ELK 레이어 배치(왼쪽 → 오른쪽). 화면 → 메서드 → SQL → 테이블 순으로 층이 선다(D-014).
import { tr } from "../i18n";
import cytoscape, { type Core, type ElementDefinition } from "cytoscape";
import elk from "cytoscape-elk";
import { useEffect, useRef } from "react";
import { currentTheme, THEME_EVENT, type Theme } from "../theme";
import type { Elements } from "../graph";

cytoscape.use(elk);

/** 다크 모드(D-132): 채움은 어둡게, 테두리·글자는 밝게 — 종류 색상은 같은 계열. */
const KIND_COLOR_DARK: Record<string, { fill: string; line: string }> = {
  ENTRYPOINT: { fill: "#1c2d4d", line: "#6ea2ff" },
  FUNCTION: { fill: "#1b3324", line: "#6fbf88" },
  TYPE: { fill: "#262a33", line: "#9aa0b4" },
  QUERY: { fill: "#3a2c14", line: "#f0a54a" },
  TABLE: { fill: "#2c2147", line: "#b18cff" },
  CONTAINER: { fill: "#232b36", line: "#8d9aab" },
};

export const KIND_COLOR: Record<string, { fill: string; line: string }> = {
  ENTRYPOINT: { fill: "#e0ecff", line: "#2f6fde" },
  FUNCTION: { fill: "#eef3ee", line: "#4d7c5a" },
  TYPE: { fill: "#f1f1f4", line: "#6b6f80" },
  QUERY: { fill: "#fff3df", line: "#c07a12" },
  TABLE: { fill: "#f1e9ff", line: "#7a45c9" },
  CONTAINER: { fill: "#eef1f4", line: "#5b6776" },
};

// 노드 글자 13px(D-146) — 11px 은 넓은 캔버스에서 너무 작았다
const FONT = "13px 'Pretendard Variable', Pretendard, 'Malgun Gothic', sans-serif";
let measureCtx: CanvasRenderingContext2D | null = null;

/** 라벨 크기(여러 줄)를 재서 노드 크기로 쓴다 — 스타일 값 'label' 은 Cytoscape 에서 지원 종료. */
function labelSize(label: string): { w: number; h: number } {
  measureCtx ??= document.createElement("canvas").getContext("2d");
  const lines = label.split("\n");
  let w = 0;
  for (const l of lines) {
    if (measureCtx) {
      measureCtx.font = FONT;
      w = Math.max(w, measureCtx.measureText(l).width);
    } else {
      w = Math.max(w, l.length * 7);
    }
  }
  return { w: Math.min(w, 180) + 22, h: lines.length * 17 + 16 };
}

// @types/cytoscape 의 스타일 타입이 실제 속성보다 좁아 느슨하게 둔다.
function styleFor(theme: Theme): cytoscape.Stylesheet[] {
  const dark = theme === "dark";
  const kinds = dark ? KIND_COLOR_DARK : KIND_COLOR;
  return [
  {
    selector: "node",
    style: {
      shape: "round-rectangle",
      label: "data(label)",
      "text-wrap": "wrap",
      "text-max-width": "180px",
      "text-valign": "center",
      "font-family": "Pretendard Variable, Pretendard, Malgun Gothic, sans-serif",
      "font-size": 13,
      color: dark ? "#e3e8ef" : "#1d2430",
      width: (n: cytoscape.NodeSingular) => labelSize(n.data("label")).w,
      height: (n: cytoscape.NodeSingular) => labelSize(n.data("label")).h,
      "border-width": 1.5,
      "background-color": dark ? "#232b36" : "#eef1f4",
      "border-color": dark ? "#8d9aab" : "#5b6776",
    },
  },
  ...Object.entries(kinds).map(([kind, c]) => ({
    selector: `node.${kind}`,
    style: { "background-color": c.fill, "border-color": c.line },
  })),
  { selector: "node.TABLE", style: { shape: "barrel", "font-weight": 600 } },
  { selector: "node.QUERY", style: { shape: "cut-rectangle" } },
  { selector: "node.entry, node.target", style: { "border-width": 3 } },
  {
    selector: "edge",
    style: {
      width: 1.6,
      "curve-style": "bezier",
      "target-arrow-shape": "triangle",
      "arrow-scale": 0.9,
      "line-color": dark ? "#7d889b" : "#8a94a6",
      "target-arrow-color": dark ? "#7d889b" : "#8a94a6",
      label: "data(label)",
      "font-size": 11,
      "font-family": "Pretendard Variable, Pretendard, sans-serif",
      color: dark ? "#c3ccd8" : "#3b4456",
      "text-background-color": dark ? "#171d26" : "#ffffff",
      "text-background-opacity": 0.9,
      "text-background-padding": "2px",
    },
  },
  { selector: "edge.READS", style: { "line-color": dark ? "#b18cff" : "#7a45c9", "target-arrow-color": dark ? "#b18cff" : "#7a45c9" } },
  { selector: "edge.WRITES", style: { "line-color": dark ? "#ff7b6e" : "#c9452f", "target-arrow-color": dark ? "#ff7b6e" : "#c9452f", width: 2.2 } },
  { selector: "edge.conf-medium", style: { "line-style": "dashed", "line-dash-pattern": [6, 3] } },
  {
    selector: "edge.conf-low",
    style: { "line-style": "dashed", "line-dash-pattern": [3, 4], "line-color": dark ? "#f0a54a" : "#e08a00", "target-arrow-color": dark ? "#f0a54a" : "#e08a00" },
  },
  { selector: ".faded", style: { opacity: 0.18 } },
  { selector: "node:selected", style: { "border-color": dark ? "#ffffff" : "#111827", "border-width": 3 } },
  ] as unknown as cytoscape.Stylesheet[];
}

export function GraphView({
  elements,
  highlight,
  onNode,
  onEdge,
  height = 520,
}: {
  elements: Elements;
  highlight?: Set<string> | null;
  onNode?: (id: string) => void;
  onEdge?: (location: string) => void;
  height?: number;
}) {
  const box = useRef<HTMLDivElement>(null);
  const cy = useRef<Core | null>(null);
  const handlers = useRef({ onNode, onEdge });
  handlers.current = { onNode, onEdge };

  useEffect(() => {
    if (!box.current) return;
    const els: ElementDefinition[] = [...elements.nodes, ...elements.edges];
    const c = cytoscape({
      container: box.current,
      elements: els,
      style: styleFor(currentTheme()),
      minZoom: 0.2,
      maxZoom: 2.5,
    });
    c.on("tap", "node", (e) => handlers.current.onNode?.(e.target.id()));
    c.on("tap", "edge", (e) => handlers.current.onEdge?.(e.target.data("location")));
    c.layout({
      name: "elk",
      fit: true,
      padding: 24,
      nodeDimensionsIncludeLabels: true,
      elk: {
        algorithm: "layered",
        "elk.direction": "RIGHT",
        "elk.layered.spacing.nodeNodeBetweenLayers": 48,
        "elk.spacing.nodeNode": 22,
        "elk.layered.nodePlacement.strategy": "BRANDES_KOEPF",
        "elk.layered.crossingMinimization.strategy": "LAYER_SWEEP",
      },
    } as cytoscape.LayoutOptions).run();
    cy.current = c;
    return () => {
      c.destroy();
      cy.current = null;
    };
  }, [elements]);

  // 다크 모드를 바꾸면 배치는 두고 색만 다시 입힌다
  useEffect(() => {
    const restyle = () => cy.current?.style(styleFor(currentTheme()));
    window.addEventListener(THEME_EVENT, restyle);
    return () => window.removeEventListener(THEME_EVENT, restyle);
  }, []);

  useEffect(() => {
    const c = cy.current;
    if (!c) return;
    c.elements().removeClass("faded");
    if (highlight && highlight.size) {
      c.elements().forEach((el) => {
        if (!highlight.has(el.id())) el.addClass("faded");
      });
    }
  }, [highlight, elements]);

  return (
    <div className="graph-box" style={{ height }}>
      <div ref={box} className="graph" data-testid="graph" />
      <div className="graph-tools">
        <button onClick={() => cy.current?.fit(undefined, 24)} title={tr("화면에 맞추기")}>
          {tr("맞추기")}
        </button>
      </div>
      <Legend />
    </div>
  );
}

function Legend() {
  return (
    <div className="legend">
      <span>
        <i className="line solid" /> {tr("근거 있음")}
      </span>
      <span>
        <i className="line dashed" /> {tr("구현 하나뿐(중간)")}
      </span>
      <span>
        <i className="line low" /> {tr("후보(낮음)")}
      </span>
      <span>
        <i className="line reads" /> {tr("읽기")}
      </span>
      <span>
        <i className="line writes" /> {tr("쓰기")}
      </span>
    </div>
  );
}
