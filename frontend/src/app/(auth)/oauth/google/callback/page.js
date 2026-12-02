"use client";

import { useContext, useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { AuthContext } from "@/app/context/AuthContext";
import { googleOAuthResult } from "@/app/apis/memberApi";
import Button from "@/components/Button";

const GoogleCallbackPage = () => {
  const { login } = useContext(AuthContext);
  const router = useRouter();
  const started = useRef(false);
  const [error, setError] = useState("");
  useEffect(() => {
    if (started.current) return;
    started.current = true;
    googleOAuthResult().then(async ({ data }) => {
      if (data.status === "login" && data.token) { await login(data.token); router.replace("/owner/chat"); }
      else if (data.status === "twoFactor" && data.challenge) {
        sessionStorage.setItem("loginChallenge", data.challenge);
        router.replace("/");
      }
      else if (data.status === "signup") router.replace("/oauth/google/signup");
      else if (data.status === "withdrawn") setError("탈퇴된 계정입니다. 로그인 화면에서 계정을 복구해 주세요.");
      else if (data.status === "existing") setError("같은 이메일의 계정이 이미 있습니다. 기존 방식으로 로그인해 주세요.");
      else setError("Google 로그인을 완료하지 못했습니다. 다시 시도해 주세요.");
    }).catch(() => setError("Google 로그인을 완료하지 못했습니다. 다시 시도해 주세요."));
  }, [login, router]);
  return <><h2>Google 로그인</h2><div className="mt-11">
    {error ? <><p role="alert">{error}</p><Button href="/">로그인으로 돌아가기</Button></> : <p role="status">로그인 정보를 확인하고 있습니다.</p>}
  </div></>;
};

export default GoogleCallbackPage;
