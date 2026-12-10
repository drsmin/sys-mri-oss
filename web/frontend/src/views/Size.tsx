// 시스템 규모(D-128): 언어·모듈별 소스량, 기능 수, 기능점수 간이법 근사(추정)와 개발원가 참고값.
// /api/size 는 MCP system_size 와 같은 답이다. 처리 단위 표는 종류(화면·API·거래코드·배치)·유형(EI·EO·EQ·NONE)·낱말로 거른다.
import { ko, LANG, LOCALE, tr } from "../i18n";
import { useEffect, useState } from "react";
import { api, apiUrl } from "../api";
import { go } from "../router";
import { Card, Loc, Status, useLoad } from "../ui";

export type FpType = "EI" | "EO" | "EQ" | "ILF" | "EIF" | "NONE";

export interface SizeAnswer {
  summary: {
    files: number;
    lines: number;
    code: number;
    comment: number;
    blank: number;
    testFiles: number;
    testCode: number;
    generatedCode: number;
    externalCode: number;
    codeByGroup: Record<string, number>;
    features: Record<string, number>;
    functionPoints: Partial<Record<FpType, number>> & {
      fp: number;
      dataPoints: number;
      transactionPoints: number;
      method: string;
      price: number;
      adjust: number;
      cost: number;
      costNote: string;
      locPerFp: number;
      weights?: Partial<Record<FpType, number>>;
    };
  };
  languages: Record<string, string>[];
  modules: Record<string, string>[];
  matched: number;
  units: {
    name: string;
    kind: string;
    type: FpType;
    why: string;
    writes: string[];
    reads: string[];
    entries: string[];
    module: string;
    location: string;
  }[];
  data: { table: string; type: FpType; writers: number; readers: number; why: string }[];
  truncated: boolean;
  certaintyNote: string;
  limits: string;
}

const FP_LABEL: Record<FpType, string> = {
  EI: tr("외부 입력(쓰기)"),
  EO: tr("외부 출력(집계·출력)"),
  EQ: tr("외부 조회(읽기)"),
  ILF: tr("내부 논리 파일"),
  EIF: tr("외부 연계 파일"),
  NONE: tr("테이블 없음(점수 0)"),
};
const KINDS = [ko("화면"), "API", ko("거래코드"), ko("배치")];
const TYPES: FpType[] = ["EI", "EO", "EQ", "NONE"];

const n = (v: number | undefined) => (v ?? 0).toLocaleString(LOCALE);
const one = (v: number) => (Math.round(v * 10) / 10).toLocaleString(LOCALE);

/** 원가를 읽기 쉬운 단위로: 1억 이상이면 "억", 아니면 "만 원". */
export function won(v: number): string {
  if (LANG === "en") return tr("{0}원", { "0": new Intl.NumberFormat("en-US", { notation: "compact", maximumFractionDigits: 1 }).format(v) });
  if (v >= 100_000_000) return tr("{0}억 원", { "0": (Math.round(v / 10_000_000) / 10).toLocaleString(LOCALE) });
  if (v >= 10_000) return tr("{0}만 원", { "0": Math.round(v / 10_000).toLocaleString(LOCALE) });
  return tr("{0}원", { "0": v.toLocaleString(LOCALE) });
}

/** 기능점수 행: 유형별 수 × 가중치(가중치가 없으면 점수 칸은 비운다). */
export function fpRows(fp: SizeAnswer["summary"]["functionPoints"]) {
  return (["ILF", "EIF", "EI", "EO", "EQ"] as FpType[]).map((t) => {
    const count = fp[t] ?? 0;
    const w = fp.weights?.[t];
    return { type: t, label: FP_LABEL[t], count, weight: w, points: w === undefined ? undefined : count * w };
  });
}

/** 큰 것부터 막대. 0 은 뺀다. */
export function groupBars(by: Record<string, number>): { key: string; n: number; pct: number }[] {
  const rows = Object.entries(by)
    .filter(([, v]) => v > 0)
    .sort((a, b) => b[1] - a[1]);
  const total = rows.reduce((s, [, v]) => s + v, 0) || 1;
  return rows.map(([key, v]) => ({ key, n: v, pct: (v / total) * 100 }));
}

export function SizeView({ kind, type, q }: { kind?: string; type?: string; q?: string }) {
  const params = { kind, type, q, limit: 500 };
  const data = useLoad(JSON.stringify(params), () => api<SizeAnswer>("size", params));
  const [text, setText] = useState(q ?? "");
  useEffect(() => setText(q ?? ""), [q]);
  const nav = (o: { kind?: string; type?: string; q?: string }) => go("size", { kind, type, q, ...o });
  const d = data.data;
  const s = d?.summary;
  const fp = s?.functionPoints;
  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <h1 className="title">{tr("시스템 규모")}</h1>
        <span className="muted small">{tr("소스량은 센 값, 기능점수는 그래프로 잡은 근사(추정)다")}</span>
        <span className="spacer" />
        <a className="button" href={apiUrl("size/export", { format: "xlsx" })} download>
          {tr("엑셀")}
        </a>
        <a className="button" href={apiUrl("size/export", { format: "md" })} download>
          Markdown
        </a>
      </div>
      <Status state={data} />
      {s && fp && d && (
        <>
          <div className="kpis">
            <Tile label={tr("코드 줄(업무)")} value={n(s.code)} note={tr("파일 {0} · 주석 {1} · 빈 줄 {2}", { "0": n(s.files), "1": n(s.comment), "2": n(s.blank) })} />
            <Tile label={tr("시험 코드 줄")} value={n(s.testCode)} note={tr("시험 파일 {0}", { "0": n(s.testFiles) })} />
            <Tile
              label={tr("뺀 코드 줄")}
              value={n(s.generatedCode + s.externalCode)}
              note={tr("생성 {0} · 들여온 {1}", { "0": n(s.generatedCode), "1": n(s.externalCode) })}
            />
            <Tile label={tr("기능점수(추정)")} value={one(fp.fp)} note={tr("데이터 {0} + 트랜잭션 {1}", { "0": one(fp.dataPoints), "1": one(fp.transactionPoints) })} />
            <Tile label={tr("개발원가 참고값")} value={won(fp.cost)} note={tr("FP당 {0}원 · 보정 {adjust}", { "0": n(fp.price), adjust: fp.adjust })} />
            <Tile label={tr("FP당 코드 줄")} value={one(fp.locPerFp)} note={tr("코드 줄 ÷ 기능점수")} />
          </div>
          <div className="cols">
            <Card title={tr("묶음별 코드 줄")}>
              <div className="bars">
                {groupBars(s.codeByGroup).map((r) => (
                  <div key={r.key} className="bar-row">
                    <div className="bar-label">{r.key}</div>
                    <div className="bar-track">
                      <div className="bar" style={{ width: `${r.pct}%` }} />
                    </div>
                    <div className="bar-value">
                      {n(r.n)} <span className="muted small">· {Math.round(r.pct)}%</span>
                    </div>
                  </div>
                ))}
              </div>
            </Card>
            <Card title={tr("기능 수")}>
              <table className="grid compact">
                <tbody>
                  {Object.entries(s.features).map(([k, v]) => (
                    <tr key={k}>
                      <td>{k}</td>
                      <td className="num">{n(v)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </Card>
          </div>
          <Card title={tr("기능점수(추정)")} right={<span className="muted small">{fp.method}</span>}>
            <table className="grid compact">
              <thead>
                <tr>
                  <th>{tr("유형")}</th>
                  <th>{tr("설명")}</th>
                  <th className="num">{tr("수")}</th>
                  <th className="num">{tr("가중치")}</th>
                  <th className="num">{tr("점수")}</th>
                </tr>
              </thead>
              <tbody>
                {fpRows(fp).map((r) => (
                  <tr key={r.type}>
                    <td className="mono">{r.type}</td>
                    <td>{r.label}</td>
                    <td className="num">{n(r.count)}</td>
                    <td className="num">{r.weight ?? "—"}</td>
                    <td className="num">{r.points === undefined ? "—" : one(r.points)}</td>
                  </tr>
                ))}
                {(fp.NONE ?? 0) > 0 && (
                  <tr className="muted">
                    <td className="mono">NONE</td>
                    <td>{FP_LABEL.NONE}</td>
                    <td className="num">{n(fp.NONE)}</td>
                    <td className="num">0</td>
                    <td className="num">0</td>
                  </tr>
                )}
              </tbody>
            </table>
            <p className="muted small">{fp.costNote}</p>
          </Card>
          <div className="cols">
            <Card title={tr("언어별 소스량")}>
              <RecordTable rows={d.languages} />
            </Card>
            <Card title={tr("모듈별 규모")}>
              <RecordTable rows={d.modules} />
            </Card>
          </div>
          <Card title={tr("처리 단위 {0}{1}", { "0": n(d.matched), "1": d.truncated ? "+" : "" })} right={<span className="muted small">{tr("트랜잭션 기능의 근거")}</span>}>
            <form
              className="toolbar wrap"
              onSubmit={(e) => {
                e.preventDefault();
                nav({ q: text.trim() || undefined });
              }}
            >
              <label className="small">
                {tr("종류")}{" "}
                <select value={kind ?? ""} onChange={(e) => nav({ kind: e.target.value || undefined })}>
                  <option value="">{tr("전부")}</option>
                  {KINDS.map((k) => (
                    <option key={k} value={k}>
                      {tr(k)}
                    </option>
                  ))}
                </select>
              </label>
              <label className="small">
                {tr("유형")}{" "}
                <select value={type ?? ""} onChange={(e) => nav({ type: e.target.value || undefined })}>
                  <option value="">{tr("전부")}</option>
                  {TYPES.map((t) => (
                    <option key={t} value={t}>
                      {t} {FP_LABEL[t]}
                    </option>
                  ))}
                </select>
              </label>
              <input value={text} onChange={(e) => setText(e.target.value)} placeholder={tr("처리·테이블·모듈 낱말")} />
              <button type="submit">{tr("거르기")}</button>
            </form>
            <div className="table-wrap">
              <table className="grid compact">
                <thead>
                  <tr>
                    <th>{tr("처리")}</th>
                    <th>{tr("종류")}</th>
                    <th>{tr("유형")}</th>
                    <th>{tr("근거")}</th>
                    <th>{tr("쓰는 테이블")}</th>
                    <th>{tr("읽는 테이블")}</th>
                    <th>{tr("위치")}</th>
                  </tr>
                </thead>
                <tbody>
                  {d.units.map((u) => (
                    <tr key={u.name + u.location}>
                      <td className="mono breakable" title={u.entries.join("\n")}>
                        {u.name}
                      </td>
                      <td className="nowrap">{u.kind}</td>
                      <td>
                        <span className={`badge ${u.type === "NONE" ? "warn" : "tx"}`} title={FP_LABEL[u.type]}>
                          {u.type}
                        </span>
                      </td>
                      <td className="small">{u.why}</td>
                      <td className="mono small">{u.writes.join(", ") || "—"}</td>
                      <td className="mono small">{u.reads.join(", ") || "—"}</td>
                      <td>
                        <Loc location={u.location} title={u.name} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Card>
          <Card title={tr("데이터 기능 {0}", { "0": n(d.data.length) })} right={<span className="muted small">{tr("테이블 = 논리 파일로 본 근사")}</span>}>
            <div className="table-wrap">
              <table className="grid compact">
                <thead>
                  <tr>
                    <th>{tr("테이블")}</th>
                    <th>{tr("유형")}</th>
                    <th className="num">{tr("쓰는 처리")}</th>
                    <th className="num">{tr("읽는 처리")}</th>
                    <th>{tr("근거")}</th>
                  </tr>
                </thead>
                <tbody>
                  {d.data.map((x) => (
                    <tr key={x.table}>
                      <td className="mono">{x.table}</td>
                      <td>
                        <span className="badge" title={FP_LABEL[x.type]}>
                          {x.type}
                        </span>
                      </td>
                      <td className="num">{x.writers}</td>
                      <td className="num">{x.readers}</td>
                      <td className="small">{x.why}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Card>
          <div className="notice">
            <div>{d.certaintyNote}</div>
            <div className="muted small">{d.limits}</div>
          </div>
        </>
      )}
    </div>
  );
}

export function Tile({ label, value, note, tone }: { label: string; value: string; note?: string; tone?: "warn" }) {
  return (
    <div className={`kpi ${tone ?? ""}`}>
      <div className="kpi-label">{label}</div>
      <div className="kpi-value">{value}</div>
      {note && <div className="kpi-note">{note}</div>}
    </div>
  );
}

/** 서버가 머리말 → 값 맵으로 준 표를 그대로. 숫자 칸은 오른쪽 정렬. */
export function RecordTable({ rows }: { rows: Record<string, string>[] }) {
  if (!rows.length) return <div className="muted small">{tr("없음")}</div>;
  const header = Object.keys(rows[0]);
  const numeric = (v: string) => /^[\d,.%]+$/.test(v);
  return (
    <div className="table-wrap">
      <table className="grid compact">
        <thead>
          <tr>
            {header.map((h) => (
              <th key={h}>{h}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((r, i) => (
            <tr key={i}>
              {header.map((h) => (
                <td key={h} className={numeric(r[h] ?? "") ? "num" : undefined}>
                  {r[h]}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
