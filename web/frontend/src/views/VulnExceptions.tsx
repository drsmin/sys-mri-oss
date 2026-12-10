// 예외 목록 고치기(D-078). 파일이 원본이다: 화면은 서버가 읽은 줄(파일:줄)과 판을 받고, 바꿀 때 그 판을 함께 보낸다.
// 그사이 누가 파일을 고쳤으면 서버가 409 로 거절하고 화면은 새로 불러온다. 승인자·사유·만료일·변경자는 모두 필수.
import { tr } from "../i18n";
import { type FormEvent, Fragment, useState } from "react";
import {
  addDays,
  changeException,
  type ExceptionAction,
  type ExceptionList,
  type ExceptionRow,
  type VulnHit,
  WriteError,
} from "../api";
import { Card } from "../ui";
import type { EditCtx } from "./Vulns";

/** 지금 열린 편집 칸: 어느 줄 옆에서(key) 무엇을 하나. */
export interface Editing {
  key: string;
  action: ExceptionAction;
  row?: ExceptionRow;
  hit?: VulnHit;
}

const ACTION_LABEL: Record<ExceptionAction, string> = { add: tr("추가"), extend: tr("연장"), edit: tr("수정"), delete: tr("삭제") };
const BY_KEY = "sysmri.exceptions.by";
/** 새 예외·연장의 기본 만료(기준일 + 90일). 은행 규정에 맞춰 고쳐 쓴다. */
export const DEFAULT_DAYS = 90;

function savedBy(): string {
  try {
    return localStorage.getItem(BY_KEY) ?? "";
  } catch {
    return "";
  }
}

function saveBy(by: string) {
  try {
    localStorage.setItem(BY_KEY, by);
  } catch {
    // 저장 못 해도 다음에 다시 적으면 된다
  }
}

/** 예외 응답의 source(파일:줄)로 줄을 찾는다. */
export function rowFor(ex: ExceptionList, source: string): ExceptionRow | undefined {
  return ex.entries?.find((r) => `${r.file}:${r.line}` === source);
}

function versionOf(ex: ExceptionList, file: string): string {
  return ex.files?.find((f) => f.path === file)?.version ?? "";
}

/** 대상 고르기: 이 버전만(가장 좁음) · 이 라이브러리 모든 버전 · 모든 대상(*). */
export function targetChoices(h: VulnHit): string[] {
  return [`${h.coord}@${h.version}`, h.coord, "*"];
}

/** 대상 칸 = 좌표 부분 + 모듈 범위(D-080, 끝 [모듈,…]). */
export function splitTarget(t: string): { coord: string; scope: string } {
  const b = t.indexOf("[");
  if (b < 0 || !t.endsWith("]")) return { coord: t, scope: "" };
  return { coord: t.slice(0, b).trim(), scope: t.slice(b + 1, -1) };
}

export function joinTarget(coord: string, scope: string): string {
  const ms = scope
    .split(",")
    .map((m) => m.trim())
    .filter((m) => m);
  return ms.length ? `${coord.trim()}[${ms.join(",")}]` : coord.trim();
}

/** 근거 위치에서 고를 만한 모듈 범위: 모듈(첫 폴더) · 그 파일의 폴더. */
export function scopeChoices(h: VulnHit): string[] {
  const file = h.location.replace(/:\d+$/, "");
  const dir = file.includes("/") ? file.slice(0, file.lastIndexOf("/")) : ".";
  const mod = h.module === "(루트)" ? "." : h.module;
  return [...new Set([mod, dir])];
}

export function ExceptionEditor({ ex, editing, edit }: { ex: ExceptionList; editing: Editing; edit: EditCtx }) {
  const r = editing.row;
  const h = editing.hit;
  const today = ex.today ?? new Date().toISOString().slice(0, 10);
  const later = addDays(today, DEFAULT_DAYS);
  const extendFrom = r && r.expires > today ? r.expires : today;
  const [id, setId] = useState(r?.id ?? h?.id ?? "");
  const first = splitTarget(r?.target ?? (h ? targetChoices(h)[0] : ""));
  const [target, setTarget] = useState(first.coord);
  const [scope, setScope] = useState(first.scope);
  const [expires, setExpires] = useState(editing.action === "extend" ? addDays(extendFrom, DEFAULT_DAYS) : r?.expires ?? later);
  const [approver, setApprover] = useState(r?.approver ?? "");
  const [reason, setReason] = useState(editing.action === "extend" ? "" : r?.reason ?? "");
  const [by, setBy] = useState(ex.user ?? savedBy());
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const file = r?.file ?? ex.files?.[0]?.path ?? "";
  const fixedKey = editing.action === "extend";

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      if (!ex.user) saveBy(by.trim());
      await changeException({
        action: editing.action,
        file,
        line: r?.line,
        version: versionOf(ex, file),
        id,
        target: joinTarget(target, scope),
        expires,
        approver,
        reason,
        by,
      });
      edit.changed();
    } catch (err) {
      const w = err as WriteError;
      setError(w.message);
      if (w.conflict) edit.reload();
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="exc-form" onSubmit={submit}>
      <div className="exc-title">
        <b>{tr("예외")} {ACTION_LABEL[editing.action]}</b>
        <span className="muted small">
          {r ? (
            <>
              {" "}
              <span className="mono">
                {r.file.split("/").pop()}:{r.line}
              </span>{" "}
              {tr("(지금 만료")} {r.expires}){fixedKey && tr(" — 공지·대상은 그대로, 만료일·승인자·사유를 다시 받는다")}
            </>
          ) : (
            <>
              {" "}
              → <span className="mono">{file.split("/").pop()}</span> {tr("끝에 한 줄")}
            </>
          )}
        </span>
      </div>
      <div className="exc-grid">
        <label>
          {tr("공지")}
          <input value={id} onChange={(e) => setId(e.target.value)} readOnly={fixedKey || !!h} required className="mono" />
        </label>
        <label>
          {tr("대상")}
          {h && !r ? (
            <select value={target} onChange={(e) => setTarget(e.target.value)}>
              {targetChoices(h).map((t, i) => (
                <option key={t} value={t}>
                  {t} {[tr("(이 버전만)"), tr("(모든 버전)"), tr("(모든 라이브러리)")][i]}
                </option>
              ))}
            </select>
          ) : (
            <input value={target} onChange={(e) => setTarget(e.target.value)} readOnly={fixedKey} required className="mono" />
          )}
        </label>
        <label title={tr("비우면 모든 모듈. 적으면 그 모듈(경로 앞부분) 근거만 가린다 — 쉼표로 여럿, 루트는 ., * 는 폴더 한 칸(bank-*), ** 는 여러 칸")}>
          {tr("모듈 범위")}
          <input
            value={scope}
            onChange={(e) => setScope(e.target.value)}
            readOnly={fixedKey}
            className="mono"
            placeholder={tr("비우면 모든 모듈")}
            list={h ? "exc-scope-choices" : undefined}
          />
          {h && (
            <datalist id="exc-scope-choices">
              {scopeChoices(h).map((c) => (
                <option key={c} value={c} />
              ))}
            </datalist>
          )}
        </label>
        <label>
          {tr("만료일")}
          <input type="date" value={expires} min={today} onChange={(e) => setExpires(e.target.value)} required />
        </label>
        <label>
          {tr("승인자")}
          <input value={approver} onChange={(e) => setApprover(e.target.value)} required placeholder={tr("정보보호팀 ○○○")} />
        </label>
        <label className="wide">
          {tr("사유")}
          <input
            value={reason}
            onChange={(e) => setReason(e.target.value)}
            required
            placeholder={tr("왜 받아들이나 — 검토서 번호·완화 조치·교체 계획")}
          />
        </label>
        <label>
          {tr("변경자")}
          {ex.user ? (
            <input value={ex.user} readOnly title={tr("로그인한 아이디가 이력에 남는다")} />
          ) : (
            <input value={by} onChange={(e) => setBy(e.target.value)} required placeholder={tr("이력에 남는 이름")} />
          )}
        </label>
      </div>
      {error && <div className="notice error small">{error}</div>}
      <div className="exc-buttons">
        <button type="submit" className="primary" disabled={busy}>
          {busy ? tr("저장 중…") : tr("파일에 저장")}
        </button>
        <button type="button" onClick={() => edit.setEditing(null)}>
          {tr("취소")}
        </button>
      </div>
    </form>
  );
}

/** 지우기: 두 번 눌러야 지운다(브라우저 확인 창 대신). 변경자는 로그인 아이디, 로그인이 꺼져 있으면 저장된 이름을 쓰고 없으면 묻는다. */
function DeleteButton({ ex, row, edit }: { ex: ExceptionList; row: ExceptionRow; edit: EditCtx }) {
  const [armed, setArmed] = useState(false);
  const [by, setBy] = useState(ex.user ?? savedBy());
  const [error, setError] = useState<string | null>(null);
  if (!armed) {
    return (
      <button className="small danger" onClick={() => setArmed(true)}>
        {tr("삭제")}
      </button>
    );
  }
  const go = async () => {
    try {
      if (!ex.user) saveBy(by.trim());
      await changeException({ action: "delete", file: row.file, line: row.line, version: versionOf(ex, row.file), by });
      edit.changed();
    } catch (err) {
      const w = err as WriteError;
      setError(w.message);
      if (w.conflict) edit.reload();
    }
  };
  return (
    <span className="exc-confirm">
      {!ex.user && <input value={by} onChange={(e) => setBy(e.target.value)} placeholder={tr("변경자")} size={8} />}
      <button className="small danger" disabled={!by.trim()} onClick={go}>
        {tr("정말 삭제")}
      </button>
      <button className="small" onClick={() => setArmed(false)}>
        {tr("취소")}
      </button>
      {error && <span className="error small"> {error}</span>}
    </span>
  );
}

const STATE_BADGE = (r: ExceptionRow) =>
  r.state === "EXPIRED" ? (
    <span className="badge eol-VULNERABLE">{tr("만료")}</span>
  ) : r.expiresSoon ? (
    <span className="badge warn">{r.daysLeft}{tr("일 남음")}</span>
  ) : (
    <span className="badge ok">{tr("유효")}</span>
  );

/** 예외 목록 파일 전체(줄 순서 그대로)·고치기·최근 변경 이력. */
export function ExceptionFiles({ ex, edit }: { ex: ExceptionList; edit: EditCtx }) {
  const rows = ex.entries ?? [];
  const w = ex.writable;
  const cols = w ? 9 : 8;
  return (
    <>
      <Card
        title={tr("예외 목록 파일 {length}줄", { length: rows.length })}
        right={
          <span className="small">
            {w ? (
              <span className="badge warn" title={tr("serve --vuln-exceptions-writable — 이 화면에서 고치면 파일에 바로 쓴다")}>
                {tr("쓰기 켜짐")}
              </span>
            ) : (
              <span className="badge" title={ex.hint}>
                {tr("읽기 전용")}
              </span>
            )}{" "}
            <span className="muted">
              {tr("만료 판정")} {ex.today} · {ex.files?.map((f) => f.path).join(", ")}
            </span>
          </span>
        }
      >
        {!w && <div className="muted small">{ex.hint}</div>}
        {ex.files
          ?.filter((f) => f.error)
          .map((f) => (
            <div key={f.path} className="notice error">
              {tr("손으로 고친 파일에 오류가 있어 앞서 바르게 읽은 목록을 쓰는 중:")} {f.error}
            </div>
          ))}
        <table className="grid compact">
          <thead>
            <tr>
              <th>{tr("줄")}</th>
              <th>{tr("상태")}</th>
              <th>{tr("공지")}</th>
              <th>{tr("대상")}</th>
              <th>{tr("만료일")}</th>
              <th>{tr("승인자")}</th>
              <th>{tr("사유")}</th>
              <th>{tr("붙은 곳")}</th>
              {w && <th>{tr("고치기")}</th>}
            </tr>
          </thead>
          <tbody>
            {rows.map((r) => {
              const key = `row|${r.file}:${r.line}`;
              return (
                <Fragment key={key}>
                  <tr>
                    <td className="mono small" title={`${r.file}:${r.line}`}>
                      {r.line}
                    </td>
                    <td className="nowrap">{STATE_BADGE(r)}</td>
                    <td className="mono nowrap">{r.id}</td>
                    <td className="mono small">{r.target}</td>
                    <td className="mono nowrap">{r.expires}</td>
                    <td className="nowrap">{r.approver}</td>
                    <td className="small">{r.reason}</td>
                    <td className="nowrap">{r.hits ? tr("{hits}곳", { hits: r.hits }) : <span className="muted">{tr("없음")}</span>}</td>
                    {w && (
                      <td className="nowrap">
                        <button className="small" onClick={() => edit.setEditing({ key, action: "extend", row: r })}>
                          {tr("연장")}
                        </button>{" "}
                        <button className="small" onClick={() => edit.setEditing({ key, action: "edit", row: r })}>
                          {tr("수정")}
                        </button>{" "}
                        <DeleteButton ex={ex} row={r} edit={edit} />
                      </td>
                    )}
                  </tr>
                  {edit.editing?.key === key && (
                    <tr className="edit-row">
                      <td colSpan={cols}>
                        <ExceptionEditor ex={ex} editing={edit.editing} edit={edit} />
                      </td>
                    </tr>
                  )}
                </Fragment>
              );
            })}
            {rows.length === 0 && (
              <tr>
                <td colSpan={cols} className="muted center">
                  {tr("예외 줄이 없다")}{w ? tr(" — 위 표의 \"예외 추가\"로 넣는다") : ""}
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </Card>
      {(ex.history?.length ?? 0) > 0 && (
        <Card
          title={tr("변경 이력 {length}건", { length: ex.history!.length })}
          right={<span className="muted small">{ex.files?.map((f) => f.history).join(", ")}</span>}
        >
          <table className="grid compact">
            <thead>
              <tr>
                <th>{tr("시각")}</th>
                <th>{tr("변경자")}</th>
                <th>{tr("동작")}</th>
                <th>{tr("파일:줄")}</th>
                <th>{tr("이전 → 이후")}</th>
              </tr>
            </thead>
            <tbody>
              {ex.history!.map((h, i) => (
                <tr key={i}>
                  <td className="mono small nowrap">{h.at.replace("T", " ")}</td>
                  <td className="nowrap" title={tr("요청한 곳 {from}", { from: h.from })}>
                    {h.by}
                  </td>
                  <td className="nowrap">{ACTION_LABEL[h.action] ?? h.action}</td>
                  <td className="mono small" title={h.location}>
                    {h.location.split("/").pop()}
                  </td>
                  <td className="mono small">
                    {h.before && <div className="del">− {h.before.split("\t").join(" │ ")}</div>}
                    {h.after && <div className="ins">+ {h.after.split("\t").join(" │ ")}</div>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
      )}
    </>
  );
}
