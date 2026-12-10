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
