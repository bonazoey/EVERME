"use client";

import { useCallback, useContext, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { AuthContext } from "@/app/context/AuthContext";
import { withdrawMember, getGoogleConnection, startGoogleConnection, disconnectGoogle, getConversationSettings, updateConversationSettings } from "../../../../apis/memberApi";
import Badge from "@/components/Badge";
import Button from "@/components/Button";
import Modal from "@/components/Modal";
import BasicSettings from "./BasicSettings";
import EvermeSettings, { personalities } from "./EvermeSettings";
import PrivacySettings from "./PrivacySettings";

export default function Page() {
  const router = useRouter();
  const { logout, jwt } = useContext(AuthContext);
  const [modal, setModal] = useState(null);
  const [saved, setSaved] = useState(false);
  const [personality, setPersonality] = useState("warm");
  const [voice, setVoice] = useState("marin");
  const [settingsBusy, setSettingsBusy] = useState(true);
  const [settingsLoaded, setSettingsLoaded] = useState(false);
  const [settingsError, setSettingsError] = useState("");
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
      setSaved(true);
    } catch {
      setSettingsError("설정을 저장하지 못했습니다. 다시 시도해 주세요.");
    } finally { setSettingsBusy(false); }
  };
  const [otherDevice, setOtherDevice] = useState(true);
  const [twoFactor, setTwoFactor] = useState(false);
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
      logout();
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
      {modal === "devices" && (
        <Modal title="로그인 기기 관리" onClose={closeModal}>
          <p className="text-[13px] text-muted">
            예시 기기 목록입니다. 실제 로그인 세션과 연결되지 않습니다.
          </p>
          <div className="divide-y divide-line">
            <div className="flex flex-wrap items-center justify-between gap-3 py-4">
              <div>
                <strong>Windows · Chrome</strong>
                <small className="block text-muted">
                  현재 기기 · 대한민국 서울
                </small>
              </div>
              <Badge>현재 기기</Badge>
            </div>
            {otherDevice && (
              <div className="flex flex-wrap items-center justify-between gap-3 py-4">
                <div>
                  <strong>iPhone · Safari</strong>
                  <small className="block text-muted">
                    예시 기기 · 최근 접속
                  </small>
                </div>
                <Button
                  variant="secondary"
                  onClick={() => setOtherDevice(false)}
                >
                  로그아웃
                </Button>
              </div>
            )}
          </div>
        </Modal>
      )}
      {modal === "logout-all" && (
        <Modal title="전체 기기 로그아웃" onClose={closeModal}>
          <p className="text-muted">
            모든 로그인 세션 종료 화면의 예시입니다. 실제 계정의 로그인 상태는
            변경되지 않습니다.
          </p>
          <div className="mt-6 flex justify-end gap-3">
            <Button variant="secondary" onClick={closeModal}>
              취소
            </Button>
            <Button
              onClick={() => {
                setOtherDevice(false);
                setModal("logout-preview");
              }}
            >
              전체 기기 로그아웃
            </Button>
          </div>
        </Modal>
      )}
      {modal === "logout-preview" && (
        <Modal title="로그아웃 예시" onClose={closeModal}>
          <p>
            예시 기기 목록에서 다른 기기를 제거했습니다. 실제 세션 종료는 서버
            연동 후 적용됩니다.
          </p>
          <div className="flex justify-end">
            <Button onClick={closeModal}>확인</Button>
          </div>
        </Modal>
      )}
      {modal === "two-factor" && (
        <Modal title="2단계 인증" onClose={closeModal}>
          <p className="text-muted">
            비밀번호 확인 후 추가 인증을 진행하는 기능입니다. 현재는 설정 화면
            예시이며 실제 인증이 활성화되지는 않습니다.
          </p>
          <label className="my-6 flex items-center justify-between gap-4">
            <span>2단계 인증 사용 · 예시</span>
            <input
              type="checkbox"
              checked={twoFactor}
              onChange={(event) => setTwoFactor(event.target.checked)}
            />
          </label>
          <div className="flex justify-end">
            <Button onClick={closeModal}>확인</Button>
          </div>
        </Modal>
      )}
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
            대화와 기억을 JSON 파일로 내려받는 화면입니다. 현재는 실제 개인
            기록이 포함되지 않은 예시 파일만 제공합니다.
          </p>
          <div className="mt-6 flex justify-end">
            <Button
              onClick={() => {
                const file = new Blob(
                  [
                    JSON.stringify(
                      {
                        example: true,
                        conversations: [
                          {
                            title: "가족과 함께한 저녁",
                            messages: [
                              {
                                role: "user",
                                content: "가족과 함께 저녁을 먹었어.",
                              },
                            ],
                          },
                        ],
                        memories: [
                          { content: "가족과의 식사 시간을 소중히 여김" },
                        ],
                      },
                      null,
                      2,
                    ),
                  ],
                  { type: "application/json;charset=utf-8" },
                );
                const url = URL.createObjectURL(file);
                const link = document.createElement("a");
                link.href = url;
                link.download = "everme-data-example.json";
                document.body.appendChild(link);
                link.click();
                link.remove();
                window.setTimeout(() => URL.revokeObjectURL(url), 1000);
              }}
            >
              예시 데이터 내려받기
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
