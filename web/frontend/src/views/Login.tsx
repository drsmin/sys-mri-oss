// 웹 로그인(FR-76, D-090). 서버가 --users 로 띄웠을 때만 보인다. 비밀번호는 서버로 한 번 보내고 화면에 남기지 않는다.
import { tr } from "../i18n";
import { type FormEvent, useState } from "react";
import { login, type Me } from "../api";
import { LangTheme } from "../components/LangTheme";

export function Login({ me, onDone }: { me: Me; onDone: () => void }) {
  const [id, setId] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const passwordOk = me.methods?.includes("password") ?? false;

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await login(id.trim(), password);
      setPassword("");
      onDone();
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="login-wrap">
      <form className="login card" onSubmit={submit}>
        <div className="brand login-brand">
          SYS<span>·</span>MRI
        </div>
        <div className="row login-prefs">
          <LangTheme />
        </div>
        {passwordOk ? (
          <>
            <label>
              {tr("아이디")}
              <input value={id} onChange={(e) => setId(e.target.value)} autoComplete="username" autoFocus required />
            </label>
            <label>
              {tr("비밀번호")}
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                autoComplete="current-password"
                required
              />
            </label>
            {error && <div className="notice error small">{error}</div>}
            <button type="submit" className="primary" disabled={busy}>
              {busy ? tr("확인 중…") : tr("로그인")}
            </button>
            <div className="muted small">{me.idleMinutes}{tr("분 동안 쓰지 않으면 다시 로그인한다.")}</div>
          </>
        ) : (
          <div className="notice">
            {tr("이 서버는 사내 SSO 로만 들어온다. SSO 를 거친 주소로 다시 열거나 관리자에게 문의한다.")}
          </div>
        )}
      </form>
    </div>
  );
}
