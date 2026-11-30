"use client";

import { useContext, useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import Link from "next/link";
import { AuthContext } from "@/app/context/AuthContext";
import { countries } from "@/constants/countries";
import { formatPhoneInput } from "@/utils/phone";
import { googleSignupInfo, googleSignup } from "../../../../../../apis/memberApi";
import Button from "@/components/Button";
import Field from "@/components/Field";

const consentItems = [
  ["termsAgreed", "서비스 이용약관", "서비스 이용 조건을 확인해 주세요."],
  ["privacyAgreed", "개인정보 수집 및 이용", "계정과 대화 기록을 안전하게 관리해요."],
  ["analysisAgreed", "대화 기록 및 AI 분석 활용", "대화에서 나의 기억과 선호를 기록해요."],
  ["cloneAgreed", "AI 클론 활용 및 권한 기반 제공", "허용한 정보이용자가 클론과 대화할 수 있어요."],
];

export default function GoogleSignupPage() {
  const router = useRouter();
  const { login } = useContext(AuthContext);
  const [identity, setIdentity] = useState(null);
  const [form, setForm] = useState({ name: "", birthDate: "", nationality: "", phone: "", gender: "", termsAgreed: true, privacyAgreed: true, analysisAgreed: true, cloneAgreed: true });
  const [step, setStep] = useState("account");
  const [errors, setErrors] = useState({});
  const [submitted, setSubmitted] = useState(false);
  const [consentErrors, setConsentErrors] = useState([]);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const previousPhone = useRef("");
  const accountRef = useRef(null);
  const headingRef = useRef(null);

  useEffect(() => {
    let cancelled = false;
    googleSignupInfo().then(({ data }) => {
      if (!cancelled) { setIdentity(data); setForm(current => ({ ...current, name: data.name || "" })); }
    }).catch(() => { if (!cancelled) setError("Google 인증이 만료되었습니다. 다시 로그인해 주세요."); });
    return () => { cancelled = true; };
  }, []);

  const validate = (container) => {
    const fields = Object.fromEntries([...container.querySelectorAll("[name]")].map(field => [field.name, field]));
    const result = {};
    if (!fields.name.value.trim()) result.name = "이름을 입력해 주세요.";
    else if (fields.name.value.length > 100) result.name = "이름은 100자 이하로 입력해 주세요.";
    if (!fields.birthDate.value) result.birthDate = "생년월일을 입력해 주세요.";
    else if (fields.birthDate.value > new Date().toLocaleDateString("en-CA") || fields.birthDate.validity.badInput) result.birthDate = "올바른 생년월일을 입력해 주세요.";
    if (!fields.nationality.value) result.nationality = "국적을 선택해 주세요.";
    const phone = fields.phone.value;
    if (!phone) result.phone = "전화번호를 입력해 주세요.";
    else if (phone.startsWith("+") ? !/^\+[1-9][0-9]{6,14}$/.test(phone) : !/^0(?:2[0-9]{7,8}|[1-9][0-9]{8,9})$/.test(phone.replace(/\D/g, ""))) result.phone = "올바른 국내 전화번호 또는 +로 시작하는 국제 전화번호를 입력해 주세요.";
    if (!fields.gender.value) result.gender = "성별을 선택해 주세요.";
    return result;
  };
  const change = event => {
    const { name, value } = event.currentTarget;
    setForm(current => ({ ...current, [name]: value }));
    setError("");
  };
  const goToStep = next => { setStep(next); headingRef.current?.focus(); };
  const confirmAccount = () => {
    const nextErrors = validate(accountRef.current);
    setSubmitted(true); setErrors(nextErrors);
    const first = Object.keys(nextErrors)[0];
    if (first) { accountRef.current.querySelector(`[name="${first}"]`)?.focus(); return; }
    goToStep("consent");
  };
  const submit = async () => {
    if (!identity || busy) return;
    const missing = consentItems.filter(([name]) => !form[name]).map(([name]) => name);
    setConsentErrors(missing);
    if (missing.length) return;
    setBusy(true); setError("");
    try {
      const { data } = await googleSignup(form);
      login(data.token); router.replace("/owner/chat");
    } catch (err) {
      setError(err.response?.status === 409 ? "이미 가입된 계정입니다. 기존 방식으로 로그인해 주세요." : err.response?.status === 401 ? "Google 인증이 만료되었습니다. 다시 로그인해 주세요." : "가입을 완료하지 못했습니다. 입력 정보를 확인해 주세요.");
    } finally { setBusy(false); }
  };

  return <>
    <h2 ref={headingRef} tabIndex={-1} className="signup-page">{step === "account" ? "Google 계정으로 가입" : "개인정보 및 AI 활용 동의"}</h2>
    <p className="ui-muted text-muted">안전한 시작을 위해 필요한 정보를 확인해 주세요.</p>
    {!identity && error && <p role="alert" className="mt-5 text-sm text-red-600">{error}</p>}
    {!identity && <Link className="block text-center text-green text-[14px] mt-5" href="/">로그인으로 돌아가기</Link>}
    {identity && <>
      <div ref={accountRef} hidden={step !== "account"} onChange={event => { if (submitted) setErrors(validate(event.currentTarget)); }} className="mt-5 gap-x-5 gap-y-3 [&:not([hidden])]:grid [&:not([hidden])]:grid-cols-2 [&_.ui-field]:m-0 [&_.ui-field]:gap-1.5 [&_.ui-field_input]:h-11 [&_.ui-field_select]:h-11 [&_>_.ui-button]:col-span-2 [&_>_a]:col-span-2 [@media(max-width:_480px)]:[&:not([hidden])]:grid-cols-1 [@media(max-width:_480px)]:[&_>_.ui-button]:col-span-1 [@media(max-width:_480px)]:[&_>_a]:col-span-1">
        <Field label="이름" name="name" value={form.name} onChange={change} error={errors.name} autoComplete="name" placeholder="이름을 입력해 주세요" required />
        <Field label="이메일" type="email" value={identity.email} disabled />
        <Field label="생년월일" type="date" name="birthDate" value={form.birthDate} onChange={change} error={errors.birthDate} autoComplete="bday" required />
        <label className="ui-field flex flex-col gap-3 text-[14px]"><span>국적</span>
          <select name="nationality" autoComplete="country-name" value={form.nationality} onChange={change} required aria-invalid={errors.nationality ? true : undefined} aria-describedby={errors.nationality ? "nationality-error" : undefined} className="h-12.5 w-full rounded-lg border border-line bg-white px-4 text-ink"><option value="" disabled>선택해 주세요</option>{countries.map(country => <option key={country} value={country}>{country}</option>)}</select>
          {errors.nationality && <span id="nationality-error" role="alert" className="text-sm text-red-600">{errors.nationality}</span>}
        </label>
        <Field label="전화번호" type="tel" name="phone" value={form.phone} error={errors.phone} autoComplete="tel" inputMode="tel" placeholder="예: 010-1234-5678" required onChange={event => { const phone = formatPhoneInput(event, previousPhone.current); previousPhone.current = phone; setForm(current => ({ ...current, phone })); }} />
        <label className="ui-field flex flex-col gap-3 text-[14px]"><span>성별</span>
          <select name="gender" value={form.gender} onChange={change} required aria-invalid={errors.gender ? true : undefined} aria-describedby={errors.gender ? "gender-error" : undefined} className="h-12.5 w-full rounded-lg border border-line bg-white px-4 text-ink"><option value="" disabled>선택해 주세요</option><option value="male">남성</option><option value="female">여성</option></select>
          {errors.gender && <span id="gender-error" role="alert" className="text-sm text-red-600">{errors.gender}</span>}
        </label>
        <Button onClick={confirmAccount}>다음 · 동의 확인</Button>
        <Link className="block text-center text-green text-[14px] mt-1" href="/">이미 계정이 있어요 · 로그인</Link>
      </div>
      <div hidden={step !== "consent"} className="mt-11 [&_>_.ui-button]:flex [&_>_.ui-button]:w-full [&_>_.ui-button]:m-[10px_0] [&_.ui-field]:m-[0_0_26px]">
        {consentItems.map(([name, title, description]) => <label className="flex items-start gap-3.5 m-[22px_0] p-[8px_0] [&_small]:block [&_small]:text-muted [&_small]:mt-2" key={name}>
          <input type="checkbox" name={name} required checked={form[name]} aria-invalid={consentErrors.includes(name) ? true : undefined} aria-describedby={consentErrors.includes(name) ? `${name}-error` : undefined} onChange={event => { const checked = event.currentTarget.checked; setForm(current => ({ ...current, [name]: checked })); if (checked) setConsentErrors(current => current.filter(item => item !== name)); }} />
          <span><strong>{title}</strong><small>필수 · {description}</small>{consentErrors.includes(name) && <small id={`${name}-error`} role="alert" className="!text-red-600">필수 항목에 동의해 주세요.</small>}</span>
        </label>)}
        {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
        <Button onClick={submit} disabled={busy}>{busy ? "가입 처리 중…" : "동의하고 시작하기"}</Button>
        <Button variant="secondary" onClick={() => goToStep("account")} disabled={busy}>이전 · 가입 정보 수정</Button>
        <p className="ui-muted text-muted">동의 상태는 계정 설정에서 언제든 확인할 수 있어요.</p>
      </div>
    </>}
  </>;
}
