"use client";

import { useState } from "react";

// 화면에 이미 받은 목록을 페이지 단위로 자른다. 목록이 줄어 현재 페이지가 사라지면 마지막 페이지를 보여 준다.
export function usePagedItems(items, pageSize) {
  const [page, setPage] = useState(0);
  const pageCount = Math.max(1, Math.ceil(items.length / pageSize));
  const current = Math.min(page, pageCount - 1);
  const start = current * pageSize;
  return {
    page: current,
    pageCount,
    setPage,
    start,
    total: items.length,
    items: items.slice(start, start + pageSize),
  };
}

// 7쪽 이하는 모두, 그보다 많으면 처음·끝·현재 주변만 보이고 나머지는 생략 표시한다.
function visiblePages(page, pageCount) {
  if (pageCount <= 7) return Array.from({ length: pageCount }, (_, index) => index);
  const pages = new Set([0, pageCount - 1, page - 1, page, page + 1]);
  const sorted = [...pages].filter((index) => index >= 0 && index < pageCount).sort((a, b) => a - b);
  return sorted.flatMap((index, position) =>
    position > 0 && index - sorted[position - 1] > 1 ? ["gap-" + index, index] : [index],
  );
}

export default function Pagination({ paged, pageSize, label, onPageChange }) {
  const { page, pageCount, start, total, setPage } = paged;
  if (pageCount <= 1) return null;
  const move = (next) => {
    setPage(next);
    onPageChange?.(next);
  };
  const buttonClass =
    "inline-flex h-10 min-w-10 cursor-pointer items-center justify-center rounded-md px-3 text-[14px] font-medium text-ink hover:bg-green-light disabled:cursor-not-allowed disabled:text-muted disabled:opacity-60 disabled:hover:bg-transparent";
  return (
    <nav
      aria-label={label}
      className="mt-4 flex flex-wrap items-center justify-between gap-x-6 gap-y-2 border-t border-line pt-4"
    >
      <p className="m-0 text-[13px] text-muted tabular-nums">
        {total}개 중 {start + 1}–{Math.min(start + pageSize, total)}
      </p>
      <div className="flex items-center gap-1">
        <button type="button" className={buttonClass} disabled={page === 0} onClick={() => move(page - 1)}>
          이전
        </button>
        {visiblePages(page, pageCount).map((index) =>
          typeof index === "string" ? (
            <span key={index} aria-hidden="true" className="px-1 text-muted">
              …
            </span>
          ) : (
            <button
              key={index}
              type="button"
              aria-label={`${index + 1}쪽`}
              aria-current={index === page ? "page" : undefined}
              onClick={() => move(index)}
              className={`${buttonClass} tabular-nums aria-[current=page]:bg-green aria-[current=page]:text-white`}
            >
              {index + 1}
            </button>
          ),
        )}
        <button
          type="button"
          className={buttonClass}
          disabled={page === pageCount - 1}
          onClick={() => move(page + 1)}
        >
          다음
        </button>
      </div>
    </nav>
  );
}
