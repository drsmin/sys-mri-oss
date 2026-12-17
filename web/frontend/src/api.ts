import { LANG, tr } from "./i18n";
// /api 응답 모양. 서버는 core ResultMaps·PatternMaps·StackMaps·SnapshotMaps 를 그대로 돌려준다(MCP 와 같음, FR-45).

export type Kind = "ENTRYPOINT" | "FUNCTION" | "TYPE" | "QUERY" | "TABLE" | "CONTAINER";
export type Conf = "high" | "medium" | "low";

export interface NodeSummary {
  id: string;
  kind: Kind;
  name: string;
  location: string;
}

export interface Hop {
  from: string;
  kind: string;
  to: string;
  location: string;
  confidence: Conf;
  tx?: string;
}

export interface Status {
  system: string;
  snapshot: string;
  sourceRoot: string | null;
  sourceAvailable: boolean;
  nodes: number;
  edges: number;
  nodesByKind: Record<string, number>;
  edgesByKind: Record<string, number>;
  edgesByConfidence: Record<string, number>;
}

export interface TraceResult {
  entry: string;
  truncated: boolean;
  endpoints: { table: string; crud: string; confidence: Conf }[];
  paths: { confidence: Conf; hops: Hop[] }[];
  /** 진입점에서 닿지만 테이블로 이어지지 않는 SQL(시퀀스·프로시저·동적). 없으면 키가 없다(D-084). */
  sqlWithoutTables?: { sql: string; type?: string; reason: string; via: string; confidence: Conf; location: string }[];
  nodes: Record<string, NodeSummary>;
}

export interface ImpactHit extends NodeSummary {
  confidence: Conf;
  candidate: boolean;
  path: Hop[];
}

export interface ImpactResult {
  target: string;
  total: number;
  truncated: boolean;
  hits: ImpactHit[];
  nodes: Record<string, NodeSummary>;
}

export interface TableInfo extends NodeSummary {
  reads: number;
  writes: number;
  columns: string[];
}

export interface PatternStat {
  id: string;
  name: string;
  group: string;
  stages: string;
  transactions: number;
  full: number;
  averageRate: number;
  entries: string[];
}

/** 지난 분석 대비(D-074): serve --prev 로 지난 분석을 붙였을 때만 available. */
export interface MriDiff {
  available: boolean;
  previous?: string;
  current?: string;
  // D-075: recomputed = 지난 그래프를 이번 규칙으로 다시 계산 · digest = 지난 결과서 요지 파일
  method?: "recomputed" | "digest";
  ruleGaps?: { rule: string; previous: string; current: string }[];
  ruleAffectedAreas?: string[];
  hint?: string;
  metrics?: { label: string; before: string; after: string; delta: string }[];
  areas?: { area: string; added: number; removed: number; changed: number }[];
  changes?: { area: string; kind: string; item: string; before: string; after: string }[];
}

// D-077: 여러 회차 추이 — 지난 결과서 요지들 + 이번 분석(마지막 회차)
export interface MriTrend {
  available: boolean;
  hint?: string;
  ruleBreaks?: boolean;
  rounds?: {
    round: number;
    column: string;
    label: string;
    date: string;
    target: string;
    current: boolean;
    added?: number;
    removed?: number;
    changed?: number;
    changedAreas?: string[];
    ruleGaps?: { rule: string; previous: string; current: string }[];
    ruleAffectedAreas?: string[];
  }[];
  series?: { name: string; unit: string; values: string[]; delta: string }[];
  transactionsTotal?: number;
  transactions?: {
    key: string;
    name: string;
    values: string[];
    grades: string[];
    delta: string;
    gradeChange: string;
  }[];
}

export interface Patterns {
  rules: string;
  transactions: number;
  reviewQueue: number;
  irregularPercent: number;
  threshold: number;
  patterns: PatternStat[];
  unclassified: string[];
}

export interface QueueItem {
  entry: string;
  name: string;
  location: string;
  pattern: string | null;
  match: string;
  rate: number;
  review: boolean;
  reasons: string[];
  deviations: string[];
  observed: string[];
  tables: string[];
  steps: string[];
}

export interface Queue {
  rules: string;
  threshold: number;
  total: number;
  ofTransactions: number;
  truncated: boolean;
  items: QueueItem[];
}

export interface FlowDetail {
  observed: string;
  paths: number;
  codes: string[];
  classified: boolean;
  pattern?: string;
  patternName?: string;
  expected?: string;
  rate: number;
  deviations: { type: string; stage: string; node?: string; location?: string }[];
  steps: { stage: string; node: string; location: string; basis: string }[];
  examplePath: Hop[];
}

export interface TransactionDetail extends QueueItem {
  endpoints: { table: string; crud: string; confidence: Conf }[];
  flows: FlowDetail[];
}

export interface StackItem {
  category: string;
  name: string;
  versions: string[];
  eol?: { version: string; status: string; since?: string; note?: string }[];
  evidence: { version: string; location: string; basis: string; snippet: string }[];
  evidenceTotal: number;
}

export interface Stack {
  summary: Record<string, string[]>;
  flagged: string[];
  eolAsOf: string[];
  vulnAsOf?: string;
  vulnSource?: string;
  vulnCount?: number;
  exceptedCount?: number;
  // 예외 만료 임박·만료 줄(D-080) — 있을 때만
  exceptionsExpiring?: number;
  exceptionsLapsed?: number;
  expiringDays?: number;
  jarHashResolved?: number;
  // 소스 문법 수준 > 빌드 대상 Java 같은 경고(D-082) — 있을 때만
  warnings?: string[];
  items: StackItem[];
}

// 오프라인 취약점(D-066): /api/vulns — core VulnQuery 그대로(MCP vulnerabilities 와 같음).
export type Severity = "CRITICAL" | "HIGH" | "MEDIUM" | "LOW" | "UNKNOWN";

export interface VulnHit {
  id: string;
  advisory: string;
  cves: string[];
  severity: Severity;
  coord: string;
  version: string;
  fixed: string;
  exact: boolean;
  summary: string;
  stack: string;
  location: string;
  module: string;
  excepted?: boolean;
  exception?: VulnException;
}

// 은행 예외 목록(D-070): 받아들인 취약점. state=ACTIVE 면 가려져 excepted 로, EXPIRED 면 items 에 다시.
export interface VulnException {
  state: "ACTIVE" | "EXPIRED";
  expires: string;
  daysLeft: number;
  expiresSoon: boolean;
  approver: string;
  reason: string;
  target: string;
  // 모듈 범위(D-080): 대상 끝 [모듈,…] — 그 모듈(경로 앞부분) 근거만 가린다. 없으면 모든 모듈
  modules?: string[];
  id: string;
  source: string;
  // 만료 임박·만료 목록에서: 이 줄이 가리는(만료면 다시 보이는) 근거 수
  covers?: number;
}

export interface BundleAdvisory {
  id: string;
  advisory: string;
  cves: string[];
  severity: Severity;
  package: string;
  affected: string[];
  summary: string;
  affectsSystem: boolean;
  systemHits?: string[];
  modules?: string[];
  excepted?: boolean;
}

// 지난 번들 대비(D-068): scope=changes — 새로 걸림·바뀜·해소와 사유.
export type ChangeKind = "NEW" | "CHANGED" | "RESOLVED";

export interface VulnChange extends VulnHit {
  change: ChangeKind;
  reason: string;
  beforeSeverity?: Severity;
  beforeFixed?: string;
}

export interface Vulns {
  loaded: boolean;
  hint?: string;
  asOf?: string;
  source?: string;
  built?: string;
  bundleSize?: number;
  scope?: "system" | "bundle" | "changes";
  previousLoaded?: boolean;
  previous?: { asOf: string; source: string; built: string; bundleSize: number; reversed: boolean };
  counts?: Record<ChangeKind | "UNCHANGED", number>;
  advisoryCounts?: Record<ChangeKind, number>;
  total?: number;
  bySeverity?: Record<string, number>;
  modules?: string[];
  items?: (VulnHit | BundleAdvisory | VulnChange)[];
  exceptionsLoaded?: boolean;
  exceptions?: {
    today: string;
    entries: number;
    hidden: number;
    expired: number;
    expiresSoon: number;
    // 만료 임박 날수(결과서 기준 vuln.expiring.days, 기본 30)와 그 안에 만료되는 줄·이미 만료된 줄(D-080)
    soonDays?: number;
    expiring?: VulnException[];
    lapsed?: VulnException[];
    unused: VulnException[];
  };
  exceptedTotal?: number;
  excepted?: VulnHit[];
  // jar SHA-1 대응표(D-069): resolved = 해시로 좌표 확인, guessed = 아직 artifactId 추정
  jarHashes?: { loaded: boolean; hashes: number; resolved: number; guessed: number };
}

export interface FindResult {
  query: string;
  total: number;
  truncated: boolean;
  nodes: NodeSummary[];
}

export interface SearchResult {
  text: string;
  truncated: boolean;
  hits: (NodeSummary & { field: string; snippet: string })[];
}

export interface Source {
  file: string;
  line: number;
  from: number;
  to: number;
  totalLines: number;
  text: string;
}

export interface NodeDetail extends NodeSummary {
  language: string;
  attributes: Record<string, string>;
  out: Record<string, number>;
  in: Record<string, number>;
  neighbors: {
    edges: (Hop & { crud?: string })[];
    nodes: NodeSummary[];
    truncated: boolean;
  };
}

/** 로그인이 필요하다는 401(D-090)을 받으면 화면이 로그인 칸을 다시 띄우게 알린다. */
export const LOGIN_EVENT = "sysmri-login";

export function needLogin(res: Response) {
  if (res.status === 401 && typeof window !== "undefined") window.dispatchEvent(new Event(LOGIN_EVENT));
}

// 웹 로그인(FR-76, D-090) — 서버가 켜지 않았으면 auth: off 뿐
export interface Me {
  auth: "on" | "off";
  methods?: ("password" | "proxy")[];
  idleMinutes?: number;
  user?: string;
  role?: "viewer" | "editor";
  via?: "password" | "proxy";
}

export async function me(): Promise<Me> {
  const res = await fetch("api/me", { cache: "no-store" });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}

/** 쓰기·로그인 요청에 붙이는 머리 — 같은 출처 화면에서 왔다는 표시(서버가 이것 없는 요청을 거절한다). */
export const WRITE_HEADERS = { "Content-Type": "application/json", "X-Sysmri-Write": "1" };

/** 아이디·비밀번호 로그인. 성공하면 서버가 HttpOnly 세션 쿠키를 준다. */
export async function login(id: string, password: string): Promise<Me> {
  const res = await fetch("api/login", { method: "POST", headers: WRITE_HEADERS, body: JSON.stringify({ id, password }) });
  const body = await res.json().catch(() => ({ error: res.statusText }));
  if (!res.ok) throw new Error(body.error ?? `HTTP ${res.status}`);
  return body;
}

export async function logout(): Promise<void> {
  await fetch("api/logout", { method: "POST", headers: WRITE_HEADERS, body: "{}" });
}

// ---- 여러 시스템(D-091) — 서버가 시스템 여럿을 띄우면 요청마다 ?system= 으로 고른다 ----

export interface SystemInfo {
  id: string;
  label?: string;
  default: boolean;
  opened: boolean;
  snapshot?: string;
  nodes?: number;
  edges?: number;
}

export interface Systems {
  default: string | null;
  systems: SystemInfo[];
}

const SYSTEM_KEY = "sysmri-system";

/** 고른 시스템: 주소의 ?system= → 지난번 고른 것(이 브라우저) → 없음(서버 기본). */
function initialSystem(): string | undefined {
  if (typeof window === "undefined") return undefined;
  try {
    return new URLSearchParams(window.location.search).get("system") ?? localStorage.getItem(SYSTEM_KEY) ?? undefined;
  } catch {
    return undefined;
  }
}

let currentSystem: string | undefined = initialSystem();

/** 지금 고른 시스템(없으면 서버 기본). */
export function selectedSystem(): string | undefined {
  return currentSystem;
}

/** 고른 시스템을 바꾼다(볼 수 없는 것이면 undefined 로 되돌릴 때도). 화면을 다시 그리는 것은 부른 쪽 몫. */
export function chooseSystem(id: string | undefined) {
  currentSystem = id;
  try {
    if (id) localStorage.setItem(SYSTEM_KEY, id);
    else localStorage.removeItem(SYSTEM_KEY);
  } catch {
    // 저장소를 못 쓰면 이번 화면에서만
  }
}

/** 시스템 고르개 목록(로그인했으면 볼 수 있는 것만). */
export async function systems(): Promise<Systems> {
  // 고른 것이 브랜치 스냅샷(<시스템>@<스냅샷>, D-130)이면 서버를 다시 띄운 뒤에도 목록에 오르게 함께 보낸다
  const q = currentSystem ? `?system=${encodeURIComponent(currentSystem)}` : "";
  const res = await fetch(`api/systems${q}`, { cache: "no-store" });
  needLogin(res);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}

function withSystem(q: URLSearchParams): URLSearchParams {
  if (currentSystem && !q.has("system")) q.append("system", currentSystem);
  // 고른 말을 늘 밝힌다(D-147): 서버는 lang 이 없으면 브라우저 Accept-Language 를 따르므로, 한국어를 골랐어도 보낸다.
  if (typeof document !== "undefined" && !q.has("lang")) q.append("lang", LANG);
  return q;
}

/** GET /api/<path>?<params>. 오류면 서버의 {error} 문장으로 던진다. */
export async function api<T>(path: string, params: Record<string, string | number | undefined> = {}): Promise<T> {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== "") q.append(k, String(v));
  }
  withSystem(q);
  const res = await fetch(`api/${path}${q.size ? "?" + q.toString() : ""}`);
  needLogin(res);
  const body = await res.json().catch(() => ({ error: res.statusText }));
  if (!res.ok) throw new Error(body.error ?? `HTTP ${res.status}`);
  return body as T;
}

export const KIND_LABEL: Record<string, string> = {
  ENTRYPOINT: tr("화면·URL"),
  FUNCTION: tr("메서드"),
  TYPE: tr("타입"),
  QUERY: "SQL",
  TABLE: tr("테이블"),
  CONTAINER: tr("파일"),
};

export const CONF_LABEL: Record<string, string> = { high: tr("높음"), medium: tr("중간"), low: tr("낮음") };

// ---- 변경 영향도 리포트(FR-100~104) · CRUD 매트릭스(FR-36) ----

export interface ReportItem {
  id: string;
  name: string;
  location: string;
  crud: string;
  /** CRUD 글자마다 그 글자를 만든 SQL id(D-086). CRUD 가 없으면 키가 없다. */
  crudBy?: Record<string, string[]>;
  confidence: Conf;
  candidate: boolean;
  evidence: Hop[];
}

export interface ReportScreen extends ReportItem {
  url: string;
  pattern: string;
  patternName: string;
  match: string;
  rate: number;
  irregular: boolean;
  txCodes: string[];
}

export interface ReportTx extends ReportItem {
  mci: string;
  usedBy: string[];
  touches: string[];
}

export interface TestTarget {
  rank: number;
  id: string;
  name: string;
  crud: string;
  risk: number;
  level: "높음" | "중간" | "낮음";
  factors: string[];
  scenarios: string[];
  existingTests: string[];
  candidate: boolean;
}

export interface ImpactReport {
  meta: Record<string, string>;
  summary: Record<string, number>;
  requests: { spec: string; kind: string; resolved: boolean; nodes: string[]; note: string }[];
  warnings: string[];
  changes: string[];
  unresolved: string[];
  code: ReportItem[];
  screens: ReportScreen[];
  transactions: ReportTx[];
  tables: ReportItem[];
  mci: { id: string; interface: string; name: string; location: string; crud: string }[];
  tests: TestTarget[];
  truncated: string[];
  nodes: Record<string, NodeSummary>;
}

export interface CrudCell {
  crud: string;
  confidence: Conf;
  candidate: boolean;
  columns?: Record<string, string>;
  queries?: string[];
}

export interface CrudRow {
  id: string;
  name: string;
  location: string;
  cells: Record<string, CrudCell>;
}

export interface CrudMatrix {
  tables: string[];
  screens: CrudRow[];
  transactions: CrudRow[];
}

/** /api/<path> 내려받기 주소(같은 인자, change 는 여러 번). */
export function apiUrl(path: string, params: Record<string, string | string[] | undefined>): string {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    for (const x of Array.isArray(v) ? v : [v]) if (x !== undefined && x !== "") q.append(k, x);
  }
  withSystem(q);
  return `api/${path}${q.size ? "?" + q.toString() : ""}`;
}

/** GET 인데 같은 이름 인자가 여럿(change=…&change=…). */
export async function apiMulti<T>(path: string, params: Record<string, string | string[] | undefined>): Promise<T> {
  const res = await fetch(apiUrl(path, params));
  needLogin(res);
  const body = await res.json().catch(() => ({ error: res.statusText }));
  if (!res.ok) throw new Error(body.error ?? `HTTP ${res.status}`);
  return body as T;
}

// 현대화 난이도(D-025) — core DifficultyMaps 모양, MCP difficulty_scores 와 같다.
export type ComponentKey = "complexity" | "irregularity" | "dependency" | "debt";
export type Components = Record<ComponentKey, number>;

export interface DifficultyFactor {
  component: ComponentKey;
  key: string;
  label: string;
  count: number;
  points: number;
  detail?: string[];
}

export interface DifficultyTx {
  rank: number;
  entry: string;
  name: string;
  location: string;
  score: number;
  components: Components;
  pattern: string | null;
  match: string;
  rate: number;
  modules: string[];
  quickWin: boolean;
  factors?: DifficultyFactor[];
  notes?: string[];
}

export interface DifficultyModule {
  module: string;
  score: number;
  components: Components;
  transactions: number;
  min: number;
  max: number;
  shared: boolean;
  entries: string[];
}

export interface DifficultyFormula {
  total: string;
  component: string;
  order: string;
  settings: Record<string, string>;
}

export interface Difficulty {
  weights: string;
  rules: string;
  eolAsOf: string[];
  systemScore: number;
  systemComponents: Components;
  scope: "transaction" | "module";
  total: number;
  transactions?: DifficultyTx[];
  modules?: DifficultyModule[];
  truncated: boolean;
  formula: DifficultyFormula;
}

export interface DifficultyOne {
  weights: string;
  rules: string;
  transactionCount: number;
  transaction: DifficultyTx;
  formula: DifficultyFormula;
}

// 예외 목록 고치기(D-078): /api/vuln-exceptions — 파일이 원본. 쓰기는 serve --vuln-exceptions-writable 일 때만.
export interface ExceptionRow extends VulnException {
  file: string;
  line: number;
  hits: number;
}

export interface ExceptionHistory {
  at: string;
  by: string;
  from: string;
  action: "add" | "extend" | "edit" | "delete";
  location: string;
  before: string;
  after: string;
}

export interface ExceptionList {
  configured: boolean;
  writable: boolean;
  /** 웹 로그인을 켰을 때 로그인한 사람 — 이력의 변경자로 서버가 쓴다(D-090). */
  user?: string;
  hint?: string;
  today?: string;
  files?: { path: string; version: string; history: string; error?: string }[];
  entries?: ExceptionRow[];
  history?: ExceptionHistory[];
}

export type ExceptionAction = "add" | "extend" | "edit" | "delete";

export interface ExceptionChange {
  action: ExceptionAction;
  file: string;
  line?: number;
  version: string;
  id?: string;
  target?: string;
  expires?: string;
  approver?: string;
  reason?: string;
  /** 로그인을 켰으면 서버가 무시하고 로그인 아이디를 쓴다. */
  by: string;
}

/** 쓰기 실패: conflict 면 그사이 파일이 바뀐 것(새로 불러와 다시). */
export class WriteError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly conflict: boolean,
  ) {
    super(message);
  }
}

/** 예외 줄 하나 바꾸기. 같은 출처 화면이라는 머리(X-Sysmri-Write)를 붙인다 — 서버는 이것 없는 쓰기를 거절한다. */
export async function changeException(c: ExceptionChange): Promise<{ ok: boolean; version: string; location: string }> {
  const res = await fetch(apiUrl("vuln-exceptions", {}), {
    method: "POST",
    headers: WRITE_HEADERS,
    body: JSON.stringify(c),
  });
  needLogin(res);
  const body = await res.json().catch(() => ({ error: res.statusText }));
  if (!res.ok) throw new WriteError(body.error ?? `HTTP ${res.status}`, res.status, body.conflict === true);
  return body;
}

/** yyyy-MM-dd 에 날을 더한다(UTC 로 계산해 시간대에 흔들리지 않는다). */
export function addDays(date: string, days: number): string {
  const d = new Date(date + "T00:00:00Z");
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

// ---- 두 스냅샷 그래프 차이(D-088) — core SnapshotDiffs 모양, MCP diff_snapshots 와 같다 ----

export interface DiffTotals {
  added: number;
  removed: number;
  changed: number;
}

export interface DiffNode extends NodeSummary {
  /** changedNodes 만: 바뀐 것(name·file·kind·attributes …) */
  what?: string[];
  before?: string;
  beforeLocation?: string;
}

export interface DiffEdge {
  from: string;
  kind: string;
  to: string;
  location: string;
  confidence: Conf;
  crud?: string;
  /** changedEdges 만 */
  beforeConfidence?: Conf;
}

export interface SnapshotDiff {
  available: boolean;
  hint?: string;
  snapshots?: string[];
  system?: string;
  base?: string;
  head: string;
  same?: boolean;
  nodes?: DiffTotals;
  edges?: DiffTotals;
  nodesByKind?: Record<string, DiffTotals>;
  edgesByKind?: Record<string, DiffTotals>;
  truncated?: boolean;
  addedNodes?: DiffNode[];
  removedNodes?: DiffNode[];
  changedNodes?: DiffNode[];
  addedEdges?: DiffEdge[];
  removedEdges?: DiffEdge[];
  changedEdges?: DiffEdge[];
}

export interface SnapshotChoices {
  system: string;
  current: string;
  previous: string | null;
  defaultBase: string | null;
  snapshots: { id: string; savedAt: string; nodes: number; edges: number; current: boolean }[];
}

export const EDGE_LABEL: Record<string, string> = {
  CONTAINS: tr("포함"),
  CALLS: tr("호출"),
  DEPENDS_ON: tr("의존"),
  ROUTES_TO: tr("연결"),
  EXECUTES: tr("SQL 실행"),
  READS: tr("읽기"),
  WRITES: tr("쓰기"),
};
