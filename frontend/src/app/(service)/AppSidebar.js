"use client";

import { Fragment, useCallback, useContext, useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import Link from "next/link";
import Image from "next/image";
import DefaultProfileImage from "@/components/DefaultProfileImage";
import EvermeMascot from "@/components/EvermeMascot";
import Icon from "@/components/Icon";
import Modal from "@/components/Modal";
import Button from "@/components/Button";
import { getInitialConversations, useChatSessions } from "@/app/context/ChatSessions";
import { useOwnerPendingIds } from "@/app/context/ownerPendingAnswers";
import { AuthContext } from "@/app/context/AuthContext";
import { deleteOwnerConversation, renameOwnerConversation } from "@/app/apis/conversationApi";
import { deleteViewerConversation, renameViewerConversation } from "@/app/apis/viewerApi";
import { getMemberProfileImage } from "@/app/apis/memberApi";
const historyItemClasses =
  "h-[32px] flex items-center justify-between relative gap-1 rounded-none px-[5px] text-[14px] text-green-light [&.ui-appsidebar-selected]:bg-sidebar-selected [&.ui-appsidebar-selected]:font-bold [&_>_a]:overflow-hidden [&_>_a]:text-ellipsis [&_>_a]:whitespace-nowrap [&_.ui-history-menu-trigger]:opacity-0 [&:hover_.ui-history-menu-trigger]:opacity-100 [&:focus-within_.ui-history-menu-trigger]:opacity-100 [&_.ui-history-menu-trigger[aria-expanded=true]]:opacity-100 [@media(hover:_none)]:[&_.ui-history-menu-trigger]:opacity-100";

export default function AppSidebar({ viewer, active, chat }) {
  const { logout, user, jwt, profileImageVersion } = useContext(AuthContext);
  const [profileImage, setProfileImage] = useState(null);
  const profileImageUrl = profileImage?.email === user?.email && jwt && user?.profileImageUrl
    ? profileImage.url : "";
  useEffect(() => {
    if (!jwt || !user?.profileImageUrl) return;
    let cancelled = false;
    let objectUrl = "";
    getMemberProfileImage().then(({ data }) => {
      if (cancelled) return;
      objectUrl = URL.createObjectURL(data);
      setProfileImage({ email: user.email, url: objectUrl });
    }).catch(() => {});
    return () => { cancelled = true; if (objectUrl) URL.revokeObjectURL(objectUrl); };
  }, [jwt, user?.email, user?.profileImageUrl, profileImageVersion]);
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const selectedConversation = chat ? searchParams.get("conversation") : null;
  const [historyReferenceTime] = useState(() => Date.now());
  const [collapsed, setCollapsed] = useState(false);
  const toggleLabel = collapsed ? "사이드바 펼치기" : "사이드바 접기";
  const [historyOpen, setHistoryOpen] = useState(false);
  const {
    conversations,
    startConversation,
    renameConversation,
    deleteConversation,
  } = useChatSessions();
  // 사용자 대화에서 답변을 작성 중인 대화방(다른 방으로 이동해도 계속 생성 중인 방 포함).
  const pendingIds = useOwnerPendingIds();
  const mode = viewer ? "viewer" : "user";
  const [conversationAction, setConversationAction] = useState(null);
  const [conversationError, setConversationError] = useState("");
  // 목록에서 바로 고치는 대화 제목: { id, value, original }. 저장에 실패하면 titleError로 그 줄 아래에 알린다.
  const [editingTitle, setEditingTitle] = useState(null);
  const [titleError, setTitleError] = useState(null);
  // 편집이 끝났는지 즉시 확인하는 값. Enter·Escape로 끝낸 뒤 입력창이 사라지며 생기는 blur가 다시 저장하지 않게 한다.
  const editingTitleRef = useRef(null);
  const titleInputRef = useRef(null);
  const [savingConversation, setSavingConversation] = useState(false);
  const [historyMenu, setHistoryMenu] = useState(null);
  const historyMenuRef = useRef(null);
  const historyTriggerRef = useRef(null);
  function toggleHistoryMenu(event, conversation) {
    if (historyMenu?.conversation.id === conversation.id) {
      setHistoryMenu(null);
      return;
    }
    const trigger = event.currentTarget;
    const bounds = trigger.getBoundingClientRect();
    const top = bounds.bottom + 4;
    historyTriggerRef.current = trigger;
    setHistoryMenu({
      conversation,
      top,
      left: Math.max(8, Math.min(bounds.right + 8, window.innerWidth - 148)),
      maxHeight: Math.max(0, window.innerHeight - top - 8),
    });
  }
  useEffect(() => {
    if (!historyMenu) return;
    historyMenuRef.current
      ?.querySelector("button")
      ?.focus({ preventScroll: true });
    function dismiss(event) {
      if (
        !historyMenuRef.current?.contains(event.target) &&
        !historyTriggerRef.current?.contains(event.target)
      ) {
        setHistoryMenu(null);
      }
    }
    function escape(event) {
      if (event.key === "Escape") {
        event.preventDefault();
        setHistoryMenu(null);
        historyTriggerRef.current?.focus({ preventScroll: true });
      } else if (event.key === "Tab") {
        setHistoryMenu(null);
        historyTriggerRef.current?.focus({ preventScroll: true });
      }
    }
    function closeOnScroll(event) {
      if (!historyMenuRef.current?.contains(event.target)) setHistoryMenu(null);
    }
    function closeOnResize() {
      setHistoryMenu(null);
    }
    document.addEventListener("pointerdown", dismiss);
    document.addEventListener("keydown", escape);
    document.addEventListener("scroll", closeOnScroll, true);
    window.addEventListener("resize", closeOnResize);
    return () => {
      document.removeEventListener("pointerdown", dismiss);
      document.removeEventListener("keydown", escape);
      document.removeEventListener("scroll", closeOnScroll, true);
      window.removeEventListener("resize", closeOnResize);
    };
  }, [historyMenu]);
  const closeConversationModal = useCallback(
    () => setConversationAction(null),
    [],
  );
  // 삭제는 되돌릴 수 없어 확인 모달을 연다.
  function openDeleteConfirm(conversation) {
    setHistoryMenu(null);
    historyTriggerRef.current?.focus({ preventScroll: true });
    setConversationError("");
    setConversationAction({ action: "delete", conversation });
  }
  async function confirmConversationAction(event) {
    event.preventDefault();
    if (savingConversation || !conversationAction) return;
    const { conversation } = conversationAction;
    setSavingConversation(true);
    setConversationError("");
    try {
        const remove = viewer ? deleteViewerConversation : deleteOwnerConversation;
        await remove(jwt, conversation.id);
        deleteConversation(mode, conversation.id);
        if (selectedConversation === String(conversation.id)) {
            router.replace(viewer
                ? newConversationPath("/viewer/chat", startConversation())
                : "/owner/chat");
        }
    } catch (failure) {
        setConversationError(failure.response?.data?.message ?? "대화방을 삭제하지 못했습니다.");
        return;
    } finally {
        setSavingConversation(false);
    }
    closeConversationModal();
  }

  // 제목 수정: 그 줄의 제목을 입력창으로 바꾸고 글자를 모두 선택한다. 정보이용자 대화는 클론 이름을 뺀 원래 제목을 고친다.
  // viaKeyboard: 메뉴를 키보드로 골랐는지. 마우스로 시작했으면 끝난 뒤 링크로 포커스를 옮기지 않아 포커스 테두리가 남지 않는다.
  function startTitleEdit(conversation, viaKeyboard) {
    setHistoryMenu(null);
    setTitleError(null);
    const original = viewer ? (conversation.rawTitle ?? conversation.title) : conversation.title;
    const next = { id: conversation.id, value: original, original, viaKeyboard };
    editingTitleRef.current = next;
    setEditingTitle(next);
  }
  useEffect(() => {
    if (!editingTitle) return;
    titleInputRef.current?.focus({ preventScroll: true });
    titleInputRef.current?.select();
  }, [editingTitle?.id]); // eslint-disable-line react-hooks/exhaustive-deps
  // 편집을 끝낸다. 키보드로 시작해 Enter·Escape로 끝냈으면 그 대화 링크로 포커스를 돌려보낸다.
  function finishTitleEdit(returnFocus) {
    const id = editingTitleRef.current?.id;
    const viaKeyboard = editingTitleRef.current?.viaKeyboard;
    editingTitleRef.current = null;
    setEditingTitle(null);
    if (returnFocus && viaKeyboard && id != null) {
      requestAnimationFrame(() =>
        document.querySelector(`[data-conversation-link="${CSS.escape(String(id))}"]`)?.focus({ preventScroll: true }));
    }
  }
  // Enter·바깥 클릭으로 저장한다. 비었거나 그대로면 저장하지 않는다.
  // 목록에 먼저 반영하고 서버 저장이 실패하면 원래 제목으로 되돌린 뒤 그 줄 아래에 알린다.
  function saveTitleEdit(returnFocus) {
    const editing = editingTitleRef.current;
    if (!editing) return;
    const title = editing.value.trim();
    finishTitleEdit(returnFocus);
    if (!title || title === editing.original) return;
    renameConversation(mode, editing.id, title);
    const rename = viewer ? renameViewerConversation : renameOwnerConversation;
    rename(jwt, editing.id, title).catch((failure) => {
      renameConversation(mode, editing.id, editing.original);
      setTitleError({ id: editing.id, message: failure.response?.data?.message ?? "대화 제목을 변경하지 못했어요." });
    });
  }

  const recentConversations =
    conversations[mode] ?? getInitialConversations(mode);
  const datedConversations = [...recentConversations].sort(
    (a, b) =>
      Date.parse(b.updatedAt ?? "1970-01-01") -
      Date.parse(a.updatedAt ?? "1970-01-01"),
  );
  function historyPeriod(conversation) {
    const days =
      (historyReferenceTime -
        Date.parse(conversation.updatedAt ?? "1970-01-01")) /
      86400000;
    return days <= 7
      ? ""
      : days <= 14
        ? "지난주"
        : days <= 31
          ? "지난달"
          : "오래전";
  }
  // 정보이용자 새 대화는 현재 대화 중인 클론(?owner=)을 유지한다.
  function newConversationPath(path, id) {
    const owner = viewer && chat ? searchParams.get("owner") : null;
    return (
      path +
      "?" +
      (owner ? "owner=" + encodeURIComponent(owner) + "&" : "") +
      "conversation=" +
      id
    );
  }
  function createConversation() {
    const id = startConversation();
    router.push(newConversationPath(base + "/chat", id));
  }
  const [profileOpen, setProfileOpen] = useState(false);
  const profileRef = useRef(null);
  const profileButtonRef = useRef(null);
  useEffect(() => {
    if (!profileOpen) return;
    function dismiss(event) {
      if (!profileRef.current?.contains(event.target)) setProfileOpen(false);
    }
    function escape(event) {
      if (event.key === "Escape") {
        setProfileOpen(false);
        profileButtonRef.current?.focus();
      }
    }
    document.addEventListener("pointerdown", dismiss);
    document.addEventListener("keydown", escape);
    return () => {
      document.removeEventListener("pointerdown", dismiss);
      document.removeEventListener("keydown", escape);
    };
  }, [profileOpen]);
  const base = viewer ? "/viewer" : "/owner";
  const links = viewer
    ? [
      ["clones", "이용 가능 클론", "user", "/viewer/clones"],
      ["invitations", "받은 초대", "users", "/viewer/invitations"],
      ["chat", "대화록", "chat", "/viewer/chat"],
    ]
    : [
      ["clone", "자기 분석 현황", "user", "/owner/clone"],
      ["members", "정보이용자 관리", "users", "/owner/members"],
      ["chat", "AI 대화", "chat", "/owner/chat"],
    ];
  return (
    <>
      <aside
        data-collapsed={collapsed || undefined}
        className="[--line:var(--green-light)] whitespace-nowrap w-full min-w-0 h-dvh transition-[padding] duration-300 ease-in-out motion-reduce:transition-none sticky top-0 self-start [&_svg]:shrink-0 [&_nav]:min-w-0 [&_nav_>_div]:min-w-0 [&_>_*]:shrink-0 p-[24px_16px] flex flex-col bg-green [background-image:var(--sidebar-gradient)] text-green-light [&_button:focus-visible]:outline-green-light [&_a:focus-visible]:outline-green-light [scrollbar-width:none] [&::-webkit-scrollbar]:hidden z-10 overflow-x-hidden overflow-y-auto [@media(max-width:_760px)]:static [@media(max-width:_760px)]:w-full [@media(max-width:_760px)]:h-auto [@media(max-width:_760px)]:p-5 [@media(max-width:_760px)]:[&_nav]:flex [@media(max-width:_760px)]:[&_nav]:gap-1.5 [@media(max-width:_760px)]:[&_nav]:overflow-visible [@media(max-width:_760px)]:[&_nav]:flex-wrap data-collapsed:px-2 [@media(max-width:_760px)]:data-collapsed:flex-row [@media(max-width:_760px)]:data-collapsed:flex-wrap [@media(max-width:_760px)]:data-collapsed:items-center [@media(max-width:_760px)]:data-collapsed:gap-2 [@media(max-width:_760px)]:data-collapsed:py-2"
      >
        <div className={`flex items-center gap-1 ${collapsed ? "flex-col gap-y-2 [@media(max-width:_760px)]:flex-row" : "justify-between"}`}>
          {!collapsed && <Link
            className={`flex min-w-0 items-center gap-2.5 text-[clamp(22px,2.4vw,32px)] [font-family:'Trebuchet_MS',Verdana,sans-serif] font-semibold tracking-[1.5px] text-green-light leading-[1.2] rounded-none hover:bg-sidebar-hover active:bg-sidebar-pressed ${collapsed ? "size-11 justify-center" : ""}`}
            href={viewer ? "/viewer/clones" : "/owner/chat"}
          >
            <span className="size-9 shrink-0">
              <EvermeMascot animated={false} />
            </span>
            <span className={collapsed ? "sr-only" : "truncate"}>EVERME</span>
          </Link>}
          <button
            type="button"
            className={`flex shrink-0 cursor-pointer items-center justify-center rounded-none transition-[background-color,scale] duration-200 ease-out hover:bg-sidebar-hover active:scale-95 active:bg-sidebar-pressed motion-reduce:transition-none motion-reduce:active:scale-100 ${collapsed ? "size-11" : "size-9"}`}
            aria-label={toggleLabel}
            aria-expanded={!collapsed}
            aria-controls="app-sidebar-content"
            title={toggleLabel}
            onClick={() => {
              setCollapsed(!collapsed);
              setProfileOpen(false);
              setHistoryMenu(null);
            }}
          >
            <span className={`transition-transform duration-300 ease-in-out motion-reduce:transition-none ${collapsed ? "rotate-90" : "-rotate-90"}`}>
              <Icon name="chevron-up" />
            </span>
          </button>
        </div>
        <div id="app-sidebar-content" className="contents">
          <p hidden={collapsed} className="text-[12px] text-green-light m-[24px_6px_8px] pt-4 [border-top:1px_solid_var(--line)] [@media(max-width:_760px)]:m-[4px_0_16px]">
            현재 모드 <strong className="ml-2">{viewer ? "정보이용자 모드" : "사용자 모드"}</strong>
          </p>
          <Link
            className={`relative block shrink-0 cursor-pointer overflow-hidden rounded-full border border-green-light/50 bg-sidebar-selected font-bold text-green-light transition-[background-color,box-shadow] duration-300 ease-in-out hover:bg-sidebar-hover hover:shadow-sm active:bg-sidebar-pressed motion-reduce:transition-none ${collapsed ? "h-9 w-16 self-center" : "m-[0_4px_16px] h-12 text-[14px] [@media(max-width:_760px)]:m-0 [@media(max-width:_760px)]:w-56 [@media(max-width:_760px)]:text-[13px]"}`}
            href={viewer ? "/owner/chat" : "/viewer/clones"}
            aria-label={viewer ? "내 이야기 기록하기로 전환" : "AI 대변인에게 묻기로 전환"}
            title={viewer ? "내 이야기 기록하기로 전환" : "AI 대변인에게 묻기로 전환"}
          >
            <span aria-hidden="true"
              className={`absolute top-1/2 z-10 -translate-y-1/2 rounded-full bg-green-light shadow-sm transition-[left,width,height] duration-300 ease-in-out motion-reduce:transition-none ${collapsed ? `size-7 ${viewer ? "left-[calc(100%-32px)]" : "left-1"}` : `size-9 ${viewer ? "left-[calc(100%-40px)]" : "left-1"}`}`} />
            <span aria-hidden="true" className={`absolute inset-0 flex items-center justify-center whitespace-nowrap px-3 text-center transition-[transform,opacity] duration-300 ease-in-out motion-reduce:transition-none ${collapsed ? "invisible" : viewer ? "-translate-x-full opacity-0" : "translate-x-0 opacity-100"}`}>
              내 이야기 기록하기
            </span>
            <span aria-hidden="true" className={`absolute inset-0 flex items-center justify-center whitespace-nowrap px-3 text-center transition-[transform,opacity] duration-300 ease-in-out motion-reduce:transition-none ${collapsed ? "invisible" : viewer ? "translate-x-0 opacity-100" : "translate-x-full opacity-0"}`}>
              AI 대변인에게 묻기
            </span>
            <span className="sr-only">{viewer ? "정보이용자 모드" : "사용자 모드"}</span>
          </Link>
          <nav
            className={collapsed ? "mt-4 grid justify-items-center gap-2 [@media(max-width:_760px)]:mt-0" : "flex min-h-0 min-w-0 flex-1 flex-col mb-4 border-t border-green-light pt-4 [@media(max-width:_760px)]:flex-none [@media(max-width:_760px)]:flex-row [@media(max-width:_760px)]:mb-0"}
            aria-label="주 메뉴"
          >
            {links.map(([key, label, icon, href]) => (
              <div key={key} className={key === "chat" && !collapsed ? "flex min-h-0 flex-1 flex-col [@media(max-width:_760px)]:flex-none" : "shrink-0"}>
                {key === "chat" && !collapsed ? (
                  <div
                    className={`relative flex shrink-0 items-center rounded-none min-h-12 mb-2 font-bold text-green-light has-[:active]:bg-sidebar-pressed [@media(max-width:_760px)]:m-0 [@media(max-width:_760px)]:min-h-10 [@media(max-width:_760px)]:text-[12px] ${active === key ? "bg-sidebar-selected shadow-[inset_5px_0_0_var(--green-light)]" : "hover:bg-sidebar-hover"}`}
                  >
                    <button
                      type="button"
                      className="border-0 bg-transparent [color:inherit] cursor-pointer flex items-center gap-3.5 flex-1 min-w-0 p-[12px_0_12px_16px] text-left break-words [@media(max-width:_760px)]:gap-1.5 [@media(max-width:_760px)]:p-2 [@media(max-width:_760px)]:[&_svg]:w-4"
                      aria-expanded={historyOpen}
                      aria-controls="recent-conversations"
                      onClick={() => setHistoryOpen((open) => !open)}
                    >
                      <Icon name={icon} />
                      {label}
                    </button>
                    {/* 새 대화 버튼은 사용자 모드에만 둔다. 정보이용자는 이용 가능 클론에서 대화를 시작한다. */}
                    {!viewer && (
                      <button
                        type="button"
                        className="border border-green-light bg-transparent text-green-light cursor-pointer w-6 h-6 shrink-0 mr-1.5 rounded-full flex items-center justify-center text-[24px] leading-none transition-[background-color,border-color,scale] duration-200 ease-out hover:border-white hover:bg-sidebar-hover hover:scale-105 active:bg-sidebar-pressed active:scale-95 motion-reduce:transition-none motion-reduce:hover:scale-100 motion-reduce:active:scale-100"
                        aria-label="새 대화 생성"
                        title="새 대화"
                        onClick={createConversation}
                      >
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.2" strokeLinecap="round" aria-hidden="true">
                          <path d="M12 5v14M5 12h14" />
                        </svg>
                      </button>
                    )}
                  </div>
                ) : (
                  <Link
                    className={`relative flex items-center rounded-none font-bold text-green-light active:bg-sidebar-pressed ${collapsed ? "min-h-14 w-16 flex-col justify-center gap-1 px-1 py-1.5 text-center text-[11px] leading-tight" : "gap-3.5 min-h-12 p-[12px_16px] break-words mb-2 [@media(max-width:_760px)]:text-[12px] [@media(max-width:_760px)]:gap-1.5 [@media(max-width:_760px)]:p-2 [@media(max-width:_760px)]:min-h-10 [@media(max-width:_760px)]:m-0 [@media(max-width:_760px)]:[&_svg]:w-4"} ${active === key ? "bg-sidebar-selected shadow-[inset_5px_0_0_var(--green-light)]" : "hover:bg-sidebar-hover"}`}
                    href={href}
                    title={collapsed ? label : undefined}
                    aria-current={active === key ? "page" : undefined}
                  >
                    <Icon name={icon} />
                    <span className={collapsed ? "w-full whitespace-normal break-words text-balance" : undefined}>{label}</span>
                  </Link>
                )}
                {key === "chat" && !collapsed && (
                  // 목록은 항상 그려 두고 행 높이(0fr↔1fr)로 접고 편다. 데스크톱은 남은 높이까지, 모바일은 내용 높이까지 늘어난다.
                  // 펼칠 때는 0.25초, 접을 때는 0.1초로 빠르게 움직이고, 다 접힌 뒤 invisible로 포커스·화면 낭독기에서 뺀다.
                  // 사용자·정보이용자 모드가 같은 사이드바를 써서 두 모드에 함께 적용된다.
                  <div
                    id="recent-conversations"
                    className={`grid min-h-0 flex-1 motion-safe:transition-[grid-template-rows,visibility] [@media(max-width:_760px)]:flex-none ${historyOpen ? "visible grid-rows-[1fr] motion-safe:duration-250 motion-safe:ease-out" : "invisible grid-rows-[0fr] motion-safe:duration-100 motion-safe:ease-in"}`}
                  >
                    <div className="flex min-h-0 flex-col overflow-hidden pl-6 pr-3 [&_>_small]:text-green-light [&_>_small]:block [&_>_small]:p-[0_4px] [&_>_small]:mb-3">
                      <div className="min-h-0 min-w-0 flex-1 overflow-x-hidden overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden [@media(max-width:_760px)]:max-h-[404px] [@media(max-width:_760px)]:flex-none">
                        {datedConversations.map((conversation, i) => {
                          const conversationPath = conversation.path ?? base + "/chat";
                          const isSelected =
                            pathname === conversationPath &&
                            selectedConversation === conversation.id;
                          return (
                            <Fragment key={conversation.id}>
                              {historyPeriod(conversation) &&
                                (i === 0 ||
                                  historyPeriod(datedConversations[i - 1]) !==
                                  historyPeriod(conversation)) && (
                                  <h3 className="m-0 flex h-7 items-center px-[5px] text-[11px] font-medium text-green-light/95">
                                    {historyPeriod(conversation)}
                                  </h3>
                                )}
                              <div
                                className={`${historyItemClasses} ${isSelected ? "ui-appsidebar-selected" : "hover:bg-sidebar-hover"}`}
                                key={conversation.id}
                              >
                                {editingTitle?.id === conversation.id ? (
                                  <form className="flex min-w-0 flex-1 items-center gap-2"
                                    onSubmit={(event) => { event.preventDefault(); saveTitleEdit(true); }}>
                                    <span className="flex w-2 shrink-0 items-center justify-center" aria-hidden="true">
                                      {isSelected ? <span className="h-4 w-[3px] rounded-none bg-green-light" /> : "·"}
                                    </span>
                                    <input
                                      ref={titleInputRef}
                                      aria-label="대화 제목"
                                      maxLength={1000}
                                      value={editingTitle.value}
                                      onChange={(event) => {
                                        const next = { ...editingTitle, value: event.target.value };
                                        editingTitleRef.current = next;
                                        setEditingTitle(next);
                                      }}
                                      onBlur={() => saveTitleEdit(false)}
                                      onKeyDown={(event) => {
                                        if (event.key !== "Escape") return;
                                        event.preventDefault();
                                        finishTitleEdit(true);
                                      }}
                                      className="h-6 min-w-0 flex-1 rounded-sm border border-green-light bg-sidebar-selected px-1 text-[14px] text-green-light outline-none focus-visible:outline-none"
                                    />
                                  </form>
                                ) : (
                                <Link
                                  data-conversation-link={conversation.id}
                                  className="flex min-w-0 flex-1 items-center gap-2 rounded-none active:bg-sidebar-pressed"
                                  aria-current={isSelected ? "page" : undefined}
                                  href={
                                    conversationPath +
                                    "?conversation=" +
                                    encodeURIComponent(conversation.id)
                                  }
                                >
                                  <span
                                    className="flex w-2 shrink-0 items-center justify-center"
                                    aria-hidden="true"
                                  >
                                    {isSelected ? (
                                      <span className="h-4 w-[3px] rounded-none bg-green-light" />
                                    ) : (
                                      "·"
                                    )}
                                  </span>
                                  <span className="min-w-0 truncate">
                                    {conversation.title}
                                  </span>
                                  {!viewer && pendingIds.includes(conversation.id) && (
                                    <span className="ml-auto flex shrink-0 items-center gap-1 text-[11px] font-normal text-green-light/95">
                                      <span className="size-1.5 animate-pulse rounded-full bg-green-light" aria-hidden="true" />
                                      답변 중
                                    </span>
                                  )}
                                </Link>
                                )}
                                {editingTitle?.id !== conversation.id && <button
                                  className="ui-history-menu-trigger shrink-0 cursor-pointer text-[18px] leading-none rounded-none hover:bg-sidebar-hover active:bg-sidebar-pressed aria-expanded:bg-sidebar-selected"
                                  type="button"
                                  aria-label={conversation.title + " 메뉴"}
                                  aria-haspopup="menu"
                                  aria-expanded={
                                    historyMenu?.conversation.id === conversation.id
                                  }
                                  aria-controls={
                                    historyMenu?.conversation.id === conversation.id
                                      ? "conversation-menu"
                                      : undefined
                                  }
                                  onClick={(event) =>
                                    toggleHistoryMenu(event, conversation)
                                  }
                                >
                                  ···
                                </button>}
                              </div>
                              {titleError?.id === conversation.id && (
                                <p role="alert" className="m-0 whitespace-normal py-1 pl-[18px] pr-[5px] text-[12px] leading-snug text-green-light">
                                  {titleError.message}
                                </p>
                              )}
                            </Fragment>
                          );
                        })}
                      </div>
                    </div>
                  </div>
                )}
              </div>
            ))}
          </nav>
          <div
            hidden={collapsed}
            className="relative m-[auto_4px_0] pt-6 [border-top:1px_solid_var(--line)] [&_small]:block [&_small]:text-green-light [&_small]:text-[10px] [&_small]:mt-[3px] [@media(max-width:_760px)]:block [@media(max-width:_760px)]:m-[16px_0_0] [@media(max-width:_760px)]:pt-3"
            ref={profileRef}
          >
            {profileOpen && (
              <div
                className="absolute bottom-[calc(100%_+_8px)] left-0 right-0 p-2 [border:1px_solid_var(--line)] rounded-xl bg-green-light text-green shadow-[0_8px_32px_#17212b20] z-40 [&_a]:flex [&_a]:gap-2.5 [&_a]:items-center [&_a]:rounded-md [&_a]:p-[10px_12px] [&_a]:text-[13px] [&_a]:text-green [&_a:hover]:bg-sidebar-hover [&_a:active]:bg-sidebar-pressed [&_a:active]:text-green-light [&_a:hover]:text-green-light [&_a:focus-visible]:bg-sidebar-selected [&_a:focus-visible]:text-green-light [@media(max-width:_760px)]:max-w-65"
                id="profile-popup"
                role="dialog"
                aria-label="계정 메뉴"
              >
                <p className="text-[12px] text-green m-[4px_10px_8px]">내 계정</p>
                <Link
                  href="/settings"
                  onClick={() => {
                    setProfileOpen(false);
                  }}
                >
                  <Icon name="settings" size={18} />
                  계정 설정
                </Link>
                <button
                  type="button"
                  className="flex w-full items-center gap-2.5 rounded-none p-[10px_12px] text-left text-[13px] text-green hover:bg-sidebar-hover hover:text-green-light focus-visible:bg-sidebar-selected focus-visible:text-green-light"
                  onClick={() => {
                    logout();
                    setProfileOpen(false);
                    router.replace("/");
                  }}
                >
                  <Icon name="logout" size={18} />
                  로그아웃
                </button>
              </div>
            )}
            <button
              className="w-full border-0 bg-transparent rounded-none px-3 py-2 text-green-light text-left flex items-center gap-3 cursor-pointer list-none text-[13px] [&_>_span:last-child]:text-green-light [&_>_span:last-child]:ml-auto hover:bg-sidebar-hover active:bg-sidebar-pressed aria-expanded:bg-sidebar-selected"
              type="button"
              ref={profileButtonRef}
              aria-expanded={profileOpen}
              aria-controls={profileOpen ? "profile-popup" : undefined}
              aria-haspopup="dialog"
              onClick={() => setProfileOpen(!profileOpen)}
            >
              {profileImageUrl ? (
                    <Image src={profileImageUrl} alt="" width={40} height={40}
                        unoptimized className="size-10 shrink-0 rounded-full object-cover" />
                ) : (
                    <DefaultProfileImage name={user?.name} small />
                )}
              <div className="min-w-0 flex-1 [&_strong]:block [&_strong]:truncate [&_small]:truncate">
                <strong>{user?.name ?? "사용자"}</strong>
                {user?.email && (
                    <small className="block text-xs text-green-light" title={user.email}>
                        {user.email}
                    </small>
                )}
              </div>
              <span
                className={`transition-transform duration-200 motion-reduce:transition-none ${profileOpen ? "rotate-180" : ""}`}
                aria-hidden="true"
              >
                <Icon name="chevron-up" size={18} />
              </span>
            </button>
          </div>
        </div>
      </aside>
      {historyMenu &&
        historyOpen &&
        createPortal(
          <div
            ref={historyMenuRef}
            id="conversation-menu"
            role="menu"
            aria-label={historyMenu.conversation.title + " 메뉴"}
            className="fixed z-50 w-35 overflow-y-auto bg-white [--line:color-mix(in_srgb,_var(--green)_18%,_#f0f8f3)] border border-line rounded-lg p-1.5 text-[13px] shadow-[0_6px_16px_#00000008] [&_button]:block [&_button]:w-full [&_button]:rounded-md [&_button]:p-2.5 [&_button]:text-left [&_button:hover]:bg-green-light [&_button:active]:bg-[#d9eadf] [&_button:focus-visible]:bg-green-light"
            style={{
              top: historyMenu.top,
              left: historyMenu.left,
              maxHeight: historyMenu.maxHeight,
            }}
            onKeyDown={(event) => {
              if (!["ArrowDown", "ArrowUp", "Home", "End"].includes(event.key))
                return;
              event.preventDefault();
              const items = [
                ...event.currentTarget.querySelectorAll('[role="menuitem"]'),
              ];
              const index = items.indexOf(document.activeElement);
              const next =
                event.key === "Home"
                  ? 0
                  : event.key === "End"
                    ? items.length - 1
                    : (index +
                      (event.key === "ArrowDown" ? 1 : -1) +
                      items.length) %
                    items.length;
              items[next]?.focus({ preventScroll: true });
            }}
          >
            <button
              type="button"
              role="menuitem"
              onClick={(event) => startTitleEdit(historyMenu.conversation, event.detail === 0)}
            >
              제목 수정
            </button>
            <button
              type="button"
              role="menuitem"
              className="text-[#b83232]"
              onClick={() => openDeleteConfirm(historyMenu.conversation)}
            >
              삭제
            </button>
          </div>,
          document.body,
        )}
      {conversationAction && (
        <Modal title="대화를 삭제하시겠어요?" onClose={closeConversationModal}>
          <form onSubmit={confirmConversationAction}>
            <p className="text-muted">삭제한 대화는 다시 확인할 수 없어요.</p>
            {conversationError && <p role="alert" className="text-red-700">{conversationError}</p>}
            <div className="flex gap-3 mt-9 [&_.ui-button]:flex-1">
              <Button variant="secondary" onClick={closeConversationModal}>
                취소
              </Button>
              <Button type="submit" disabled={savingConversation} variant="danger">
                삭제
              </Button>
            </div>
          </form>
        </Modal>
      )}
    </>
  );
}
