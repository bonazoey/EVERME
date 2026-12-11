"use client";

import { useCallback, useState, useSyncExternalStore } from "react";
import Icon from "@/components/Icon";

// 채팅 화면 오른쪽 위에 떠 있는 창의 공통 틀(사용자 대화 "자기 분석 현황", 정보이용자 대화 "응답 근거").
// 위치·테두리·그림자·머리 버튼·접힘 규칙은 여기서 정하고, 창마다 다른 너비·숨김 기준·내용은 쓰는 쪽에서 넘긴다.

// 채팅 영역 너비 기준. 대화 본문(최대 800px) 옆 여백에 펼친 창이 들어가면 wide, 아니면 narrow(기본 접힘).
export const FLOATING_PANEL_WIDE_MIN = 1488;

// 접힘 상태는 창마다 다른 키로 브라우저에 기억해 대화방을 옮겨도 유지한다.
function collapsedEvent(storageKey) {
  return `everme:floating-panel:${storageKey}`;
}
function readCollapsed(storageKey) {
  try { return window.localStorage.getItem(storageKey) === "1"; } catch { return false; }
}
function saveCollapsed(storageKey, collapsed) {
  try { window.localStorage.setItem(storageKey, collapsed ? "1" : "0"); } catch { /* 저장할 수 없으면 이번 화면에서만 바뀐다. */ }
  window.dispatchEvent(new Event(collapsedEvent(storageKey)));
}

// 창의 접힘 상태와 창이 떠 있는 채팅 영역(부모)의 너비를 돌려준다.
// 넓은 화면에서 접은 상태는 storageKey로 기억하고, 좁은 화면에서는 기본으로 접고 펼쳐도 기억하지 않아 넓은 화면의 선택을 바꾸지 않는다.
// ref는 창(aside)에 붙인다. 부모의 실제 너비를 따라가 사이드바 유무·창 크기 변경을 모두 반영한다.
export function useFloatingPanel(storageKey) {
  const subscribe = useCallback((onChange) => {
    const event = collapsedEvent(storageKey);
    window.addEventListener("storage", onChange);
    window.addEventListener(event, onChange);
    return () => {
      window.removeEventListener("storage", onChange);
      window.removeEventListener(event, onChange);
    };
  }, [storageKey]);
  const storedCollapsed = useSyncExternalStore(subscribe, () => readCollapsed(storageKey), () => false);
  const [areaWidth, setAreaWidth] = useState(null);
  const [narrowOpen, setNarrowOpen] = useState(false);
  const ref = useCallback((panel) => {
    const area = panel?.parentElement;
    if (!area) return;
    const observer = new ResizeObserver(([entry]) => setAreaWidth(entry.contentRect.width));
    observer.observe(area);
    return () => observer.disconnect();
  }, []);
  const narrow = areaWidth !== null && areaWidth < FLOATING_PANEL_WIDE_MIN;
  const collapsed = narrow ? !narrowOpen : storedCollapsed;
  function setCollapsed(next) {
    if (narrow) setNarrowOpen(!next);
    else saveCollapsed(storageKey, next);
  }
  return { ref, areaWidth, narrow, collapsed, setCollapsed };
}

// panel: useFloatingPanel 결과. title: 머리 제목(창 이름). summary: 접혔을 때 머리에 보일 요약(없으면 null).
// titleHidden: 제목을 화면에서 숨기고 화면 낭독기에만 읽힐지(좁은 화면에서 접혀 요약만 보일 때).
// widthClass: 펼친 너비. className: 창마다 다른 추가 클래스(작은 화면 처리 등). hidden: 창 전체를 숨길지.
export default function FloatingPanel({
  panel, title, bodyId, summary = null, titleHidden = false, widthClass,
  className = "", bodyClassName = "", hidden = false, busy, children,
}) {
  const { ref, collapsed, setCollapsed } = panel;
  return (
    <aside ref={ref} aria-label={title} aria-busy={busy} hidden={hidden}
      className={`absolute right-6 top-6 z-10 max-h-[calc(100%-48px)] ${collapsed ? "w-auto" : widthClass} flex-col overflow-hidden rounded-2xl border border-line bg-white shadow-[0_8px_28px_#17212b14] [&:not([hidden])]:flex ${className}`}>
      <button type="button" aria-expanded={!collapsed} aria-controls={bodyId} onClick={() => setCollapsed(!collapsed)}
        className="flex w-full shrink-0 cursor-pointer items-center justify-between gap-3 px-5 py-3 text-left hover:bg-green-light focus-visible:-outline-offset-2 focus-visible:outline-2 focus-visible:outline-green">
        <span className={titleHidden ? "sr-only" : "text-[15px] font-bold"}>{title}</span>
        <span className="flex items-center gap-2 text-sm text-green">
          {collapsed && summary}
          <span className={`inline-flex transition-transform ${collapsed ? "rotate-180" : ""}`}><Icon name="chevron-up" size={18} /></span>
          <span className="sr-only">{collapsed ? "펼치기" : "접기"}</span>
        </span>
      </button>
      <div id={bodyId} hidden={collapsed} className={bodyClassName}>
        {children}
      </div>
    </aside>
  );
}
