// 웹에서 브랜치 골라 분석하기(D-130) — /api/revisions·/api/revision-jobs. 서버가 --branch-analysis 로 떴을 때만 켜진다.
import { tr } from "./i18n";
import { api, apiUrl, LOGIN_EVENT } from "./api";

export type RefKind = "branch" | "remote" | "tag";

export interface GitRef {
  kind: RefKind;
  name: string;
  sha: string;
  date: string | null;
  subject: string;
  /** 이 커밋을 이미 분석해 둔 스냅샷 */
  snapshot?: string;
}

export type JobState = "queued" | "checkout" | "analyze" | "save" | "done" | "failed";

export interface RevisionJob {
  id: string;
  system: string;
  rev: string;
  kind: RefKind | "commit";
  sha: string;
  snapshot: string;
  state: JobState;
  finished: boolean;
  reused: boolean;
  created: string;
  finishedAt: string | null;
  nodes?: number;
  edges?: number;
  by?: string;
  message?: string;
  /** 끝났으면 시스템 고르개로 열 id(<시스템>@<스냅샷>) */
  open?: string;
}

export interface SavedRevision {
  snapshot: string;
  savedAt: string;
  nodes: number;
  edges: number;
  open: string;
}

export interface Revisions {
  enabled: boolean;
  writable: boolean;
  hint?: string;
  available?: boolean;
  system?: string;
  current?: string;
  repo?: { top: string; prefix: string; head: string; headRef: string };
  refs?: GitRef[];
  truncated?: boolean;
  saved?: SavedRevision[];
  jobs?: RevisionJob[];
}

export interface RevisionJobs {
  enabled: boolean;
  busy?: boolean;
  jobs?: RevisionJob[];
}

export const STATE_LABEL: Record<JobState, string> = {
  queued: tr("기다림"),
  checkout: tr("꺼내는 중"),
  analyze: tr("분석 중"),
  save: tr("저장 중"),
  done: tr("끝남"),
  failed: tr("실패"),
};

export const KIND_TEXT: Record<string, string> = { branch: tr("브랜치"), remote: tr("원격"), tag: tr("태그"), commit: tr("커밋") };

export function revisions(): Promise<Revisions> {
  return api<Revisions>("revisions");
}

export function revisionJobs(): Promise<RevisionJobs> {
  return api<RevisionJobs>("revision-jobs");
}

/** 분석을 맡긴다. 같은 출처 화면이라는 머리(X-Sysmri-Write)를 붙인다 — 서버는 이것 없는 요청을 거절한다. */
export async function submitRevision(rev: string, force = false): Promise<RevisionJob> {
  const res = await fetch(apiUrl("revisions", {}), {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Sysmri-Write": "1" },
    body: JSON.stringify({ rev, force }),
  });
  if (res.status === 401 && typeof window !== "undefined") window.dispatchEvent(new Event(LOGIN_EVENT));
  const body = await res.json().catch(() => ({ error: res.statusText }));
  if (!res.ok) throw new Error(body.error ?? `HTTP ${res.status}`);
  return body.job as RevisionJob;
}

/** 종류·글자로 거른다(이름·제목·커밋 앞부분, 대소문자 무시). */
export function filterRefs(refs: GitRef[], kind: RefKind | "", q: string): GitRef[] {
  const t = q.trim().toLowerCase();
  return refs.filter(
    (r) =>
      (!kind || r.kind === kind) &&
      (!t || r.name.toLowerCase().includes(t) || r.subject.toLowerCase().includes(t) || r.sha.startsWith(t)),
  );
}

/** 아직 돌거나 기다리는 작업이 있나(있으면 화면이 되풀이해 묻는다). */
export function anyRunning(jobs: RevisionJob[] | undefined): boolean {
  return !!jobs?.some((j) => !j.finished);
}

/** 손으로 친 커밋이 해시 모양인가(서버도 같은 규칙으로 다시 본다). */
export function looksLikeSha(s: string): boolean {
  return /^[0-9a-fA-F]{7,64}$/.test(s.trim());
}
