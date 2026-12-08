"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import Card from "@/components/Card";
import Badge from "@/components/Badge";
import Button from "@/components/Button";
import Modal from "@/components/Modal";
import Pagination, { usePagedItems } from "@/components/Pagination";
import {
  accessLabel,
  accessLevelDescriptions,
  getReceivedInvitations,
  invitationErrorMessage,
  respondInvitation,
} from "@/app/apis/invitationApi";

// 응답 대기 초대는 카드가 커서 5개, 이전 초대 표는 10개씩 보여 준다.
const PENDING_PAGE_SIZE = 5;
const PREVIOUS_PAGE_SIZE = 10;

const statusLabels = {
  pending: "응답 대기",
  accepted: "수락 완료",
  rejected: "거절",
  expired: "기한 만료",
  cancelled: "취소됨",
};

// 서버의 UTC ISO 시각을 2026.11.23 형식으로 표시한다.
function formatDate(value) {
  if (!value) return "";
  const date = new Date(value);
  return `${date.getFullYear()}.${String(date.getMonth() + 1).padStart(2, "0")}.${String(date.getDate()).padStart(2, "0")}`;
}

export default function InvitationsPage() {
  const [invitations, setInvitations] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [declining, setDeclining] = useState(null);
  const [busyId, setBusyId] = useState(null);
  const [actionMessage, setActionMessage] = useState("");
  const closeModal = useCallback(() => setDeclining(null), []);
  const pendingRef = useRef(null);
  const previousRef = useRef(null);

  useEffect(() => {
    let cancelled = false;
    getReceivedInvitations()
      .then(({ data }) => {
        if (!cancelled) setInvitations(data.items ?? []);
      })
      .catch((error) => {
        if (!cancelled) setLoadError(invitationErrorMessage(error));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  async function respond(invitation, decision) {
    setBusyId(invitation.id);
    setActionMessage("");
    try {
      const { data } = await respondInvitation(invitation.id, decision);
      setInvitations((current) =>
        current.map((item) => (item.id === data.id ? data : item)),
      );
      setActionMessage(
        decision === "ACCEPT"
          ? `${data.ownerName}님의 초대를 수락했어요. 이용 가능 클론에서 대화할 수 있어요.`
          : `${data.ownerName}님의 초대를 거절했어요.`,
      );
    } catch (error) {
      setActionMessage(invitationErrorMessage(error));
    } finally {
      setBusyId(null);
      setDeclining(null);
    }
  }

  const pending = invitations.filter((item) => item.status === "pending");
  const previous = invitations.filter((item) => item.status !== "pending");
  const pendingPaged = usePagedItems(pending, PENDING_PAGE_SIZE);
  const previousPaged = usePagedItems(previous, PREVIOUS_PAGE_SIZE);

  return (
    <>
      <main className="p-[34px_40px_48px] max-w-400 m-[0_auto] [&_>_p.ui-muted]:mb-8 [@media(max-width:_1100px)]:p-[28px_24px] [@media(max-width:_760px)]:p-[24px_20px] [@media(max-width:_760px)]:[&_h1]:text-[23px]">
        <h1>함께 이야기를 이어갈 초대</h1>
        <p className="ui-muted text-muted">
          초대를 수락하면 허용된 접근 등급의 AI 클론과 대화할 수 있어요.
        </p>
        {actionMessage && (
          <p
            role="status"
            className="mb-6 rounded-lg bg-green-light p-[10px_16px] text-[14px] text-green"
          >
            {actionMessage}
          </p>
        )}
        {loading || loadError ? (
          <Card>
            <p
              role={loadError ? "alert" : "status"}
              className="m-0 text-center text-muted"
            >
              {loadError || "초대를 불러오는 중이에요..."}
            </p>
          </Card>
        ) : (
          <>
            {pending.length === 0 ? (
              <Card>
                <p className="m-0 text-center text-muted">
                  응답을 기다리는 초대가 없어요.
                </p>
              </Card>
            ) : (
              <section aria-label="응답을 기다리는 초대" ref={pendingRef} className="scroll-mt-6">
              {pendingPaged.items.map((invitation) => (
                <Card key={invitation.id}>
                  <div className="flex items-center gap-5 [&_small]:block [&_small]:text-muted [&_small]:mt-2 [&_h2]:m-0 [&_.ui-badge]:ml-auto">
                    <span className="ui-avatar w-10 h-10 bg-green-light text-green rounded-full inline-flex items-center justify-center shrink-0 font-semibold [&.ui-common-large]:w-16 [&.ui-common-large]:h-16 [&.ui-common-large]:text-[22px] ui-common-large">
                      {invitation.ownerName?.[0] ?? "?"}
                    </span>
                    <div>
                      <h2>{invitation.ownerName}님이 초대했어요</h2>
                      <p className="ui-muted text-muted">
                        {formatDate(invitation.createdAt)} · {invitation.ownerEmail}
                      </p>
                    </div>
                    <Badge>{accessLabel(invitation.maxAccessLevel)}</Badge>
                  </div>
                  <p>
                    최대 {accessLabel(invitation.maxAccessLevel)}(
                    {accessLevelDescriptions[invitation.maxAccessLevel - 1]}) 등급의
                    정보까지 접근할 수 있어요.
                    <span className="block text-[13px] text-muted">
                      {formatDate(invitation.expiresAt)}까지 응답할 수 있어요.
                    </span>
                  </p>
                  <div className="flex gap-3">
                    <Button
                      disabled={busyId === invitation.id}
                      onClick={() => respond(invitation, "ACCEPT")}
                    >
                      초대 수락
                    </Button>
                    <Button
                      variant="secondary"
                      disabled={busyId === invitation.id}
                      onClick={() => setDeclining(invitation)}
                    >
                      거절
                    </Button>
                  </div>
                </Card>
              ))}
              <Pagination
                paged={pendingPaged}
                pageSize={PENDING_PAGE_SIZE}
                label="응답을 기다리는 초대 페이지"
                onPageChange={() => pendingRef.current?.scrollIntoView({ block: "start" })}
              />
              </section>
            )}
            <Card ref={previousRef} className="scroll-mt-6">
              <h2>이전 초대</h2>
              {previous.length === 0 ? (
                <p className="m-0 text-muted">이전 초대가 없어요.</p>
              ) : (
                <table>
                  <thead>
                    <tr>
                      {["초대한 사람", "초대 일시", "접근 등급", "상태"].map((t) => (
                        <th key={t}>{t}</th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {previousPaged.items.map((invitation) => (
                      <tr key={invitation.id}>
                        <td>{invitation.ownerName}</td>
                        <td>{formatDate(invitation.createdAt)}</td>
                        <td>{accessLabel(invitation.maxAccessLevel)}</td>
                        <td>
                          <Badge
                            tone={invitation.status === "accepted" ? "" : "amber"}
                          >
                            {statusLabels[invitation.status] ?? invitation.status}
                          </Badge>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              )}
              <Pagination
                paged={previousPaged}
                pageSize={PREVIOUS_PAGE_SIZE}
                label="이전 초대 페이지"
                onPageChange={() => previousRef.current?.scrollIntoView({ block: "start" })}
              />
            </Card>
          </>
        )}
      </main>
      {declining && (
        <Modal title="초대를 거절하시겠어요?" onClose={closeModal}>
          <p className="ui-muted text-muted">
            {declining.ownerName}님의 AI 클론을 이용하려면 다시 초대받아야 해요.
          </p>
          <div className="flex gap-3 mt-9 [&_.ui-button]:flex-1">
            <Button onClick={closeModal} variant="secondary">
              취소
            </Button>
            <Button
              variant="danger"
              disabled={busyId === declining.id}
              onClick={() => respond(declining, "REJECT")}
            >
              초대 거절
            </Button>
          </div>
        </Modal>
      )}
    </>
  );
}
