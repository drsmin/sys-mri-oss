// 작은 공통 조각: 데이터 불러오기 훅, 배지, 위치 링크, 원문 패널 문맥.
import { tr } from "./i18n";
import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { CONF_LABEL, KIND_LABEL } from "./api";

export interface Loaded<T> {
  data?: T;
  error?: string;
  loading: boolean;
}

/** key 가 바뀔 때마다 다시 부른다. key 가 null 이면 부르지 않는다. */
export function useLoad<T>(key: string | null, load: () => Promise<T>): Loaded<T> {
  const [state, setState] = useState<Loaded<T>>({ loading: key !== null });
  useEffect(() => {
    if (key === null) {
      setState({ loading: false });
      return;
    }
    let alive = true;
    setState((s) => ({ data: s.data, loading: true }));
    load().then(
      (data) => alive && setState({ data, loading: false }),
      (e: Error) => alive && setState({ error: e.message, loading: false }),
    );
    return () => {
      alive = false;
    };
    // load 는 key 로 결정된다
  }, [key]);
  return state;
}

export function Status({ state, empty }: { state: Loaded<unknown>; empty?: string }) {
  if (state.error) return <div className="notice error">{state.error}</div>;
  if (state.loading && !state.data) return <div className="notice">{tr("불러오는 중…")}</div>;
  if (!state.data && empty) return <div className="notice">{empty}</div>;
  return null;
}

export function KindBadge({ kind }: { kind: string }) {
  return <span className={`badge kind-${kind}`}>{KIND_LABEL[kind] ?? kind}</span>;
}

export function ConfBadge({ confidence, candidate }: { confidence: string; candidate?: boolean }) {
  return (
    <span className="conf">
      <span className={`badge conf-${confidence}`} title={tr("신뢰도: 높음=소스·설정 근거, 중간=구현 하나뿐, 낮음=후보")}>
        {CONF_LABEL[confidence] ?? confidence}
      </span>
      {candidate && (
        <span className="badge candidate" title={tr("근거 없이 이은 후보 — 원문으로 확인이 필요하다")}>
          {tr("후보")}
        </span>
      )}
    </span>
  );
}

const SourceContext = createContext<(location: string, title?: string) => void>(() => {});

export function SourceProvider({ open, children }: { open: (l: string, t?: string) => void; children: ReactNode }) {
  return <SourceContext.Provider value={open}>{children}</SourceContext.Provider>;
}

export function useOpenSource() {
  return useContext(SourceContext);
}

/** 파일:줄 — 누르면 원문 패널이 열린다. */
export function Loc({ location, title }: { location: string; title?: string }) {
  const open = useOpenSource();
  if (!location) return <span className="muted">—</span>;
  const parts = location.split("/");
  const short = parts.length > 3 ? "…/" + parts.slice(-2).join("/") : location;
  return (
    <button className="loc" title={location} onClick={() => open(location, title)}>
      {short}
    </button>
  );
}

export function Card({ title, children, right }: { title: string; children: ReactNode; right?: ReactNode }) {
  return (
    <section className="card">
      <header>
        <h2>{title}</h2>
        {right}
      </header>
      {children}
    </section>
  );
}

/** 규칙 판 문자열(java-default@… (lang-java-….jar) + js-default@… …)은 길어 카드 머리를 몇 줄로 늘린다(D-146) — 칩 하나 + 말풍선. */
export function RulesChip({ rules }: { rules: string }) {
  const n = rules.split(" + ").filter((x) => x.trim()).length;
  return (
    <span className="chip-rules" title={rules}>
      {tr("규칙 판 {n}개", { n })}
    </span>
  );
}

/** sysmri ui(실행 화면)로 띄웠는지 — 빈 상태에서 "새 분석" 으로 보낼 수 있는지(D-146). */
export const LauncherContext = createContext(false);

/**
 * 빈 상태 공통 틀(D-146): 한 줄 제목 + 할 일 한 줄 + (있으면) 단추. 명령줄 옵션 같은 긴 설명은 접힌 "자세히" 로.
 * 예전엔 CLI 옵션 설명 덩어리가 그대로 보였다.
 */
export function EmptyState({
  icon = "○",
  title,
  hint,
  detail,
  action,
  runHint,
}: {
  icon?: string;
  title: ReactNode;
  hint?: ReactNode;
  detail?: ReactNode;
  action?: ReactNode;
  /** 실행 화면으로 띄웠을 때만 보이는 "새 분석에서 …" 안내 */
  runHint?: string;
}) {
  const launcher = useContext(LauncherContext);
  return (
    <div className="empty-state">
      <div className="empty-icon" aria-hidden>
        {icon}
      </div>
      <div className="empty-body">
        <div className="empty-title">{title}</div>
        {hint && <div className="empty-hint">{hint}</div>}
        {(action || (launcher && runHint)) && (
          <div className="empty-actions">
            {action}
            {launcher && runHint && (
              <a className="button" href="#/run">
                {runHint}
              </a>
            )}
          </div>
        )}
        {detail && (
          <details className="empty-detail">
            <summary>{tr("자세히")}</summary>
            <div>{detail}</div>
          </details>
        )}
      </div>
    </div>
  );
}

/** 긴 경로·id 는 앞을 줄이고 끝(파일 이름)을 남긴다(D-146) — 단어 중간 줄바꿈 대신. 전체는 말풍선. */
export function PathTail({ text, className = "" }: { text: string; className?: string }) {
  return (
    <div className={`path-tail muted small mono ${className}`} title={text}>
      <bdi>{text}</bdi>
    </div>
  );
}
