"use client";

import { useState } from "react";
import { requestAccountRecovery } from "../../../../apis/memberApi";
import Button from "@/components/Button";
import Field from "@/components/Field";
import Notice from "@/components/Notice";

const RecoverAccountPage = () => {
  const [email, setEmail] = useState("");
  const [sent, setSent] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  const send = async () => {
    if (busy) return;
    const trimmed = email.trim();
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmed)) {
      setError("올바른 이메일 주소를 입력해 주세요.");
      return;
    }
    setBusy(true);
    setError("");
    try {
      await requestAccountRecovery(trimmed);
      setSent(true);
    } catch (error) {
      setError(error.response?.data?.code === "ACCOUNT_NOT_WITHDRAWN" ? "탈퇴한 계정이 아닙니다." : "요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    } finally { setBusy(false); }
  };

  return <>
    <h2>계정 복구</h2>
    <p className="ui-muted text-muted">가입했던 이메일로 계정을 확인해 주세요.</p>
    <div className="mt-11 [&_>_.ui-button]:flex [&_>_.ui-button]:w-full [&_>_.ui-button]:m-[10px_0]">
      {sent ? <Notice title="이메일을 확인해 주세요">
        복구할 수 있는 계정이라면 복구 링크를 보내드렸어요. 스팸함도 확인해 주세요. 링크는 15분 동안 유효합니다.
      </Notice> : <>
        <Field label="가입한 이메일" type="email" name="email" value={email} onChange={(event) => { setEmail(event.target.value); setError(""); }} autoComplete="email" placeholder="이메일 주소를 입력해 주세요" />
        <Notice title="이메일로 본인 확인">가입한 이메일로 계정 복구 링크를 보내드려요.</Notice>
        {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
        <Button onClick={send} disabled={busy}>{busy ? "요청 중..." : "복구 링크 보내기"}</Button>
      </>}
      <Button variant="secondary" href="/">로그인으로 돌아가기</Button>
      {sent && <Button variant="secondary" onClick={() => setSent(false)}>다시 요청하기</Button>}
    </div>
  </>;
};

export default RecoverAccountPage;
