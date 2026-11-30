"use client";

import { useRef, useState } from "react";
import { requestPasswordReset } from "../../../../apis/memberApi";
import Button from "@/components/Button";
import Field from "@/components/Field";
import Notice from "@/components/Notice";
export default function ResetPasswordPage() {
  const [sent, setSent] = useState(false);
  const [email, setEmail] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const headingRef = useRef(null);
  return (
    <>
      <h2 ref={headingRef} tabIndex={-1}>
        비밀번호 재설정
      </h2>
      <p className="ui-muted text-muted">
        안전한 시작을 위해 필요한 정보를 확인해 주세요.
      </p>
      <form
        hidden={sent}
        onSubmit={async (event) => {
          event.preventDefault();
          setBusy(true); setError("");
          try { await requestPasswordReset(email.trim()); setSent(true); headingRef.current?.focus(); }
          catch { setError("요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요."); }
          finally { setBusy(false); }
        }}
        className="mt-11 [&_>_.ui-button]:flex [&_>_.ui-button]:w-full [&_>_.ui-button]:m-[10px_0] [&_.ui-field]:m-[0_0_26px]"
      >
        <Field
          label="가입한 이메일"
          placeholder="이메일 주소를 입력해 주세요"
          type="email"
          name="email"
          value={email}
          onChange={(event) => setEmail(event.target.value)}
          autoComplete="email"
          required
        />
        <Notice title="이메일로 본인 확인">
          가입한 이메일로 재설정 링크를 보내드려요.
        </Notice>
        {error && <p role="alert">{error}</p>}
        <Button type="submit" disabled={busy}>{busy ? "요청 중..." : "재설정 링크 보내기"}</Button>
        <Button variant="secondary" href="/">
          로그인으로 돌아가기
        </Button>
      </form>
      {sent && (
        <div
          role="status"
          className="mt-11 [&_>_.ui-button]:flex [&_>_.ui-button]:w-full [&_>_.ui-button]:m-[10px_0] [&_.ui-field]:m-[0_0_26px]"
        >
          <Notice title="이메일을 확인해 주세요">
            가입된 이메일이라면 재설정 링크를 보내드렸어요. 스팸함도 확인해 주세요. 링크는 15분 동안 유효합니다.
          </Notice>
          <Button href="/">로그인으로 돌아가기</Button>
        </div>
      )}
    </>
  );
}
