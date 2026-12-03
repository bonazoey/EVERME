"use client";

import { Suspense, useContext } from "react";
import { usePathname } from "next/navigation";
import Link from "next/link";
import { AuthContext } from "@/app/context/AuthContext";
import AppSidebar from "./AppSidebar";
import { ChatSessionsProvider } from "@/app/context/ChatSessions";
import { AnalysisRefreshProvider } from "@/app/context/AnalysisRefresh";
import { ServiceModeProvider, useServiceMode } from "@/app/context/ServiceMode";
export default function ServiceLayout({ children }) {
  return (
    <ServiceModeProvider>
      <AnalysisRefreshProvider>
        <ServiceContent>{children}</ServiceContent>
      </AnalysisRefreshProvider>
    </ServiceModeProvider>
  );
}

function ServiceContent({ children }) {
  const pathname = usePathname();
  const { jwt, isInitialized, profileStatus } = useContext(AuthContext);
  const { viewer } = useServiceMode();
  const section = pathname === "/settings" ? "settings" : pathname.split("/")[2];
  const active = section;
  const chat = section === "chat";
  const protectedPage = pathname === "/settings" || pathname.startsWith("/settings/") || pathname === "/owner" || pathname.startsWith("/owner/") || pathname === "/viewer" || pathname.startsWith("/viewer/");
  if (protectedPage) {
    if (!isInitialized || (jwt && profileStatus === "idle")) {
      return <main className="flex min-h-screen items-center justify-center">확인 중입니다...</main>;
    }
    if (!jwt || profileStatus === "unauthorized") {
      return <main className="flex min-h-screen flex-col items-center justify-center gap-4"><p>로그인해야 접속 가능합니다.</p><Link href="/" className="text-green underline">로그인하기</Link></main>;
    }
    if (profileStatus === "error") {
      return <main className="flex min-h-screen items-center justify-center">사용자 정보를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.</main>;
    }
  }
  return (
    <ChatSessionsProvider>
      <div className={`[--sidebar-width:300px] grid grid-cols-[var(--sidebar-width)_minmax(0,1fr)] items-start [@media(max-width:_1100px)]:[--sidebar-width:212px] has-[>aside[data-collapsed]]:[--sidebar-width:80px] [@media(max-width:_760px)]:grid-cols-[minmax(0,1fr)] ${chat ? "h-dvh grid-rows-[minmax(0,1fr)] overflow-hidden [@media(max-width:_760px)]:grid-rows-[auto_minmax(0,1fr)] [@media(max-width:_760px)]:[&>aside]:max-h-[38dvh]" : "min-h-screen"}`}>
        <Suspense fallback={<aside aria-hidden="true" className="h-dvh bg-green [@media(max-width:_760px)]:h-0" />}>
          <AppSidebar viewer={viewer} active={active} chat={chat} />
        </Suspense>
        <div className={`w-full min-w-0 max-w-full overflow-x-clip ${chat ? "min-h-0 self-stretch" : ""}`}>
          {children}
        </div>
      </div>
    </ChatSessionsProvider>
  );
}
