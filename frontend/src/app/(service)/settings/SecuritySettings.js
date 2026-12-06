"use client";

import { useContext, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { AuthContext } from "@/app/context/AuthContext";
import { getLoginSessions, getTwoFactor, revokeAllLoginSessions, revokeLoginSession, updateTwoFactor } from "@/app/apis/memberApi";
import Badge from "@/components/Badge";
import Button from "@/components/Button";
import Modal from "@/components/Modal";

function deviceName(userAgent = "") {
  const browser = /Edg\//.test(userAgent) ? "Edge"
    : /Firefox\//.test(userAgent) ? "Firefox"
    : /(?:Chrome|CriOS)\//.test(userAgent) ? "Chrome"
    : /Safari\//.test(userAgent) ? "Safari" : "알 수 없는 브라우저";
  const system = /Windows/.test(userAgent) ? "Windows"
    : /(?:iPhone|iPad)/.test(userAgent) ? "iOS"
    : /Android/.test(userAgent) ? "Android"
    : /Mac OS X|Macintosh/.test(userAgent) ? "macOS"
    : /Linux/.test(userAgent) ? "Linux" : "알 수 없는 기기";
  return `${browser} · ${system}`;
}

function deviceLocation(ipAddress) {
  if (!ipAddress) return "IP 정보 없음";
  return ipAddress === "::1" || ipAddress === "0:0:0:0:0:0:0:1" || ipAddress === "127.0.0.1"
    ? "로컬 접속" : ipAddress;
}

export default function SecuritySettings({ modal, onClose }) {
  const { jwt, clearAuth, authRevision } = useContext(AuthContext);
  const authenticated = Boolean(jwt);
  const router = useRouter();
  const [sessions, setSessions] = useState([]);
  const [twoFactor, setTwoFactor] = useState(false);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  useEffect(() => {
    if (!authenticated || (modal !== "devices" && modal !== "two-factor")) return;
    let cancelled = false;
    Promise.resolve().then(() => { if (!cancelled) { setLoading(true); setError(""); } });
    const load = modal === "devices" ? getLoginSessions : getTwoFactor;
    load().then(({ data }) => {
      if (cancelled) return;
      if (modal === "devices") setSessions(data);
      else setTwoFactor(data.enabled);
    }).catch(() => { if (!cancelled) setError("설정을 불러오지 못했습니다. 다시 열어 주세요."); })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [authenticated, authRevision, modal]);

  const revoke = async (session) => {
    if (busy) return;
    setBusy(true); setError("");
    try {
      await revokeLoginSession(session.id);
      if (session.current) {
        clearAuth(); router.replace("/");
      } else setSessions((current) => current.filter((item) => item.id !== session.id));
    } catch { setError("기기 로그아웃에 실패했습니다. 다시 시도해 주세요."); }
    finally { setBusy(false); }
  };
  const revokeAll = async () => {
    if (busy) return;
    setBusy(true); setError("");
    try {
      await revokeAllLoginSessions();
      clearAuth(); router.replace("/");
    } catch { setError("전체 기기 로그아웃에 실패했습니다. 다시 시도해 주세요."); }
    finally { setBusy(false); }
  };
  const toggleTwoFactor = async (enabled) => {
    if (busy) return;
    setBusy(true); setError("");
    try {
      await updateTwoFactor(enabled);
      setTwoFactor(enabled);
    } catch { setError("2단계 인증 설정을 저장하지 못했습니다. 다시 시도해 주세요."); }
    finally { setBusy(false); }
  };

  if (modal === "devices") return <Modal title="로그인 기기 관리" onClose={onClose}>
    <p className="text-sm text-muted">현재 로그인된 기기를 확인하고 개별 로그아웃할 수 있어요.</p>
    {loading && <p role="status">기기를 불러오는 중…</p>}
    <div className="divide-y divide-line">
      {sessions.map((session) => <div key={session.id} className="flex items-center justify-between gap-4 py-4">
        <div className="min-w-0">
          <strong className="block truncate text-sm">{deviceName(session.userAgent)}</strong>
          <small className="block text-muted">{deviceLocation(session.ipAddress)} · {new Date(session.createdAt).toLocaleString("ko-KR")}</small>
          {session.current && <Badge>현재 기기</Badge>}
        </div>
        <Button variant="secondary" disabled={busy} onClick={() => revoke(session)}>로그아웃</Button>
      </div>)}
    </div>
    {!loading && sessions.length === 0 && !error && <p>로그인 중인 기기가 없습니다.</p>}
    {error && <p role="alert" className="text-red-600">{error}</p>}
  </Modal>;

  if (modal === "logout-all") return <Modal title="전체 기기 로그아웃" onClose={onClose}>
    <p>현재 기기를 포함한 모든 로그인 세션을 종료해요. 다시 로그인해야 합니다.</p>
    {error && <p role="alert" className="text-red-600">{error}</p>}
    <div className="mt-6 flex justify-end gap-3">
      <Button variant="secondary" onClick={onClose}>취소</Button>
      <Button disabled={busy} onClick={revokeAll}>{busy ? "처리 중…" : "전체 기기 로그아웃"}</Button>
    </div>
  </Modal>;

  if (modal === "two-factor") return <Modal title="2단계 인증" onClose={onClose}>
    <p className="text-sm text-muted">로그인할 때 계정 이메일로 보낸 6자리 인증번호를 추가로 확인해요.</p>
    <label className="my-6 flex items-center justify-between gap-4">
      <span>2단계 인증 사용</span>
      <input type="checkbox" checked={twoFactor} disabled={loading || busy} onChange={(event) => toggleTwoFactor(event.target.checked)} />
    </label>
    {error && <p role="alert" className="text-red-600">{error}</p>}
    <div className="flex justify-end"><Button onClick={onClose}>닫기</Button></div>
  </Modal>;
  return null;
}
