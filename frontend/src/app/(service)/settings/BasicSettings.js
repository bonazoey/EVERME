"use client";

import Link from "next/link";
import { useContext, useEffect, useRef, useState } from "react";
import Image from "next/image";
import { getMemberProfileImage, updateMemberProfile, uploadMemberProfileImage } from "@/app/apis/memberApi";
import { AuthContext } from "@/app/context/AuthContext";
import Card from "@/components/Card";
import Button from "@/components/Button";
import Field from "@/components/Field";
import Icon from "@/components/Icon";
import { countries } from "@/constants/countries";
import { formatPhone, formatPhoneInput } from "@/utils/phone";

const ProfileForm = ({ user, setUser, onSaved, onChange }) => {
  const [form, setForm] = useState(() => ({ name: user.name ?? "", birthDate: user.birthDate ?? "", nationality: countries.includes(user.nationality) ? user.nationality : "", phone: formatPhone(user.phone ?? ""), gender: ["male", "female"].includes(user.gender) ? user.gender : "" }));
  const previousPhoneRef = useRef(form.phone);
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [imageUrl, setImageUrl] = useState("");
  const { profileImageVersion, refreshProfileImage } = useContext(AuthContext);
  const [imageBusy, setImageBusy] = useState(false);
  useEffect(() => {
    if (!user.profileImageUrl) return;
    let cancelled = false;
    let objectUrl = "";
    getMemberProfileImage().then(({ data }) => {
      if (cancelled) return;
      objectUrl = URL.createObjectURL(data);
      setImageUrl(objectUrl);
    }).catch(() => {});
    return () => { cancelled = true; if (objectUrl) URL.revokeObjectURL(objectUrl); };
  }, [user.profileImageUrl, profileImageVersion]);
  const uploadImage = async (event) => {
    const file = event.target.files?.[0];
    event.target.value = "";
    if (!file) return;
    if (!["image/png", "image/jpeg"].includes(file.type) || file.size > 2 * 1024 * 1024) {
      setMessage("2MB 이하의 PNG 또는 JPEG 이미지를 선택해 주세요.");
      return;
    }
    setImageBusy(true); setMessage("");
    try {
      await uploadMemberProfileImage(file);
      setUser((current) => ({ ...current, profileImageUrl: "/api/member/profile-image" }));
      refreshProfileImage();
      onSaved();
    } catch {
      setMessage("프로필 이미지를 저장하지 못했습니다. 다시 시도해 주세요.");
    } finally { setImageBusy(false); }
  };
  const change = (event) => {
    setForm(current => ({ ...current, [event.target.name]: event.target.value }));
    setMessage("");
    onChange();
  };
  const changePhone = (event) => {
    const formatted = formatPhoneInput(event, previousPhoneRef.current);
    previousPhoneRef.current = formatted;
    setForm(current => ({ ...current, phone: formatted }));
    setMessage("");
    onChange();
  };
  const save = async () => {
    if (busy) return;
    const phone = form.phone.trim();
    const digits = phone.replace(/\D/g, "");
    if (!form.name.trim() || !form.nationality.trim() || !form.birthDate || !form.gender) return setMessage("모든 정보를 입력해 주세요.");
    if (form.birthDate > new Date().toLocaleDateString("en-CA")) return setMessage("올바른 생년월일을 입력해 주세요.");
    if (!(phone.startsWith("+") ? /^\+[1-9][0-9]{6,14}$/.test(phone) : /^0(?:2[0-9]{7,8}|[1-9][0-9]{8,9})$/.test(digits))) return setMessage("올바른 국내 전화번호 또는 국제 전화번호를 입력해 주세요.");
    setBusy(true); setMessage("");
    try {
      const response = await updateMemberProfile({ ...form, name: form.name.trim(), nationality: form.nationality.trim(), phone: phone.startsWith("+") ? phone : digits });
      setUser(response.data);
      onSaved();
    } catch (error) {
      setMessage(error.response?.status === 401 ? "로그인이 만료되었습니다. 다시 로그인해 주세요." : "저장하지 못했습니다. 입력한 정보를 확인하고 다시 시도해 주세요.");
    } finally { setBusy(false); }
  };
  return <div>
    <div className="mb-6 flex items-center gap-4">
      {imageUrl ? <Image src={imageUrl} alt="프로필 이미지" width={64} height={64} unoptimized className="size-16 rounded-full object-cover" />
        : <span aria-hidden="true" className="flex size-16 items-center justify-center rounded-full bg-green-light text-green">{user.name?.[0] ?? "?"}</span>}
      <label className="cursor-pointer text-sm font-medium text-green underline underline-offset-4">
        {imageBusy ? "업로드 중…" : "프로필 이미지 변경"}
        <input type="file" accept="image/png,image/jpeg" onChange={uploadImage} disabled={imageBusy} className="sr-only" />
      </label>
    </div>
    <Field label="이름" name="name" value={form.name} onChange={change} maxLength={100} required />
    <Field label="이메일" type="email" value={user.email ?? ""} disabled className="disabled:cursor-not-allowed disabled:bg-surface disabled:text-muted" />
    <div className="grid grid-cols-2 gap-x-6 [@media(max-width:_760px)]:grid-cols-1">
      <Field label="생년월일" type="date" name="birthDate" value={form.birthDate} onChange={change} autoComplete="bday" required />
      <label className="my-[22px] flex flex-col gap-3 text-[14px]"><span>국적</span>
        <select name="nationality" value={form.nationality} onChange={change} autoComplete="country-name" required className="h-12.5 w-full rounded-lg border border-line bg-white px-4 text-ink">
          <option value="" disabled>선택해 주세요</option>
          {countries.map((country) => <option key={country} value={country}>{country}</option>)}
        </select>
      </label>
      <Field label="전화번호" type="tel" name="phone" value={form.phone} onChange={changePhone} autoComplete="tel" inputMode="tel" placeholder="010-1234-5678" required />
      <label className="my-[22px] flex flex-col gap-3 text-[14px]"><span>성별</span>
        <select name="gender" value={form.gender} onChange={change} required className="h-12.5 w-full rounded-lg border border-line bg-white px-4 text-ink">
          <option value="" disabled>선택해 주세요</option><option value="male">남성</option><option value="female">여성</option>
        </select>
      </label>
    </div>
    {message && <p role="status">{message}</p>}
    <div className="flex justify-end"><Button onClick={save} disabled={busy}>{busy ? "저장 중..." : "변경사항 저장"}</Button></div>
  </div>;
};

const BasicSettings = ({ onOpenModal, onSaved, onChange }) => {
  const { user, setUser, profileStatus } = useContext(AuthContext);
  return (
    <section aria-labelledby="basic-settings" className="mt-10">
      <h2 id="basic-settings" className="mb-5 text-[22px] font-bold">
        기본 설정
      </h2>
      <div className="grid grid-cols-2 items-stretch gap-6 [&_>_.ui-card]:m-0 [&_>_.ui-card]:min-w-0 [@media(max-width:_1100px)]:grid-cols-1">
        <Card>
          <h3>내 정보</h3>
          {user ? <ProfileForm key={user.email} user={user} setUser={setUser} onSaved={onSaved} onChange={onChange} /> : <p role="status">{profileStatus === "error" ? "정보를 불러오지 못했습니다." : profileStatus === "unauthorized" ? "다시 로그인해 주세요." : "정보를 불러오는 중입니다."}</p>}
        </Card>
        <Card>
          <h3>비밀번호 및 계정</h3>
          <p>
            <Link
              className="ui-text-link flex items-center justify-between gap-3 text-green font-medium"
              href="/reset-password"
            >
              비밀번호 재설정
              <span className="inline-flex size-8 shrink-0 items-center justify-center rounded-full bg-green text-white">
                <Icon name="arrow-right" size={18} />
              </span>
            </Link>
          </p>
          <div className="my-6 divide-y divide-line">
            {[
              [
                "devices",
                "로그인 기기 관리",
                "접속 중인 기기를 확인하고 개별 로그아웃해요.",
              ],
              [
                "logout-all",
                "전체 기기 로그아웃",
                "현재 기기를 포함한 모든 로그인 세션을 종료해요.",
              ],
              [
                "two-factor",
                "2단계 인증",
                "로그인 시 추가 인증을 사용하는 설정이에요.",
              ],
              [
                "connections",
                "연결된 계정",
                "소셜 로그인 계정의 연결 상태를 관리해요.",
              ],
              [
                "export",
                "내 데이터 내려받기",
                "대화와 기억 기록을 파일로 보관해요.",
              ],
            ].map(([id, title, description]) => (
              <button
                key={id}
                type="button"
                onClick={() => onOpenModal(id)}
                className="flex w-full items-center justify-between gap-4 py-5 text-left hover:text-green"
              >
                <span className="min-w-0">
                  <strong className="block text-[14px]">{title}</strong>
                  <span className="mt-1 block text-[13px] text-muted">
                    {description}
                  </span>
                </span>
                <span aria-hidden="true" className="shrink-0">
                  →
                </span>
              </button>
            ))}
          </div>
          <button
            type="button"
            className="ui-muted text-muted"
            onClick={() => onOpenModal("delete")}
          >
            회원탈퇴
          </button>
        </Card>
      </div>
    </section>
  );
};

export default BasicSettings;
