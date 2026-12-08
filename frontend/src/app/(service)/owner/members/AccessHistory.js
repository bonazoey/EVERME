"use client";

import { Fragment, useContext, useEffect, useRef, useState } from "react";
import { AuthContext } from "@/app/context/AuthContext";
import {
  cloneErrorMessage,
  getAccessHistory,
  getAccessViewers,
} from "@/app/apis/cloneApi";
import Card from "@/components/Card";
import Badge from "@/components/Badge";
import Button from "@/components/Button";
import Icon from "@/components/Icon";

// 한 번에 불러오는 정보이용자 수
const VIEWER_PAGE_SIZE = 20;
// 펼친 목록에서 한 번에 불러오는 기록 수. 스크롤이 끝에 가까워지면 다음 묶음을 불러온다.
const RECORD_PAGE_SIZE = 50;
// 펼친 목록 아래쪽이 이만큼(px) 남으면 다음 묶음을 불러온다.
const LOAD_MORE_THRESHOLD = 40;
// 질문이 아닌 접근 기록은 질문 칸에 어떤 접근이었는지 보여 준다.
const actionLabels = {
  "conversation.start": "대화 시작",
  "message.send": "질문",
  "evidence.read": "원본 근거 조회",
  "voice.connect": "음성 대화 연결",
  "message.audio": "답변 음성 듣기",
};
// 접근 당시 적용된 등급. 거부된 접근은 주의 색으로 이유와 함께 보여 준다.
function AccessLevelBadge({ record }) {
  if (record.result === "denied") {
    return (
      <Badge tone="amber">
        {record.accessLevel ? `L${record.accessLevel} · 등급 초과` : "권한 없음"}
      </Badge>
    );
  }
  if (record.result === "error") return <Badge tone="amber">오류</Badge>;
  return <Badge>{record.accessLevel ? `L${record.accessLevel}` : "-"}</Badge>;
}
// 하위 목록의 내용 칸: 허용된 질문은 질문 원문, 그 밖의 접근은 접근 종류를 회색으로 보여 준다.
function RecordContent({ record }) {
  if (record.action === "message.send" && record.result === "allowed") {
    return record.question ? (
      <span className="whitespace-pre-wrap break-words">{record.question}</span>
    ) : (
      <span className="text-muted">질문 원문 없음 (답변 전에 중지됨)</span>
    );
  }
  const label = actionLabels[record.action] ?? record.action;
  const detail =
    record.result === "denied"
      ? " · 거부됨"
      : record.reasonCode === "level_limited"
        ? " · 등급 밖 근거 일부 가림"
        : "";
  return (
    <span className="text-muted">
      {label}
      {detail}
    </span>
  );
}
// 지금 권한 기준 등급. 하위 목록의 등급(접근 당시 등급)과 다를 수 있다. 철회했거나 권한이 없으면 회색 글씨로 보여 준다.
function CurrentLevel({ viewer }) {
  if (viewer.grantStatus === "active" && viewer.currentLevel) {
    return <Badge>L{viewer.currentLevel}</Badge>;
  }
  return (
    <span className="text-[13px] text-muted">
      {viewer.grantStatus === "revoked" ? "철회됨" : "권한 없음"}
    </span>
  );
}
// 접근 일시를 이 기기 시간대의 "MM.DD HH:mm:ss"로 보여 준다. 같은 분에 여러 번 접근해도 구분되도록 초까지 쓴다.
// 값이 없으면(질문·거부 기록 없이 대화만 연 정보이용자) "-"를 보여 준다.
function formatTime(value) {
  if (!value) return "-";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "-";
  const pad = (number) => String(number).padStart(2, "0");
  return `${pad(date.getMonth() + 1)}.${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

export default function AccessHistory() {
  const { jwt, authRevision } = useContext(AuthContext);
  const authenticated = Boolean(jwt);
  // 로그인 계정이 바뀌면 접근 목록을 처음부터 다시 불러온다.
  const [viewers, setViewers] = useState({
    authRevision: null,
    items: [],
    total: 0,
    nextPage: 0,
  });
  const [error, setError] = useState("");
  const [loadingMore, setLoadingMore] = useState(false);
  // 펼친 정보이용자(이메일)와, 이메일별로 불러온 이전 기록 { items, total, nextPage, loading, error }
  const [expanded, setExpanded] = useState([]);
  const [records, setRecords] = useState({});
  const loadingRecords = useRef(new Set());
  const loaded = viewers.authRevision === authRevision;
  useEffect(() => {
    if (!authenticated) return;
    let cancelled = false;
    getAccessViewers(0, VIEWER_PAGE_SIZE)
      .then(({ data }) => {
        if (cancelled) return;
        setViewers({ authRevision, items: data.items, total: data.total, nextPage: 1 });
        setExpanded([]);
        setRecords({});
        setError("");
      })
      .catch((failure) => {
        if (cancelled) return;
        setViewers({ authRevision, items: [], total: 0, nextPage: 0 });
        setError(cloneErrorMessage(failure));
      });
    return () => {
      cancelled = true;
    };
  }, [authenticated, authRevision]);
  // 정보이용자 목록의 다음 쪽을 불러와 아래에 붙인다.
  async function loadMoreViewers() {
    setLoadingMore(true);
    try {
      const { data } = await getAccessViewers(
        viewers.nextPage,
        VIEWER_PAGE_SIZE,
      );
      setViewers((current) => ({
        ...current,
        items: [...current.items, ...data.items],
        total: data.total,
        nextPage: current.nextPage + 1,
      }));
    } catch (failure) {
      setError(cloneErrorMessage(failure));
    } finally {
      setLoadingMore(false);
    }
  }
  // 정보이용자 한 명의 기록 다음 묶음을 불러와 붙인다. 이미 불러오는 중이거나 다 불러왔으면 하지 않는다.
  async function loadRecords(viewerEmail) {
    const current = records[viewerEmail];
    // 스크롤 이벤트가 화면 갱신보다 빨리 와도 같은 묶음을 두 번 부르지 않도록 진행 중인 이메일을 ref로 막는다.
    if (loadingRecords.current.has(viewerEmail)) return;
    if (current && current.items.length >= current.total) return;
    loadingRecords.current.add(viewerEmail);
    const page = current?.nextPage ?? 0;
    setRecords((all) => ({
      ...all,
      [viewerEmail]: {
        items: [],
        total: 0,
        nextPage: 0,
        ...all[viewerEmail],
        loading: true,
        error: "",
      },
    }));
    try {
      // 허용된 대화 시작·근거 조회는 너무 많아 빼고, 질문·음성 이용과 거부 기록만 불러온다.
      const { data } = await getAccessHistory(
        page,
        RECORD_PAGE_SIZE,
        viewerEmail,
        true,
      );
      setRecords((all) => ({
        ...all,
        [viewerEmail]: {
          items: [...(all[viewerEmail]?.items ?? []), ...data.items],
          total: data.total,
          nextPage: page + 1,
          loading: false,
          error: "",
        },
      }));
    } catch (failure) {
      setRecords((all) => ({
        ...all,
        [viewerEmail]: {
          ...all[viewerEmail],
          loading: false,
          error: cloneErrorMessage(failure),
        },
      }));
    } finally {
      loadingRecords.current.delete(viewerEmail);
    }
  }
  // 정보이용자를 누르면 이전 기록을 펼치거나 접는다. 처음 펼칠 때 첫 묶음을 불러온다.
  function toggleViewer(viewerEmail) {
    if (expanded.includes(viewerEmail)) {
      setExpanded((current) => current.filter((email) => email !== viewerEmail));
      return;
    }
    setExpanded((current) => [...current, viewerEmail]);
    if (!records[viewerEmail]) loadRecords(viewerEmail);
  }
  // 펼친 목록이 상자를 다 채우지 못해 스크롤할 수 없는데 기록이 더 있으면, 다음 묶음을 바로 불러온다.
  useEffect(() => {
    viewers.items.forEach((viewer, index) => {
      const state = records[viewer.viewerEmail];
      if (!expanded.includes(viewer.viewerEmail) || !state) return;
      if (state.loading || state.error || state.items.length >= state.total) return;
      const box = document.getElementById(`access-records-${index}`);
      if (box && box.scrollHeight <= box.clientHeight + LOAD_MORE_THRESHOLD) {
        loadRecords(viewer.viewerEmail);
      }
    });
  });
  // 펼친 목록을 끝까지 내리면 다음 묶음을 불러온다.
  function scrollRecords(event, viewerEmail) {
    const box = event.currentTarget;
    if (box.scrollTop + box.clientHeight >= box.scrollHeight - LOAD_MORE_THRESHOLD) {
      loadRecords(viewerEmail);
    }
  }
  return (
    <div id="access-history" className="mt-5 scroll-mt-16 [&_>_.ui-card]:m-0">
      <Card>
        <div className="flex items-center justify-between gap-4 mb-5 [@media(max-width:_760px)]:flex-col [@media(max-width:_760px)]:items-start [&_h2]:m-0">
          <div>
            <h2>접근 이력</h2>
            <p className="text-[13px] text-muted mt-2 mb-0">
              정보이용자별 최근 접근이에요. 이름을 누르면 질문과 거부된 접근
              기록을 볼 수 있어요.
            </p>
          </div>
        </div>
        {(!loaded || error || viewers.items.length === 0) && (
          <p
            role={error ? "alert" : "status"}
            className="m-[0_0_16px] text-center text-[14px] text-muted"
          >
            {error ||
              (loaded
                ? "아직 정보이용자의 접근 기록이 없어요."
                : "접근 이력을 불러오는 중이에요...")}
          </p>
        )}
        {viewers.items.length > 0 && (
          <div className="overflow-x-auto">
            <table className="min-w-[700px]">
              <thead>
                <tr>
                  {[
                    "최근 접근일시",
                    "정보이용자",
                    "그룹",
                    "질문 횟수",
                    "현재 등급",
                  ].map((title) => (
                    <th key={title}>{title}</th>
                  ))}
                  <th className="w-12">
                    <span className="sr-only">접근 기록 펼치기</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {viewers.items.map((viewer, index) => {
                  const email = viewer.viewerEmail;
                  const name = viewer.viewerName || email;
                  const open = expanded.includes(email);
                  const loadedRecords = records[email];
                  // 하위 목록은 최근 접근을 포함한 전체 기록이다.
                  const allRecords = loadedRecords?.items ?? [];
                  return (
                    <Fragment key={email}>
                      <tr>
                        <td>
                          <time dateTime={viewer.lastAccessAt}>
                            {formatTime(viewer.lastAccessAt)}
                          </time>
                        </td>
                        <td title={email}>
                          {/* 이름을 눌러도 오른쪽 꺾쇠와 같이 접근 기록을 펼친다. */}
                          <button
                            type="button"
                            className="rounded px-1 -mx-1 hover:bg-green-light"
                            onClick={() => toggleViewer(email)}
                            aria-expanded={open}
                            aria-controls={`access-records-${index}`}
                          >
                            {name}
                          </button>
                        </td>
                        <td className={viewer.groupName ? "" : "text-muted"}>
                          {viewer.groupName ?? "-"}
                        </td>
                        <td>{viewer.questionCount}회</td>
                        <td>
                          <CurrentLevel viewer={viewer} />
                        </td>
                        <td className="text-right">
                          <button
                            type="button"
                            className="inline-flex rounded p-1 hover:bg-green-light"
                            onClick={() => toggleViewer(email)}
                            aria-expanded={open}
                            aria-controls={`access-records-${index}`}
                            aria-label={`${name}의 접근 기록 ${open ? "접기" : "펼치기"}`}
                          >
                            <span
                              className={`inline-flex transition-transform motion-reduce:transition-none ${open ? "rotate-180" : "rotate-90"}`}
                            >
                              <Icon name="chevron-up" size={18} />
                            </span>
                          </button>
                        </td>
                      </tr>
                      {open && (
                        <tr>
                          <td colSpan={6} className="bg-surface">
                            <div
                              id={`access-records-${index}`}
                              role="region"
                              aria-label={`${name}의 접근 기록`}
                              tabIndex={0}
                              onScroll={(event) => scrollRecords(event, email)}
                              className="max-h-60 overflow-y-auto rounded-lg border border-line bg-white px-4 py-1"
                            >
                              {allRecords.length > 0 && (
                                <div
                                  aria-hidden="true"
                                  className="sticky top-0 grid grid-cols-[130px_120px_1fr] gap-4 border-b border-line bg-white py-2 text-[12px] text-muted"
                                >
                                  <span>접근 일시</span>
                                  <span>당시 등급</span>
                                  <span>질문</span>
                                </div>
                              )}
                              <ul className="m-0 list-none p-0">
                                {allRecords.map((record) => (
                                  <li
                                    key={record.id}
                                    className="grid grid-cols-[130px_120px_1fr] items-start gap-4 border-b border-line py-2.5 text-[14px] last:border-b-0"
                                  >
                                    <time dateTime={record.createdAt}>
                                      {formatTime(record.createdAt)}
                                    </time>
                                    <span>
                                      <AccessLevelBadge record={record} />
                                    </span>
                                    <RecordContent record={record} />
                                  </li>
                                ))}
                              </ul>
                              {(loadedRecords?.loading ||
                                loadedRecords?.error ||
                                (loadedRecords &&
                                  !loadedRecords.loading &&
                                  allRecords.length === 0)) && (
                                <p
                                  role={loadedRecords?.error ? "alert" : "status"}
                                  className="m-0 py-3 text-center text-[13px] text-muted"
                                >
                                  {loadedRecords?.error ||
                                    (loadedRecords?.loading
                                      ? "기록을 불러오는 중이에요..."
                                      : "아직 질문 기록이 없어요.")}
                                </p>
                              )}
                            </div>
                          </td>
                        </tr>
                      )}
                    </Fragment>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
        {viewers.items.length < viewers.total && (
          <div className="mt-4 flex justify-center">
            <Button
              variant="secondary"
              disabled={loadingMore}
              onClick={loadMoreViewers}
            >
              {loadingMore ? "불러오는 중..." : "더 보기"}
            </Button>
          </div>
        )}
        <p className="text-[12px] text-muted mt-5 mb-0">
          원하지 않는 이용이 있다면 위 목록에서 접근 권한을 변경하거나 이용자를
          삭제할 수 있어요.
        </p>
      </Card>
    </div>
  );
}
