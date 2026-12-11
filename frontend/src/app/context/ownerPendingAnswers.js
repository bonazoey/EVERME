"use client";

import { useSyncExternalStore } from "react";

// 사용자 대화에서 화면을 떠난 뒤에도 계속 받는 답변을 대화방 ID별로 공유한다(같은 탭 안에서만 유지).
// 돌아온 화면은 작성 중인 답변을 보여 주고, 끝나면(versions 증가) 저장된 대화를 다시 불러온다.
// 사이드바는 작성 중인 대화방 목록으로 "답변 중" 표시를 한다.
const answers = new Map();
const versions = new Map();
const listeners = new Set();
let pendingIds = [];

export function subscribeOwnerPending(listener) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function setOwnerPending(id, value) {
  if (value) answers.set(id, value);
  else {
    answers.delete(id);
    versions.set(id, (versions.get(id) ?? 0) + 1);
  }
  // 목록이 바뀔 때만 새 배열을 만들어 useSyncExternalStore가 같은 값으로 다시 렌더링하지 않게 한다.
  if (pendingIds.length !== answers.size || pendingIds.some((item) => !answers.has(item))) {
    pendingIds = [...answers.keys()];
  }
  for (const listener of listeners) listener();
}

export function getOwnerPendingAnswer(id) {
  return id ? answers.get(id) ?? null : null;
}

export function getOwnerPendingVersion(id) {
  return id ? versions.get(id) ?? 0 : 0;
}

// 답변을 작성 중인 대화방 ID 목록.
export function useOwnerPendingIds() {
  return useSyncExternalStore(subscribeOwnerPending, () => pendingIds, () => pendingIds);
}
