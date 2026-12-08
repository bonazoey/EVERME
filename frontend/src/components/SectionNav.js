"use client";

import { useEffect, useState } from "react";

// 긴 화면의 섹션으로 바로 이동하는 가로 목록. 지금 보고 있는 섹션을 청록 밑줄로 표시한다.
export default function SectionNav({ items, label = "이 화면의 섹션" }) {
  const [current, setCurrent] = useState(items[0]?.id);

  useEffect(() => {
    const targets = items
      .map((item) => document.getElementById(item.id))
      .filter(Boolean);
    if (!targets.length || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver(
      (entries) => {
        const visible = entries
          .filter((entry) => entry.isIntersecting)
          .sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top);
        if (visible[0]) setCurrent(visible[0].target.id);
      },
      { rootMargin: "-80px 0px -55% 0px" },
    );
    targets.forEach((target) => observer.observe(target));
    return () => observer.disconnect();
  }, [items]);

  return (
    <nav
      aria-label={label}
      className="sticky top-0 z-10 -mx-1 mt-6 mb-2 flex gap-1 overflow-x-auto border-b border-line bg-page px-1 [scrollbar-width:none]"
    >
      {items.map((item) => (
        <a
          key={item.id}
          href={`#${item.id}`}
          aria-current={current === item.id ? "location" : undefined}
          onClick={() => setCurrent(item.id)}
          className="-mb-px shrink-0 border-b-2 border-transparent px-3 py-3 text-[14px] font-medium text-muted hover:text-ink aria-[current]:border-green aria-[current]:text-ink"
        >
          {item.label}
        </a>
      ))}
    </nav>
  );
}
