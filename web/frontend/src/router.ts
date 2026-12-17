// 해시 라우팅(#/flow?entry=…). 서버 쪽 SPA 라우팅 설정이 필요 없고, 주소를 그대로 공유할 수 있다.
import { useEffect, useState } from "react";

export type View = "summary" | "flow" | "impact" | "report" | "crud" | "difficulty" | "review" | "search" | "vulns" | "diff" | "size" | "contrib" | "branches" | "run" | "agent" | FindingView;

/** 분석 결과 소견 화면(D-131) — 서버 /api 경로와 같은 이름. */
export type FindingView = "sast" | "privacy" | "sql-tuning" | "batch" | "infra" | "quality";

export interface Route {
  view: View;
  params: URLSearchParams;
}

const VIEWS: View[] = ["summary", "flow", "impact", "report", "crud", "difficulty", "review", "search", "vulns", "diff", "size", "contrib", "branches", "run", "agent", "sast", "privacy", "sql-tuning", "batch", "infra", "quality"];

export function parse(hash: string): Route {
  const raw = hash.replace(/^#\/?/, "");
  const [path, query = ""] = raw.split("?", 2);
  const view = (VIEWS as string[]).includes(path) ? (path as View) : "summary";
  return { view, params: new URLSearchParams(query) };
}

export function href(view: View, params: Record<string, string | undefined> = {}): string {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v) q.set(k, v);
  const s = q.toString();
  return `#/${view}${s ? "?" + s : ""}`;
}

export function go(view: View, params: Record<string, string | undefined> = {}) {
  window.location.hash = href(view, params);
}

export function useRoute(): Route {
  const [route, setRoute] = useState(() => parse(window.location.hash));
  useEffect(() => {
    const on = () => setRoute(parse(window.location.hash));
    window.addEventListener("hashchange", on);
    return () => window.removeEventListener("hashchange", on);
  }, []);
  return route;
}
