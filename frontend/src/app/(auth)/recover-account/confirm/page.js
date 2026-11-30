"use client";

import { useState, useSyncExternalStore } from "react";
import { recoverAccount } from "../../../../../apis/memberApi";
import Button from "@/components/Button";
import Notice from "@/components/Notice";

const subscribe = () => () => {};
const getToken = () => window.location.hash.slice(1);
const getServerToken = () => "";

const ConfirmRecoveryPage = () => {
  const token = useSyncExternalStore(subscribe, getToken, getServerToken);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState("");
  const confirm = async () => {
    if (!token || busy) return;
    setBusy(true);
    setError("");
    try {
      await recoverAccount(token);
      window.history.replaceState(null, "", window.location.pathname);
      setDone(true);
    } catch (err) {
      setError(err.response?.status === 400 ? "복구 링크가 만료되었거나 이미 사용되었습니다. 다시 요청해 주세요." : "계정을 복구하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    } finally { setBusy(false); }
  };
  return <>
    <h2>계정 복구</h2>
    <div className="mt-11 [&_>_.ui-button]:flex [&_>_.ui-button]:w-full [&_>_.ui-button]:m-[10px_0]">
      {done ? <Notice title="계정이 복구되었습니다">기존 비밀번호로 로그인할 수 있습니다. 비밀번호를 잊었다면 로그인 화면에서 재설정해 주세요.</Notice> : <>
        <Notice title="계정을 다시 사용하시겠어요?">계정 복구를 누르면 탈퇴한 계정이 다시 활성화됩니다.</Notice>
        {(!token || error) && <p role="alert" className="text-sm text-red-600">{error || "이메일의 복구 링크를 열어 주세요."}</p>}
        <Button onClick={confirm} disabled={!token || busy}>{busy ? "복구 중..." : "계정 복구"}</Button>
        <Button variant="secondary" href="/recover-account">복구 링크 다시 받기</Button>
      </>}
      <Button variant="secondary" href="/">로그인으로 돌아가기</Button>
    </div>
  </>;
};

export default ConfirmRecoveryPage;
