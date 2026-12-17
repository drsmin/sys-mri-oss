// 에이전트 작업 화면(D-152) — 지침 파일(AGENTS.md·CLAUDE.md)과 작업 지시서(D-125) 카드·판단 기록.
// 서버 /api/agent-guide·/api/fix-plan 은 MCP agent_guide·fix_plan 과 같은 계산이다.
import { api, apiUrl, needLogin, WRITE_HEADERS, WriteError } from "./api";

export type GuideFile = "agents" | "claude";

export interface GuideAnswer {
  format: string;
  file: string;
  files: string[];
  size: Record<string, number>;
  commands: { kind: string; command: string; where: string }[];
  measured: boolean;
  noTouch: Record<string, number>;
  hotspots: number;
  hard: number;
  open: Record<string, number>;
  openTotal: number;
  high: number;
  sections: string[];
  lines: number;
  markdown: string;
}

export interface FixTask {
  id: string;
  area: string;
  rule: string;
  variant?: string;
  title: string;
  ref?: string;
  /** 한국어 값(높음·중간·참고) — 보일 때만 tr */
  level: string;
  certainty: string;
  path: string;
  line: number;
  target?: string;
  evidence: string;
  note?: string;
  anchor?: string;
  why: string;
  advice: string;
  entries?: string[];
  key: string;
  /** new·open·changed(지난 스냅샷 대비)·decided·human(판단) */
  status?: string;
  changedFrom?: string;
  decision?: string;
  verify: { cli: string; mcp: { tool: string; args: Record<string, string> } };
  prompt?: string;
}

export interface FixPlanAnswer {
  format: string;
  meta: Record<string, string>;
  filter: Record<string, string>;
  summary: {
    total: number;
    byLevel: Record<string, number>;
    byCertainty: Record<string, number>;
    byArea: Record<string, number>;
    open: number;
    decided: number;
    human: number;
    previous?: { file: string; resolved: number; open: number; changed: number; new: number };
  };
  tasks: FixTask[];
  resolved: { id: string; area: string; rule: string; title: string; location: string }[];
  previousSnapshot: string | null;
  decisions: { configured: boolean; writable: boolean; version?: string; file?: string; hint?: string };
}

export const guide = (file: GuideFile) => api<GuideAnswer>("agent-guide", { file });
export const guideDownloadUrl = (file: GuideFile) => apiUrl("agent-guide/download", { file });

export const fixPlan = (p: { area?: string; level?: string; prev?: string }) => api<FixPlanAnswer>("fix-plan", { ...p, limit: 1000 });

/** 판단 하나 적기(kind 가 비면 지우기). 같은 출처 화면 머리를 붙인다. */
export async function decide(b: { id: string; kind: string; reason: string; version?: string; by?: string }): Promise<{ ok: boolean; version: string }> {
  const res = await fetch(apiUrl("fix-plan/decisions", {}), { method: "POST", headers: WRITE_HEADERS, body: JSON.stringify(b) });
  needLogin(res);
  const body = await res.json().catch(() => ({ error: res.statusText }));
  if (!res.ok) throw new WriteError(body.error ?? `HTTP ${res.status}`, res.status, body.conflict === true);
  return body;
}

/** 판단 글 "오탐 — 이유" → [판단, 이유]. */
export function splitDecision(d: string | undefined): [string, string] {
  if (!d) return ["", ""];
  const i = d.indexOf(" — ");
  return i < 0 ? [d, ""] : [d.slice(0, i), d.slice(i + 3)];
}

/** 화면 거르개: 상태(전부·고칠 일·새로·근거 바뀜·판단 끝남·사람 확인 대기)와 낱말. */
export function pick(tasks: FixTask[], status: string, q: string): FixTask[] {
  const words = q.trim().toLowerCase();
  return tasks.filter((t) => {
    const s = t.status ?? "";
    const ok =
      !status ||
      (status === "todo" ? s !== "decided" && s !== "human" : s === status);
    if (!ok) return false;
    if (!words) return true;
    return [t.id, t.title, t.path, t.rule, t.evidence, t.target ?? ""].some((v) => v.toLowerCase().includes(words));
  });
}

// ── 작업 단위 프롬프트 묶음(D-155) ──

export type PromptUnit = "transaction" | "finding";

export interface PromptRow {
  kind: PromptUnit;
  /** 소견 ID 또는 거래 대표 코드 */
  id: string;
  file: string;
  title: string;
  /** 한국어 값(높음·중간·참고) — 보일 때만 tr */
  level: string;
  certainty?: string;
  tasks: string[];
  files: string[];
  asis: string[];
  lines: number;
  markdown: string;
}

export interface PromptsAnswer {
  format: string;
  meta: Record<string, string>;
  summary: { transactions: number; findings: number; shown: number; withAsis: number };
  prompts: PromptRow[];
  readme: string;
  decisions: boolean;
}

export const prompts = (p: { unit: PromptUnit; level?: string }) => api<PromptsAnswer>("agent-prompts", { ...p, limit: 500 });
export const promptsZipUrl = (p: { unit?: string; level?: string }) => apiUrl("agent-prompts/download", p);
export const promptUrl = (unit: PromptUnit, id: string) => apiUrl("agent-prompts/download", { unit, id });

/** 화면 거르개: ID·제목·파일 낱말. */
export function pickPrompts(rows: PromptRow[], q: string): PromptRow[] {
  const w = q.trim().toLowerCase();
  if (!w) return rows;
  return rows.filter((r) => [r.id, r.title, r.file, ...r.files, ...r.tasks].some((v) => v.toLowerCase().includes(w)));
}

// ── 거래별 현대화 브리프(D-156) ──

export interface BriefRow {
  /** 거래 대표 코드 */
  id: string;
  file: string;
  title: string;
  /** 현대화 순서(0 = 난이도 없음) */
  rank: number;
  /** 난이도 0~100(-1 = 없음) */
  score: number;
  quickWin: boolean;
  write: boolean;
  persistence: "jdbc" | "mybatis";
  shifts: string[];
  files: string[];
  asis: string[];
  tasks: string[];
  package: string;
  lines: number;
  markdown: string;
}

export interface BriefsAnswer {
  format: string;
  meta: Record<string, string>;
  summary: { transactions: number; shown: number; withAsis: number; write: number; quickWins: number };
  briefs: BriefRow[];
  readme: string;
}

export const briefs = () => api<BriefsAnswer>("modern-brief", { limit: 500 });
export const briefsZipUrl = () => apiUrl("modern-brief/download", {});
export const briefUrl = (id: string) => apiUrl("modern-brief/download", { id });

/** 화면 거르개: 코드·이름·파일·패키지 낱말. */
export function pickBriefs(rows: BriefRow[], q: string): BriefRow[] {
  const w = q.trim().toLowerCase();
  if (!w) return rows;
  return rows.filter((r) => [r.id, r.title, r.file, r.package, ...r.files].some((v) => v.toLowerCase().includes(w)));
}
