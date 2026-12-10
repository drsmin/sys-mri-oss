// 원문 보기(FR-34): 파일:줄 둘레를 줄 번호와 함께, 가리킨 줄은 강조. 서버가 분석 루트 밖 경로를 거절한다(FR-44).
import { tr } from "../i18n";
import { useEffect, useRef, useState } from "react";
import { api, type Source } from "../api";
import { useLoad } from "../ui";

export function SourcePanel({ location, title, onClose }: { location: string; title?: string; onClose: () => void }) {
  const [context, setContext] = useState(15);
  const state = useLoad(`${location}|${context}`, () => api<Source>("source", { location, context }));
  const mark = useRef<HTMLDivElement>(null);
  useEffect(() => {
    mark.current?.scrollIntoView({ block: "center" });
  }, [state.data]);
  const lines = state.data?.text.replace(/\n$/, "").split("\n") ?? [];
  return (
    <aside className="source-panel" aria-label={tr("원문")}>
      <header>
        <div>
          <div className="eyebrow">{tr("원문")}{title ? ` · ${title}` : ""}</div>
          <div className="mono path" title={location}>
            {location}
          </div>
        </div>
        <div className="row">
          <select value={context} onChange={(e) => setContext(Number(e.target.value))} aria-label={tr("위아래 줄 수")}>
            {[5, 15, 40, 100].map((n) => (
              <option key={n} value={n}>
                ±{n}{tr("줄")}
              </option>
            ))}
          </select>
          <button onClick={onClose} aria-label={tr("닫기")}>
            {tr("닫기")}
          </button>
        </div>
      </header>
      {state.error && <div className="notice error">{state.error}</div>}
      {state.data && (
        <>
          <div className="muted small">
            {state.data.from}–{state.data.to}{tr("줄 / 전체")} {state.data.totalLines}{tr("줄")}
          </div>
          <pre className="code">
            {lines.map((l, i) => {
              const m = /^\s*(\d+)([>:]) ?(.*)$/.exec(l);
              const hit = m?.[2] === ">";
              return (
                <div key={i} ref={hit ? mark : undefined} className={hit ? "hit" : undefined}>
                  <span className="ln">{m?.[1] ?? ""}</span>
                  <span>{m ? m[3] : l}</span>
                </div>
              );
            })}
          </pre>
        </>
      )}
    </aside>
  );
}
