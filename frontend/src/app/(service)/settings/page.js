"use client";

import { useCallback, useContext, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { AuthContext } from "@/app/context/AuthContext";
import { withdrawMember, getGoogleConnection, startGoogleConnection, disconnectGoogle, getConversationSettings, getMyDataExport, updateConversationSettings } from "@/app/apis/memberApi";
import { refreshOwnerTopics } from "@/app/apis/conversationApi";
import SecuritySettings from "./SecuritySettings";
import Button from "@/components/Button";
import Modal from "@/components/Modal";
import BasicSettings from "./BasicSettings";
import EvermeSettings, { personalities } from "./EvermeSettings";
import PrivacySettings from "./PrivacySettings";

export default function Page() {
  const router = useRouter();
  const { clearAuth, jwt } = useContext(AuthContext);
  const [modal, setModal] = useState(null);
  const [saved, setSaved] = useState(false);
  const [personality, setPersonality] = useState("warm");
  const [voice, setVoice] = useState("marin");
  const [settingsBusy, setSettingsBusy] = useState(true);
  const [settingsLoaded, setSettingsLoaded] = useState(false);
  const [settingsError, setSettingsError] = useState("");
  const [exportBusy, setExportBusy] = useState(false);
  const [exportError, setExportError] = useState("");
  const downloadData = async () => {
    if (exportBusy) return;
    setExportBusy(true);
    setExportError("");
    try {
      const { data } = await getMyDataExport();
      const url = URL.createObjectURL(data);
      const link = document.createElement("a");
      link.href = url;
      link.download = `everme-data-${new Date().toISOString().slice(0, 10)}.json`;
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch {
      setExportError("내 데이터를 내려받지 못했습니다. 다시 시도해 주세요.");
    } finally {
      setExportBusy(false);
    }
  };
  useEffect(() => {
    if (!jwt) return;
    let cancelled = false;
    getConversationSettings().then(({ data }) => {
      if (cancelled) return;
      setSettingsLoaded(true);
      setVoice(data.voice);
      const selected = personalities.find(item => item.prompt === data.personalityPrompt);
      setPersonality(selected?.id ?? "");
      if (!selected) setSettingsError("저장된 성격이 현재 선택지와 다릅니다. 새 성격을 선택해 주세요.");
    }).catch(() => { if (!cancelled) setSettingsError("설정을 불러오지 못했습니다. 새로고침 후 다시 시도해 주세요."); })
      .finally(() => { if (!cancelled) setSettingsBusy(false); });
    return () => { cancelled = true; };
  }, [jwt]);
  const saveSettings = async (type) => {
    if (settingsBusy) return;
    const selected = personalities.find(item => item.id === personality);
    if (type === "personality" && !selected) return;
    setSettingsBusy(true); setSettingsError(""); setSaved(false);
    try {
      await updateConversationSettings(type === "voice" ? { voice } : { personalityPrompt: selected.prompt });
      if (type === "personality") void refreshOwnerTopics(jwt).catch(() => {});
      setSaved(true);
    } catch {
      setSettingsError("설정을 저장하지 못했습니다. 다시 시도해 주세요.");
    } finally { setSettingsBusy(false); }
  };
  const [googleConnected, setGoogleConnected] = useState(false);
  const [connectionError, setConnectionError] = useState("");
  const [connectionBusy, setConnectionBusy] = useState(false);
  const [connectionPassword, setConnectionPassword] = useState("");
  useEffect(() => {
    if (!jwt) return;
    let cancelled = false;
    getGoogleConnection().then(({data}) => { if (!cancelled) setGoogleConnected(data.connected); })
      .catch(() => { if (!cancelled) setConnectionError("연결 상태를 불러오지 못했습니다."); });
    const result = new URLSearchParams(window.location.search).get("google");
    if (result === "conflict") Promise.resolve().then(() => { if (!cancelled) setConnectionError("이미 다른 계정에 연결된 Google 계정입니다."); });
    else if (result === "error") Promise.resolve().then(() => { if (!cancelled) setConnectionError("Google 계정을 연결하지 못했습니다. 다시 시도해 주세요."); });
    if (result) { Promise.resolve().then(() => { if (!cancelled) setModal("connections"); }); window.history.replaceState(null, "", window.location.pathname); }
    return () => { cancelled = true; };
  }, [jwt]);
  const handleConnection = async () => {
    setConnectionBusy(true); setConnectionError("");
    try {
      if (googleConnected) {
        await disconnectGoogle(connectionPassword);
        setGoogleConnected(false); setConnectionPassword("");
      } else {
        const { data } = await startGoogleConnection();
        window.location.assign(data.url);
      }
    } catch (error) {
      setConnectionError(error.response?.status === 403 ? "비밀번호가 올바르지 않습니다. Google로 가입했다면 먼저 비밀번호를 재설정해 주세요." : "요청을 처리하지 못했습니다. 다시 시도해 주세요.");
    } finally { setConnectionBusy(false); }
  };
  const [withdrawing, setWithdrawing] = useState(false);
  const [withdrawError, setWithdrawError] = useState("");
  const closeModal = useCallback(() => setModal(null), []);
  const handleWithdraw = async () => {
    if (withdrawing) return;
    setWithdrawing(true);
    setWithdrawError("");
    try {
      await withdrawMember();
      clearAuth();
      router.replace("/");
    } catch (error) {
      setWithdrawError(error.response?.status === 401 ? "로그인이 만료되었거나 이미 탈퇴한 계정입니다. 다시 로그인해 주세요." : "회원탈퇴를 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    } finally {
      setWithdrawing(false);
    }
  };
  return (
    <>
      <main className="p-[34px_40px_48px] max-w-400 m-[0_auto] [&_>_p.ui-muted]:mb-8 [@media(max-width:_1100px)]:p-[28px_24px] [@media(max-width:_760px)]:p-[24px_20px] [@media(max-width:_760px)]:[&_h1]:text-[23px]">
        <h1>나에게 맞는 계정 설정</h1>
        <p className="ui-muted text-muted">
          내 정보와 개인정보 활용, 음성 환경을 관리하세요.
        </p>
        <BasicSettings onOpenModal={(id) => { setWithdrawError(""); setModal(id); }} onSaved={() => setSaved(true)} onChange={() => setSaved(false)} />
        <EvermeSettings
          personality={personality}
          voice={voice}
          onPersonalityChange={setPersonality}
          onVoiceChange={setVoice}
          onSave={saveSettings}
          busy={settingsBusy || !settingsLoaded}
          settingsError={settingsError}
          onSettingsChange={() => setSaved(false)}
        />
        <PrivacySettings />
      </main>
      {saved && (
        <div
          className="fixed bottom-8 left-[calc(50%_+_118px)] [transform:translateX(-50%)] bg-green text-white rounded-[10px] p-[16px_24px] shadow-[0_8px_24px_#17212b25] z-50 [&_button]:ml-6 [@media(max-width:_760px)]:left-[50%] [@media(max-width:_760px)]:w-[max-content] [@media(max-width:_760px)]:max-w-[90%] [@media(max-width:_760px)]:text-[13px]"
          role="status"
        >
          ✓ 변경사항이 저장되었어요.{" "}
          <button
            type="button"
            onClick={() => setSaved(false)}
            aria-label="알림 닫기"
          >
            ×
          </button>
        </div>
      )}
      <SecuritySettings modal={modal} onClose={closeModal} />
      {modal === "connections" && (
        <Modal title="연결된 계정" onClose={closeModal}>
          <div className="my-6 flex items-center justify-between gap-4">
            <div><strong>Google</strong><small className="block text-muted">{googleConnected ? "연결됨" : "연결되지 않음"}</small></div>
            <Button variant="secondary" onClick={handleConnection} disabled={connectionBusy || (googleConnected && !connectionPassword)}>
              {connectionBusy ? "처리 중..." : googleConnected ? "연결 해제" : "연결"}
            </Button>
          </div>
          {googleConnected && <label className="block text-sm">연결 해제를 위해 EVERME 비밀번호를 입력해 주세요.
            <input className="mt-2 w-full rounded border border-line p-2" type="password" value={connectionPassword} onChange={(event) => setConnectionPassword(event.target.value)} autoComplete="current-password" />
            <small className="block text-muted">Google로 가입했다면 먼저 로그인 화면에서 비밀번호를 재설정해 주세요.</small>
          </label>}
          {connectionError && <p role="alert" className="mt-4 text-red-600">{connectionError}</p>}
        </Modal>
      )}
      {modal === "export" && (
        <Modal title="내 데이터 내려받기" onClose={closeModal}>
          <p className="text-muted">
            내 대화와 저장된 기억을 JSON 파일로 내려받습니다.
          </p>
          {exportError && <p role="alert" className="mt-4 text-red-600">{exportError}</p>}
          <div className="mt-6 flex justify-end">
            <Button onClick={downloadData} disabled={exportBusy}>
              {exportBusy ? "파일 준비 중…" : "내 데이터 내려받기"}
            </Button>
          </div>
        </Modal>
      )}
      {modal === "delete" && (
        <Modal title="EVERME를 떠나시겠어요?" onClose={withdrawing ? () => {} : closeModal}>
          <p className="text-muted">
            탈퇴하면 계정이 비활성화되고 로그아웃됩니다.
          </p>
          {withdrawError && <p role="alert" className="mt-4 text-red-600">{withdrawError}</p>}
          <div className="mt-9 flex gap-3 [&_.ui-button]:flex-1">
            <Button variant="secondary" onClick={closeModal} disabled={withdrawing}>
              취소
            </Button>
            <Button variant="danger" onClick={handleWithdraw} disabled={withdrawing}>
              {withdrawing ? "처리 중..." : "탈퇴 요청"}
            </Button>
          </div>
        </Modal>
      )}
    </>
  );
}
