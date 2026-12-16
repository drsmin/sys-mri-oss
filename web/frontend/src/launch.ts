// 명령어 없이 쓰는 실행 화면(D-139) — /api/launch/*. 서버를 sysmri ui(반입본 start.cmd 인자 없이)로 띄웠을 때만 켜진다.
// 화면의 체크 하나가 sysmri 명령줄 옵션 하나에 그대로 대응하고, 각 단계는 같은 명령을 터미널에서 친 것과 같다.
import { LANG, tr } from "./i18n";

export interface LaunchFile {
  name: string;
  size: number;
}

export interface LaunchSystem {
  id: string;
  name?: string;
  src: string;
  snapshot: string;
  finished: string;
  folder: string;
  files: LaunchFile[];
}

export type StepState = "queued" | "running" | "done" | "warned" | "failed" | "cancelled" | "skipped";

export interface LaunchStep {
  key: string;
  label: string;
  command: string;
  state: StepState;
  optional: boolean;
  elapsedMs?: number;
  exit?: number;
}

export interface LaunchJob {
  id: string;
  system: string;
  name: string;
  src: string;
  snapshot: string;
  state: StepState;
  finished: boolean;
  created: string;
  finishedAt: string | null;
  elapsedMs: number;
  message?: string;
  steps: LaunchStep[];
  log?: string[];
  folder?: string;
  files?: LaunchFile[];
}

/** 화면이 보내는 선택. 서버 UiPlan 이 명령줄로 바꾼다. 비운 값은 쓰지 않는다. */
export interface Choice {
  src: string;
  system?: string;
  name?: string;
  git: boolean;
  anonymize: boolean;
  compare: boolean;
  criteria?: string;
  groupNames?: string;
  vuln?: string;
  vulnExceptions?: string;
  sqlStats?: string;
  ddl?: string;
  coverage?: string;
  /** 외부 정적 분석 결과(SARIF·SonarQube JSON·CSV, D-144) */
  sarif?: string;
  /** 묶어 둔 SpotBugs + FindSecBugs 로 컴파일된 클래스 점검(D-144) */
  spotbugs?: boolean;
  batchHistory?: string;
  authors?: string;
  commitAuthors?: string;
  formats: string[];
  detail?: string;
  org?: string;
  sets: string[];
  llm?: string;
  llmModel?: string;
  llmBaseUrl?: string;
  llmKey?: string;
}

export interface LaunchState {
  enabled: boolean;
  hint?: string;
  error?: string;
  workspace?: string;
  recent?: string[];
  last?: Partial<Choice>;
  systems?: LaunchSystem[];
  places?: string[];
  defaults?: { vuln?: string | null; boms?: string | null; font?: string | null; openrouterKey?: boolean; openaiKey?: boolean };
  sets?: string[];
  formats?: string[];
  jobs?: LaunchJob[];
}

export interface BrowseEntry {
  name: string;
  path: string;
  kind: "drive" | "home" | "place" | "dir" | "git" | "file";
}

export interface Browse {
  path: string;
  parent?: string;
  git?: boolean;
  denied?: boolean;
  truncated?: boolean;
  entries: BrowseEntry[];
}

const WRITE_HEADERS = { "Content-Type": "application/json", "X-Sysmri-Write": "1" };

async function call<T>(path: string, init?: RequestInit): Promise<T> {
  // 고른 말을 늘 붙인다 — 서버 오류·진행 문장이 그 말로 온다(D-151)
  const res = await fetch(`api/launch/${path}${path.includes("?") ? "&" : "?"}lang=${LANG}`, init);
  const body = await res.json().catch(() => ({ error: res.statusText }));
  if (!res.ok) throw new Error(body.error ?? `HTTP ${res.status}`);
  return body as T;
}

export const launchState = () => call<LaunchState>("state");
export const browse = (path?: string) => call<Browse>(`browse${path ? "?path=" + encodeURIComponent(path) : ""}`);
export const launchJob = (id: string) => call<LaunchJob>(`runs/${encodeURIComponent(id)}`);
export const submitRun = (c: Choice) => call<LaunchJob>("runs", { method: "POST", headers: WRITE_HEADERS, body: JSON.stringify({ ...clean(c), lang: LANG }) });
export const cancelRun = (id: string) => call<LaunchJob>(`runs/${encodeURIComponent(id)}/cancel`, { method: "POST", headers: WRITE_HEADERS, body: "{}" });
export const openFolder = (system?: string) =>
  call<{ ok: boolean }>("open-folder", { method: "POST", headers: WRITE_HEADERS, body: JSON.stringify({ system }) });
export const fileUrl = (system: string, name: string) =>
  `api/launch/file?system=${encodeURIComponent(system)}&name=${encodeURIComponent(name)}`;

/** 빈 글자 칸은 빼고 보낸다(서버는 없는 것과 빈 것을 같게 본다). LLM 을 끄면 그 칸들도 뺀다. */
export function clean(c: Choice): Partial<Choice> {
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(c)) {
    if (typeof v === "string" && v.trim() === "") continue;
    if (!c.llm && k.startsWith("llm")) continue;
    out[k] = typeof v === "string" ? v.trim() : v;
  }
  return out as Partial<Choice>;
}

/** 폴더 이름 → 시스템 id 후보(서버 UiPlan.idFrom 과 같은 규칙). */
export function idFrom(path: string): string {
  const name = path.replace(/[\\/]+$/, "").split(/[\\/]/).pop() ?? "";
  let s = name.replace(/[^A-Za-z0-9._-]+/g, "-").replace(/^[^A-Za-z0-9]+/, "").replace(/-+$/, "");
  if (!s) s = "system";
  return s.slice(0, 64);
}

export const ID_PATTERN = /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/;

/** 처음 여는 사람의 기본 선택: 결과서 PDF·엑셀, 소견 세트는 엑셀로 많이 보는 것만. */
export function defaultChoice(last?: Partial<Choice>): Choice {
  const base: Choice = {
    src: "",
    git: true,
    anonymize: false,
    compare: true,
    formats: ["pdf", "xlsx"],
    detail: "auto",
    sets: ["vulns", "sast", "privacy", "sql-tuning"],
    llm: "",
    llmModel: "",
    llmBaseUrl: "",
    llmKey: "",
  };
  return { ...base, ...(last ?? {}), llmKey: "" };
}

export const STEP_LABEL: Record<string, string> = {
  analyze: tr("소스 분석·스냅샷 저장"),
  contrib: tr("형상(git) 이력·기여도"),
  "report-pdf": tr("결과서 PDF"),
  "report-xlsx": tr("결과서 엑셀"),
  "report-html": tr("결과서 HTML"),
  "report-md": tr("결과서 Markdown"),
  vulns: tr("취약점(CVE) 목록"),
  sast: tr("코드 보안 소견"),
  privacy: tr("개인정보 흐름 소견"),
  "sql-tuning": tr("SQL 튜닝 소견"),
  batch: tr("배치·스케줄 소견"),
  infra: tr("인프라·설정 소견"),
  quality: tr("코드 품질·테스트 소견"),
  size: tr("시스템 규모"),
  "fix-plan": tr("코드 에이전트용 작업 지시서"),
  llm: tr("SQL 개선 제안(LLM, 검증 전)"),
};

export const SET_LABEL: Record<string, string> = {
  vulns: tr("취약점(CVE)"),
  sast: tr("코드 보안(SAST)"),
  privacy: tr("개인정보 흐름"),
  "sql-tuning": tr("SQL 튜닝"),
  batch: tr("배치·스케줄"),
  infra: tr("인프라·설정"),
  quality: tr("코드 품질·테스트"),
  size: tr("시스템 규모"),
  "fix-plan": tr("작업 지시서(코드 에이전트용)"),
};

export const FORMAT_LABEL: Record<string, string> = {
  pdf: tr("PDF(보고용)"),
  xlsx: tr("엑셀(전체 표)"),
  html: tr("HTML(브라우저 인쇄)"),
  md: tr("Markdown"),
};

export const STATE_TEXT: Record<StepState, string> = {
  queued: tr("대기"),
  running: tr("진행 중"),
  done: tr("완료"),
  warned: tr("경고"),
  failed: tr("실패"),
  cancelled: tr("멈춤"),
  skipped: tr("건너뜀"),
};

/** 1분 23초 / 12초. */
export function elapsed(ms?: number): string {
  if (ms === undefined) return "";
  const s = Math.round(ms / 1000);
  return s >= 60 ? tr("{m}분 {s}초", { m: Math.floor(s / 60), s: s % 60 }) : tr("{s}초", { s });
}

/** 끝난 단계 수 / 전체(진행 막대). */
export function progress(job: LaunchJob): number {
  if (!job.steps.length) return 0;
  const done = job.steps.filter((s) => s.state !== "queued" && s.state !== "running").length;
  return Math.round((done / job.steps.length) * 100);
}

/** 분석이 끝나 웹 화면에서 볼 수 있는가(결과서를 만드는 동안에도). */
export function viewable(job: LaunchJob): boolean {
  return job.steps.some((s) => s.key === "analyze" && s.state === "done");
}

export function size(n: number): string {
  if (n >= 1024 * 1024) return `${(n / 1024 / 1024).toFixed(1)} MB`;
  if (n >= 1024) return `${Math.round(n / 1024)} KB`;
  return `${n} B`;
}
