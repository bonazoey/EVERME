"use client";

import { useState, useSyncExternalStore } from "react";
import Button from "@/components/Button";
import Field from "@/components/Field";
import { resetPassword } from "../../../../../apis/memberApi";

const subscribe = () => () => {};
const getToken = () => window.location.hash.slice(1);
const getServerToken = () => "";

export default function NewPasswordPage() {
  const token = useSyncExternalStore(subscribe, getToken, getServerToken);
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  async function submit(event) {
    event.preventDefault();
    if (!/^(?=.*[a-zA-Z])(?=.*[0-9])[\s\S]{8,72}$/.test(password)) return setError("비밀번호는 영문자와 숫자를 포함해 8~72자로 입력해 주세요.");
    if (password !== confirmation) return setError("비밀번호가 일치하지 않습니다.");
    setError(""); setBusy(true);
    try { await resetPassword(token, password); setDone(true); setPassword(""); setConfirmation(""); window.history.replaceState(null, "", window.location.pathname); }
    catch (err) { setError(err.response?.status === 400 ? "링크가 만료되었거나 유효하지 않습니다. 다시 요청해 주세요." : "변경하지 못했습니다. 잠시 후 다시 시도해 주세요."); }
    finally { setBusy(false); }
  }
  return <>
    <h2>새 비밀번호 설정</h2>
    <p className="ui-muted text-muted">영문자와 숫자를 포함해 8~72자로 입력해 주세요.</p>
    {done ? <div className="mt-11"><p role="status">비밀번호가 변경되었습니다. 새 비밀번호로 로그인해 주세요.</p><Button href="/">로그인</Button></div> :
      <form onSubmit={submit} className="mt-11 [&_>_.ui-button]:flex [&_>_.ui-button]:w-full [&_>_.ui-button]:m-[10px_0] [&_.ui-field]:m-[0_0_26px]">
        <Field label="새 비밀번호" name="password" type="password" autoComplete="new-password" value={password} onChange={e => setPassword(e.target.value)} required />
        <Field label="새 비밀번호 확인" name="confirmation" type="password" autoComplete="new-password" value={confirmation} onChange={e => setConfirmation(e.target.value)} required />
        {(!token || error) && <p role="alert">{error || "이메일의 재설정 링크를 열어 주세요."}</p>}
        <Button type="submit" disabled={!token || busy}>{busy ? "변경 중..." : "비밀번호 변경"}</Button>
        <Button variant="secondary" href="/reset-password">재설정 링크 다시 받기</Button>
      </form>}
  </>;
}
