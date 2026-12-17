"use client";

import { useEffect, useRef, useState } from "react";
import Card from "@/components/Card";
import Button from "@/components/Button";
import Notice from "@/components/Notice";
import Modal from "@/components/Modal";
import Pagination, { usePagedItems } from "@/components/Pagination";
import {
  cloneChatPath,
  cloneErrorMessage,
  getAvailableClones,
  deleteAvailableClone,
} from "@/app/apis/cloneApi";

const PAGE_SIZE = 10;

// 서버의 UTC ISO 시각을 11월 23일 형식으로 표시한다.
function formatDate(value) {
  if (!value) return "";
  const date = new Date(value);
  return `${date.getMonth() + 1}월 ${date.getDate()}일`;
}

export default function ClonesPage() {
  const [clones, setClones] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const listRef = useRef(null);
    const [deleteTarget, setDeleteTarget] = useState(null);
    const [deleting, setDeleting] = useState(false);
    const [deleteError, setDeleteError] = useState("");
    const [message, setMessage] = useState("");
    const deletePending = useRef(false);

    function closeDelete() {
        if (!deletePending.current) setDeleteTarget(null);
    }

    async function handleDelete() {
        if (!deleteTarget || deletePending.current) return;
        deletePending.current = true;
        setDeleting(true);
        setDeleteError("");
        try {
            await deleteAvailableClone(deleteTarget.ownerEmail);
            setClones((items) => items.filter((item) => item.ownerEmail !== deleteTarget.ownerEmail));
            setMessage(`${deleteTarget.ownerName}님의 클론을 삭제했어요.`);
            setDeleteTarget(null);
        } catch (error) {
            setDeleteError(error.response?.status === 500
                ? "클론을 삭제하지 못했어요. 잠시 후 다시 시도해 주세요."
                : cloneErrorMessage(error));
        } finally {
            deletePending.current = false;
            setDeleting(false);
        }
    }
  const paged = usePagedItems(clones, PAGE_SIZE);

  useEffect(() => {
    let cancelled = false;
    getAvailableClones()
      .then(({ data }) => {
        if (!cancelled) setClones(data.items);
      })
      .catch((error) => {
        if (!cancelled) setLoadError(cloneErrorMessage(error));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  return (
    <main className="p-[34px_40px_48px] max-w-400 m-[0_auto] [&_>_p.ui-muted]:mb-8 [@media(max-width:_1100px)]:p-[28px_24px] [@media(max-width:_760px)]:p-[24px_20px] [@media(max-width:_760px)]:[&_h1]:text-[23px]">
      <h1>이용 가능 클론</h1>
      {message && <p role="status" className="text-green">{message}</p>}
      {loading || loadError ? (
        <Card>
          <p
            role={loadError ? "alert" : "status"}
            className="m-0 text-center text-muted"
          >
            {loadError || "클론 목록을 불러오는 중이에요..."}
          </p>
        </Card>
      ) : clones.length === 0 ? (
        <Card>
          <p className="mt-0 text-center text-muted">
            아직 이용할 수 있는 AI 클론이 없어요. 받은 초대를 수락하면 여기에
            표시돼요.
          </p>
          <div className="flex justify-center">
            <Button href="/viewer/invitations" variant="secondary">
              받은 초대 보기
            </Button>
          </div>
        </Card>
      ) : (
        <section aria-label="이용 가능한 AI 클론 목록" ref={listRef} className="mt-8 scroll-mt-6">
          <div className="[&_>_.ui-card]:m-0 [&_>_.ui-card]:py-5">
            {paged.items.map((clone) => (
              <Card
                key={clone.ownerEmail}
                className="flex flex-wrap items-center gap-x-5 gap-y-4"
              >
                <span className="inline-flex size-14 shrink-0 items-center justify-center rounded-full bg-green-light text-[20px] font-semibold text-green">
                  {clone.ownerName?.[0] ?? "?"}
                </span>
                <div className="min-w-0 flex-1 basis-[200px]">
                  <h2 className="m-0! text-[18px] leading-snug">
                    {clone.ownerName}님의 AI 클론
                  </h2>
                  <p className="m-[2px_0_12px] truncate text-[13px] text-muted" title={clone.ownerEmail}>
                    {clone.ownerEmail}
                  </p>
                  <p className="m-0 text-[13px] text-muted">
                    초대 수락 완료 · 이용 시작 {formatDate(clone.grantedAt)}
                  </p>
                </div>
                <Button href={cloneChatPath(clone.ownerEmail)}>
                  AI 대변인과 대화
                </Button>
                <Button variant="secondary" aria-label={`${clone.ownerName}님의 클론 삭제`}
                    onClick={() => {
                        setDeleteError("");
                        setDeleteTarget(clone);
                    }}>
                    삭제
                </Button>
              </Card>
            ))}
          </div>
          <Pagination
            paged={paged}
            pageSize={PAGE_SIZE}
            label="클론 목록 페이지"
            onPageChange={() => listRef.current?.scrollIntoView({ block: "start" })}
          />
        </section>
      )}
      {deleteTarget && (
          <Modal title="클론을 삭제할까요?" onClose={closeDelete}>
              <p className="break-words text-ink">{deleteTarget.ownerName}님의 AI 클론을 이용 가능 목록에서 삭제해요.</p>
              <p className="text-muted">삭제하면 이 클론과의 대화 및 기존 대화 조회 권한이 해제돼요. 다시 이용하려면 소유자의 초대를 새로 받아 수락해야 해요.</p>
              {deleteError && <p role="alert" className="text-[#b83232]">{deleteError}</p>}
              <div className="mt-6 flex justify-end gap-2" aria-busy={deleting}>
                  <Button variant="secondary" onClick={closeDelete} disabled={deleting}>취소</Button>
                  <Button variant="danger" onClick={handleDelete} disabled={deleting}>
                      {deleting ? "삭제 중..." : "클론 삭제"}
                  </Button>
              </div>
          </Modal>
      )}
      <Notice title="초대를 수락한 클론이 표시돼요">
        새로운 클론을 이용하려면 받은 초대에서 초대를 수락하세요.
      </Notice>
    </main>
  );
}
