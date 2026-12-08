"use client";

import { useEffect, useRef, useState } from "react";
import Card from "@/components/Card";
import Badge from "@/components/Badge";
import Button from "@/components/Button";
import Notice from "@/components/Notice";
import Pagination, { usePagedItems } from "@/components/Pagination";
import {
  cloneChatPath,
  cloneErrorMessage,
  getAvailableClones,
} from "@/app/apis/cloneApi";
import { accessLevelDescriptions } from "@/app/apis/invitationApi";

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
      <h1>나에게 허용된 AI 클론</h1>
      <p className="ui-muted text-muted">
        초대를 수락한 클론만 표시됩니다. 실제 사용자와의 대화가 아닙니다.
      </p>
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
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5 text-[13px] text-muted">
                  <Badge>
                    {clone.accessLabel} ·{" "}
                    {accessLevelDescriptions[clone.maxAccessLevel - 1]}
                  </Badge>
                  <span>초대 수락 완료 · 이용 시작 {formatDate(clone.grantedAt)}</span>
                </div>
              </div>
              <Button href={cloneChatPath(clone.ownerEmail)}>
                AI 대변인과 대화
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
      <Notice title="권한 범위 안에서 안전하게 연결돼요">
        기록된 사실과 AI 추론을 구분해 확인하고, 응답에 연결된 근거를
        살펴보세요.
      </Notice>
    </main>
  );
}
