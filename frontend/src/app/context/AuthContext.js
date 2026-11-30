"use client";

import { createContext, useEffect, useState } from "react";
import api from "../../../apis/axios";

export const AuthContext = createContext(null);

export default function AuthContextProvider({ children }) {
  const [jwt, setJwt] = useState("");
  const [user, setUser] = useState(null);
  const [profileStatus, setProfileStatus] = useState("idle");
  const [isInitialized, setIsInitialized] = useState(false);

  useEffect(() => {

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
    api.get("/api/me", { headers: { Authorization: `Bearer ${jwt}` } })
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

  function login(token) {
    setUser(null);
    setProfileStatus("idle");
    localStorage.setItem("jwt", token);
    api.defaults.headers.common.Authorization = `Bearer ${token}`;
    setJwt(token);
  }

  function logout() {
    setUser(null);
    setProfileStatus("idle");
    localStorage.removeItem("jwt");
    delete api.defaults.headers.common.Authorization;
    setJwt("");
  }

  return (
    <AuthContext.Provider value={{ jwt, user, setUser, profileStatus, login, logout, isInitialized }}>
      {children}
    </AuthContext.Provider>
  );
}
