"use client";

import { useContext, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import Link from "next/link";
import Button from "@/components/Button";
import Field from "@/components/Field";
import { countries } from "@/constants/countries";
import { formatPhoneInput } from "@/utils/phone";
import { memberSignUp, requestEmailVerification, confirmEmailVerification } from "../../../../apis/memberApi";
import { AuthContext } from "@/app/context/AuthContext";


const SignupPage = () => {
  const { login } = useContext(AuthContext);
  const [step, setStep] = useState("account");
  const [errors, setErrors] = useState({});
  const [submitted, setSubmitted] = useState(false);
  const [consentErrors, setConsentErrors] = useState([]);
  const [signupError, setSignupError] = useState("");
  const [isSigningUp, setIsSigningUp] = useState(false);
  const [verificationCode, setVerificationCode] = useState("");
  const [verificationToken, setVerificationToken] = useState("");
  const [verificationSent, setVerificationSent] = useState(false);
  const [verificationBusy, setVerificationBusy] = useState(false);
  const [verificationMessage, setVerificationMessage] = useState("");
  const verificationVersion = useRef(0);
  const [signupForm, setSignupForm] = useState({
    name: "", email: "", birthDate: "", nationality: "", phone: "",
    gender: "", password: "", confirmation: "",
  });
  const [consents, setConsents] = useState([true, true, true, true]);
  const router = useRouter();
  const headingRef = useRef(null);
  const accountRef = useRef(null);
  const previousPhoneRef = useRef("");
  const goToStep = (step) => {
    setStep(step);
    headingRef.current?.focus();
  };
  const returnToAccount = () => {
    goToStep("account");
  };
  const handleAccountChange = (event) => {
    const { name, value } = event.currentTarget;
    if (name === "email") {
      setSignupError("");
      setVerificationCode("");
      setVerificationToken("");
      setVerificationSent(false);
      setVerificationMessage("");
      verificationVersion.current++;
    }
    setSignupForm((current) => ({ ...current, [name]: value }));
  };
  const sendVerification = async () => {
    const emailInput = accountRef.current.querySelector('[name="email"]');
    if (!emailInput.value.trim() || !emailInput.validity.valid) {
      setVerificationMessage("올바른 이메일 주소를 입력해 주세요.");
      emailInput.focus();
      return;
    }
    const version = ++verificationVersion.current;
    setVerificationBusy(true);
    setVerificationToken("");
    setVerificationSent(false);
    setVerificationCode("");
    setVerificationMessage("");
    try {
      await requestEmailVerification(signupForm.email.trim());
      if (version === verificationVersion.current) {
        setVerificationSent(true);
        setVerificationMessage("인증번호를 발송했습니다. 5분 안에 입력해 주세요.");
      }
    } catch (error) {
      if (version === verificationVersion.current) setVerificationMessage(
        error.response?.status === 429 ? "잠시 후 다시 요청해 주세요."
          : error.response?.status === 503 ? "이메일 발송 서비스를 사용할 수 없습니다. 서버의 메일 설정을 확인해 주세요."
          : "인증번호를 보내지 못했습니다. 서버 연결을 확인하고 다시 시도해 주세요."
      );
    } finally {
      setVerificationBusy(false);
    }
  };
  const confirmVerification = async () => {
    if (!/^\d{6}$/.test(verificationCode)) {
      setVerificationMessage("인증번호 6자리를 입력해 주세요.");
      return;
    }
    const version = verificationVersion.current;
    setVerificationBusy(true);
    try {
      const response = await confirmEmailVerification(signupForm.email.trim(), verificationCode);
      if (version === verificationVersion.current) {
        setVerificationToken(response.data.verificationToken);
        setVerificationMessage("이메일 인증이 완료되었습니다. 10분 안에 가입해 주세요.");
      }
    } catch {
      if (version === verificationVersion.current) setVerificationMessage("인증번호가 올바르지 않거나 만료되었습니다.");
    } finally {
      setVerificationBusy(false);
    }
  };
  const validateAccount = (container) => {
    const fields = Object.fromEntries(
      [...container.querySelectorAll("[name]")].map((field) => [field.name, field])
    );
    const result = {};
    if (!fields.name.value.trim()) result.name = "이름을 입력해 주세요.";
    else if (fields.name.value.length > 100) result.name = "이름은 100자 이하로 입력해 주세요.";
    if (!fields.email.value.trim()) result.email = "이메일을 입력해 주세요.";
    else if (fields.email.validity.typeMismatch) result.email = "올바른 이메일 주소를 입력해 주세요.";
    else if (fields.email.value.trim().length > 254) result.email = "이메일은 254자 이하로 입력해 주세요.";
    if (!fields.birthDate.value) result.birthDate = "생년월일을 입력해 주세요.";
    else if (fields.birthDate.value > new Date().toLocaleDateString("en-CA") || fields.birthDate.validity.badInput) result.birthDate = "올바른 생년월일을 입력해 주세요.";
    if (!fields.nationality.value) result.nationality = "국적을 선택해 주세요.";
    const phone = fields.phone.value;
    const phoneDigits = phone.replace(/\D/g, "");
    if (!phone) result.phone = "전화번호를 입력해 주세요.";
    else if (phone.startsWith("+") ? !/^\+[1-9][0-9]{6,14}$/.test(phone) : !/^0(?:2[0-9]{7,8}|[1-9][0-9]{8,9})$/.test(phoneDigits)) result.phone = "올바른 국내 전화번호 또는 +로 시작하는 국제 전화번호를 입력해 주세요.";
    if (!fields.gender.value) result.gender = "성별을 선택해 주세요.";
    if (!fields.password.value) result.password = "비밀번호를 입력해 주세요.";
    else if (fields.password.value.length < 8 || fields.password.value.length > 72 || !/[a-zA-Z]/.test(fields.password.value) || !/[0-9]/.test(fields.password.value)) result.password = "비밀번호는 영문자와 숫자를 포함해 8~72자로 입력해 주세요.";
    if (!fields.confirmation.value) result.confirmation = "비밀번호를 다시 입력해 주세요.";
    else if (fields.password.value !== fields.confirmation.value) result.confirmation = "비밀번호가 일치하지 않습니다.";
    return result;
  };
  const confirmAccount = () => {
    const container = accountRef.current;
    const nextErrors = validateAccount(container);
    setSubmitted(true);
    setErrors(nextErrors);
    const firstError = Object.keys(nextErrors)[0];
    if (firstError) {
      container.querySelector(`[name="${firstError}"]`)?.focus();
      return;
    }
    if (!verificationToken) {
      setVerificationMessage("이메일 인증을 완료해 주세요.");
      container.querySelector('[name="email"]')?.focus();
      return;
    }
    goToStep("consent");
  };
  // 가입완료 
  const confirmConsent = async () => {
    if (isSigningUp) return;
    const missingConsent = consents.flatMap((checked, index) => checked ? [] : [`consent-${index}`]);
    setConsentErrors(missingConsent);

    if (missingConsent.length) return;

    setSignupError("");
    setIsSigningUp(true);
    try {
      const { confirmation, ...member } = signupForm;
      const resp = await memberSignUp({ ...member, email: member.email.trim(), verificationToken });
      const token = resp.data.token;

      login(token);
      router.push("/owner/chat");
    } catch (error) {
      if (error.response?.status === 400 && error.response?.data?.code === "INVALID_REQUEST") {
        setSignupError("회원 정보를 확인해 주세요. 이전 단계에서 입력 내용을 수정할 수 있습니다.");
        return;
      }
      if (error.response?.status === 400) {
        setVerificationToken("");
        setVerificationSent(false);
        setVerificationMessage("이메일 인증이 만료되었거나 유효하지 않습니다. 다시 인증해 주세요.");
        goToStep("account");
        return;
      }
      setSignupError(error.response?.status === 409
        ? "이미 가입된 이메일입니다. 로그인하거나 이전 단계에서 이메일을 변경해 주세요."
        : "회원가입에 실패했습니다. 잠시 후 다시 시도해 주세요.");
    } finally {
      setIsSigningUp(false);
    }


  };
  return (
    <>
      <h2 ref={headingRef} tabIndex={-1} className="signup-page">
        {step === "account" ? "회원가입" : "개인정보 및 AI 활용 동의"}
      </h2>
      <p className="ui-muted text-muted">
        안전한 시작을 위해 필요한 정보를 확인해 주세요.
      </p>
      <div
        ref={accountRef}
        hidden={step !== "account"}
        onChange={(event) => {
          if (submitted) setErrors(validateAccount(event.currentTarget));
        }}
        className="mt-5 gap-x-5 gap-y-3 [&:not([hidden])]:grid [&:not([hidden])]:grid-cols-2 [&_.ui-field]:m-0 [&_.ui-field]:gap-1.5 [&_.ui-field_input]:h-11 [&_.ui-field_select]:h-11 [&_>_.ui-button]:col-span-2 [&_>_a]:col-span-2 [@media(max-width:_480px)]:[&:not([hidden])]:grid-cols-1 [@media(max-width:_480px)]:[&_>_.ui-button]:col-span-1 [@media(max-width:_480px)]:[&_>_a]:col-span-1"
      >
        <Field
          label="이름"
          name="name"
          value={signupForm.name}
          onChange={handleAccountChange}
          error={errors.name}
          autoComplete="name"
          placeholder="이름을 입력해 주세요"
          required
        />
        <Field
          label="이메일"
          placeholder="이메일 주소를 입력해 주세요"
          type="email"
          name="email"
          value={signupForm.email}
          onChange={handleAccountChange}
          error={errors.email}
          autoComplete="email"
          required
        />
        <div className="col-span-2 flex flex-col gap-2 [@media(max-width:_480px)]:col-span-1">
          <div className="flex flex-wrap items-end gap-2">
            <div className="min-w-0 flex-1">
              <Field
                label="이메일 인증번호"
                name="emailVerificationCode"
                value={verificationCode}
                onChange={(event) => setVerificationCode(event.currentTarget.value.replace(/\D/g, "").slice(0, 6))}
                inputMode="numeric"
                autoComplete="one-time-code"
                placeholder="인증번호 6자리"
                disabled={!verificationSent || Boolean(verificationToken) || verificationBusy}
              />
            </div>
            <Button variant="secondary" onClick={sendVerification} disabled={verificationBusy} className="disabled:cursor-not-allowed disabled:opacity-50">{verificationSent ? "인증번호 재발송" : "인증번호 받기"}</Button>
            <Button variant="secondary" onClick={confirmVerification} disabled={!verificationSent || Boolean(verificationToken) || verificationBusy} className="disabled:cursor-not-allowed disabled:opacity-50">인증 확인</Button>
          </div>
          {verificationMessage && <p role="status" className="text-sm text-muted">{verificationMessage}</p>}
        </div>
        <Field
          label="생년월일"
          type="date"
          name="birthDate"
          value={signupForm.birthDate}
          onChange={handleAccountChange}
          error={errors.birthDate}
          autoComplete="bday"
          required
        />
        <label className="ui-field flex flex-col gap-3 text-[14px]">
          <span>국적</span>
          <select
            name="nationality"
            autoComplete="country-name"
            value={signupForm.nationality}
            onChange={handleAccountChange}
            required
            aria-invalid={errors.nationality ? true : undefined}
            aria-describedby={errors.nationality ? "nationality-error" : undefined}
            className="h-12.5 w-full rounded-lg border border-line bg-white px-4 text-ink"
          >
            <option value="" disabled>선택해 주세요</option>
            {countries.map((country) => (
              <option key={country} value={country}>{country}</option>
            ))}
          </select>
          {errors.nationality && <span id="nationality-error" role="alert" className="text-sm text-red-600">{errors.nationality}</span>}
        </label>
        <Field
          label="전화번호"
          type="tel"
          name="phone"
          value={signupForm.phone}
          error={errors.phone}
          autoComplete="tel"
          inputMode="tel"
          placeholder="예: 010-1234-5678"
          required
          onChange={(event) => {
            const formatted = formatPhoneInput(event, previousPhoneRef.current);
            setSignupForm((current) => ({ ...current, phone: formatted }));
            previousPhoneRef.current = formatted;
          }}
        />
        <label className="ui-field flex flex-col gap-3 text-[14px]">
          <span>성별</span>
          <select
            name="gender"
            value={signupForm.gender}
            onChange={handleAccountChange}
            required
            aria-invalid={errors.gender ? true : undefined}
            aria-describedby={errors.gender ? "gender-error" : undefined}
            className="h-12.5 w-full rounded-lg border border-line bg-white px-4 text-ink"
          >
            <option value="" disabled>선택해 주세요</option>
            <option value="male">남성</option>
            <option value="female">여성</option>
          </select>
          {errors.gender && <span id="gender-error" role="alert" className="text-sm text-red-600">{errors.gender}</span>}
        </label>
        <Field
          label="비밀번호"
          name="password"
          value={signupForm.password}
          onChange={handleAccountChange}
          error={errors.password}
          autoComplete="new-password"
          required
          placeholder="안전한 비밀번호를 입력해 주세요"
          type="password"
        />
        <Field
          label="비밀번호 확인"
          name="confirmation"
          value={signupForm.confirmation}
          onChange={handleAccountChange}
          error={errors.confirmation}
          autoComplete="new-password"
          required
          placeholder="비밀번호를 다시 입력해 주세요"
          type="password"
        />
        <Button onClick={confirmAccount}>다음 · 동의 확인</Button>
        <Link
          className="block text-center text-green text-[14px] mt-1"
          href="/"
        >
          이미 계정이 있어요 · 로그인
        </Link>
      </div>
      <div
        hidden={step !== "consent"}
        className="mt-11 [&_>_.ui-button]:flex [&_>_.ui-button]:w-full [&_>_.ui-button]:m-[10px_0] [&_.ui-field]:m-[0_0_26px]"
      >
        {[
          "서비스 이용약관",
          "개인정보 수집 및 이용",
          "대화 기록 및 AI 분석 활용",
          "AI 클론 활용 및 권한 기반 제공",
        ].map((t, i) => (
          <label
            className="flex items-start gap-3.5 m-[22px_0] p-[8px_0] [&_small]:block [&_small]:text-muted [&_small]:mt-2"
            key={t}
          >
            <input type="checkbox" name={`consent-${i}`} required checked={consents[i]} aria-invalid={consentErrors.includes(`consent-${i}`) ? true : undefined} aria-describedby={consentErrors.includes(`consent-${i}`) ? `consent-${i}-error` : undefined} onChange={(event) => { const checked = event.currentTarget.checked; setConsents((current) => current.map((value, index) => index === i ? checked : value)); if (checked) setConsentErrors((current) => current.filter(name => name !== `consent-${i}`)); }} />
            <span>
              <strong>{t}</strong>
              <small>
                필수 ·{" "}
                {
                  [
                    "서비스 이용 조건을 확인해 주세요.",
                    "계정과 대화 기록을 안전하게 관리해요.",
                    "대화에서 나의 기억과 선호를 기록해요.",
                    "허용한 정보이용자가 클론과 대화할 수 있어요.",
                  ][i]
                }
              </small>
              {consentErrors.includes(`consent-${i}`) && <small id={`consent-${i}-error`} role="alert" className="!text-red-600">필수 항목에 동의해 주세요.</small>}
            </span>
          </label>
        ))}
        {signupError && <p role="alert" className="text-sm text-red-600">{signupError}</p>}
        <Button onClick={confirmConsent} disabled={isSigningUp}>
          {isSigningUp ? "가입 처리 중…" : "동의하고 시작하기"}
        </Button>
        <Button variant="secondary" onClick={returnToAccount} disabled={isSigningUp}>
          이전 · 가입 정보 수정
        </Button>
        <p className="ui-muted text-muted">
          동의 상태는 계정 설정에서 언제든 확인할 수 있어요.
        </p>
      </div>
    </>
  );
};

export default SignupPage;
