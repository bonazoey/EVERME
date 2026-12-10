"use client";

import { useContext, useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import Link from "next/link";
import Button from "@/components/Button";
import Field from "@/components/Field";
import { AuthContext } from "@/app/context/AuthContext";
import { confirmMemberLogin, memberLogin, startGoogleLogin } from "@/app/apis/memberApi";
const LoginPage = () => {
  const { login } = useContext(AuthContext);

  const [loginForm, setLoginForm] = useState({ email: "", password: "" });
  const [errors, setErrors] = useState({});
  const [submitted, setSubmitted] = useState(false);
  const [loginError, setLoginError] = useState("");
  const [isLoggingIn, setIsLoggingIn] = useState(false);
  const [challenge, setChallenge] = useState("");
  const [code, setCode] = useState("");
  useEffect(() => {
    const saved = sessionStorage.getItem("loginChallenge");
    if (saved) Promise.resolve().then(() => setChallenge(saved));
  }, []);
  const fieldsRef = useRef(null);
  const router = useRouter();

  const validateLogin = (values) => {
    const result = {};
    if (!values.email.trim()) {
      result.email = "이메일을 입력해 주세요.";
    } else if (fieldsRef.current.querySelector('[name="email"]').validity.typeMismatch) {
      result.email = "올바른 이메일 주소를 입력해 주세요.";
    }
    if (!values.password) result.password = "비밀번호를 입력해 주세요.";
    return result;
  };

  const handleLoginChange = (event) => {
    const { name, value } = event.currentTarget;
    const nextForm = { ...loginForm, [name]: value };
    setLoginError("");
    setLoginForm(nextForm);
    if (submitted) setErrors(validateLogin(nextForm));
  };

  const handleLogin = async (event) => {
    event.preventDefault();
    if (isLoggingIn) return;
    const nextErrors = validateLogin(loginForm);
    setSubmitted(true);
    setErrors(nextErrors);
    const firstError = Object.keys(nextErrors)[0];
    if (firstError) {
      fieldsRef.current.querySelector(`[name="${firstError}"]`)?.focus();
      return;
    }
    setLoginError("");
    setIsLoggingIn(true);
    try {
      const email = loginForm.email.trim();
      const response = await memberLogin({ ...loginForm, email });
      if (response.data?.status === "twoFactor" && response.data.challenge) {
        sessionStorage.setItem("loginChallenge", response.data.challenge);
        setChallenge(response.data.challenge);
        setLoginForm((current) => ({ ...current, password: "" }));
        return;
      }
      const token = response.data?.token;
      if (typeof token !== "string" || !token) {
        setLoginError("로그인 응답을 확인할 수 없습니다. 다시 시도해 주세요.");
        return;
      }
      await login(token);
      router.push("/owner/chat");
    } catch (error) {
      if (error.response?.status === 403 && error.response?.data?.code === "ACCOUNT_WITHDRAWN") {
        setLoginError("탈퇴된 계정입니다.");
      } else setLoginError(error.response?.status === 401
        ? "이메일 또는 비밀번호가 올바르지 않습니다."
        : "로그인에 실패했습니다. 잠시 후 다시 시도해 주세요.");
    } finally {
      setIsLoggingIn(false);
    }
  };
  const confirmCode = async (event) => {
    event.preventDefault();
    if (isLoggingIn) return;
    setIsLoggingIn(true); setLoginError("");
    try {
      const { data } = await confirmMemberLogin(challenge, code);
      sessionStorage.removeItem("loginChallenge");
      await login(data.token);
      router.push("/owner/chat");
    } catch (error) {
      setLoginError(error.response?.status === 409
        ? "인증 메일을 발송 중입니다. 잠시 후 다시 시도해 주세요."
        : error.response?.status === 503
          ? "인증 메일을 보내지 못했습니다. 처음부터 다시 로그인해 주세요."
          : "인증번호가 올바르지 않거나 만료되었습니다. 다시 확인해 주세요.");
    } finally { setIsLoggingIn(false); }
  };
  return (
    <>
      <h2>LOGIN</h2>
      {/* <p className="ui-muted text-muted">나의 이야기를 이어가 볼까요?</p> */}
      {challenge && <form onSubmit={confirmCode} className="mt-11 space-y-5">
        <p>이메일로 받을 6자리 로그인 인증번호를 입력해 주세요. 메일 도착까지 잠시 걸릴 수 있어요.</p>
        <Field label="인증번호" name="code" value={code} onChange={(event) => setCode(event.target.value)}
          inputMode="numeric" autoComplete="one-time-code" maxLength={6} required />
        {loginError && <p role="alert" className="text-sm text-red-600">{loginError}</p>}
        <Button type="submit" disabled={isLoggingIn || !/^[0-9]{6}$/.test(code)}>인증하고 로그인</Button>
        <button type="button" className="text-sm text-green underline" onClick={() => {
          sessionStorage.removeItem("loginChallenge"); setChallenge(""); setCode(""); setLoginError("");
        }}>처음부터 다시 로그인</button>
      </form>}
      {!challenge && <form ref={fieldsRef} onSubmit={handleLogin} noValidate className="mt-11 [&_>_.ui-button]:flex [&_>_.ui-button]:w-full [&_>_.ui-button]:m-[10px_0] [&_.ui-field]:m-[0_0_26px]">
        <Field
          label="이메일"
          placeholder="이메일 주소를 입력해 주세요"
          type="email"
          name="email"
          value={loginForm.email}
          onChange={handleLoginChange}
          error={errors.email}
          autoComplete="email"
          required
        />
        <Field
          label="비밀번호"
          placeholder="비밀번호를 입력해 주세요"
          type="password"
          name="password"
          value={loginForm.password}
          onChange={handleLoginChange}
          error={errors.password}
          autoComplete="current-password"
          required
        />
        <div className="flex flex-wrap justify-end gap-x-5 gap-y-2 text-muted text-[14px] m-[0_0_24px]">
          <Link href="/reset-password">비밀번호를 잊으셨나요?</Link>
          <Link href="/recover-account">계정을 다시 사용하고 싶으신가요?</Link>
        </div>
        {loginError && <p role="alert" className="text-sm text-red-600">{loginError}</p>}
        <Button type="submit" disabled={isLoggingIn}>
          {isLoggingIn ? "로그인 중…" : "로그인"}
        </Button>
        <div
          className={
            'text-center text-muted text-[13px] flex items-center gap-3.5 m-[36px_0_24px] [&:before]:[content:""] [&:before]:h-[1px] [&:before]:bg-[var(--line)] [&:before]:flex-1 [&:after]:[content:""] [&:after]:h-[1px] [&:after]:bg-[var(--line)] [&:after]:flex-1'
          }
        >
          또는 소셜 계정으로 시작하기
        </div>
        <Button variant="secondary" onClick={startGoogleLogin}>
          Google로 계속하기
        </Button>
        <Link
          className="block text-center text-green text-[14px] mt-5.5"
          href="/signup"
        >
          처음이신가요? 회원가입
        </Link>
      </form>}
    </>
  );
};

export default LoginPage;
