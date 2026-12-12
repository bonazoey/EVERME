"use client";

import { createContext, useEffect, useEffectEvent, useState } from "react";
import api from "@/app/apis/axios";
import { getMyMember, revokeCurrentLoginSession } from "@/app/apis/memberApi";

export const AuthContext = createContext(null);

export default function AuthContextProvider({ children }) {
  const [jwt, setJwt] = useState("");
  // 로그인 주체 변경과 단순 액세스 토큰 갱신을 구분한다.
  const [authRevision, setAuthRevision] = useState(0);
  const [user, setUser] = useState(null);
  const [profileStatus, setProfileStatus] = useState("idle");
  const [profileImageVersion, setProfileImageVersion] = useState(0);
  const [isInitialized, setIsInitialized] = useState(false);

  useEffect(() => {
    const updateToken = (event) => setJwt(event.detail);
    window.addEventListener("everme:token", updateToken);
    return () => window.removeEventListener("everme:token", updateToken);
  }, []);

  // 토큰 재발급이 401로 실패하면(다른 기기에서 이 세션을 로그아웃시킨 경우 등) 새로고침 없이 로그인 정보를 지운다.
  const handleSessionEnded = useEffectEvent(() => clearAuth());
  useEffect(() => {
    const ended = () => handleSessionEnded();
    window.addEventListener("everme:logout", ended);
    return () => window.removeEventListener("everme:logout", ended);
  }, []);

  useEffect(() => {
    // 이전 버전이 계정별로 저장한 추천 질문 캐시만 정리한다.
    try {
      for (let index = localStorage.length - 1; index >= 0; index--) {
        const key = localStorage.key(index);
        if (key?.startsWith("everme.ownerTopics:")) localStorage.removeItem(key);
      }
    } catch { /* Browser storage may be unavailable. */ }
    const savedJwt = localStorage.getItem("jwt");
    if (savedJwt) {
      api.defaults.headers.common.Authorization = `Bearer ${savedJwt}`;
      /* eslint-disable react-hooks/set-state-in-effect */
      setJwt(savedJwt);
    }
    setIsInitialized(true);
    /* eslint-enable react-hooks/set-state-in-effect */
  }, []);

  useEffect(() => {
    if (!jwt) return;
    let cancelled = false;
    getMyMember(jwt)
      .then((response) => {
        if (!cancelled) {
          setUser(response.data);
          setProfileStatus("ready");
        }
      })
      .catch((error) => {
        if (!cancelled) {
          setUser(null);
          setProfileStatus(error.response?.status === 401 ? "unauthorized" : "error");
        }
      });
    return () => { cancelled = true; };
  }, [jwt]);

  async function login(token) {
    setAuthRevision((revision) => revision + 1);
    setUser(null);
    setProfileStatus("idle");
    localStorage.setItem("jwt", token);
    api.defaults.headers.common.Authorization = `Bearer ${token}`;
    setJwt(token);
  }

  function logout() {
    if (jwt) void revokeCurrentLoginSession(jwt).catch(() => {});
    clearAuth();
  }

  // 서버에서 이미 로그아웃·탈퇴를 처리한 경우에는 브라우저 인증 정보만 정리한다.
  function clearAuth() {
    setAuthRevision((revision) => revision + 1);
    setUser(null);
    setProfileStatus("idle");
    localStorage.removeItem("jwt");
    delete api.defaults.headers.common.Authorization;
    setJwt("");
    setProfileImageVersion(0);
  }

  function refreshProfileImage() {
    setProfileImageVersion((current) => current + 1);
  }

  return (
    <AuthContext.Provider value={{ jwt, authRevision, user, setUser, profileStatus, profileImageVersion, refreshProfileImage, login, logout, clearAuth, isInitialized }}>
      {children}
    </AuthContext.Provider>
  );
}
