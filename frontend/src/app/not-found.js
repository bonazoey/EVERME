"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import Button from "@/components/Button";
import EvermeMascot from "@/components/EvermeMascot";

// 없는 주소로 들어왔을 때의 화면. 답변을 준비할 때처럼 생각 말풍선을 띄운 마스코트로
// "기록에서 찾지 못했다"는 서비스 말투를 이어 가고, 처음 화면·이전 화면으로 돌아갈 길을 준다.
export default function NotFound() {
  const router = useRouter();
  // 같은 사이트에서 넘어온 경우에만 뒤로 간다. 주소를 직접 입력해 들어왔으면 처음 화면으로 보낸다.
  function goBack() {
    const fromHere = document.referrer && new URL(document.referrer).origin === window.location.origin;
    if (fromHere && window.history.length > 1) router.back();
    else router.push("/");
  }
  return (
    <main className="flex min-h-dvh flex-col bg-page p-[44px_56px] [@media(max-width:_760px)]:p-7">
      <Link href="/" className="self-start text-[28px] [font-weight:750] leading-[1.2] tracking-[-0.5px] text-green">
        EVERME
      </Link>
      <section aria-labelledby="not-found-title" className="m-auto flex max-w-130 flex-col items-center py-12 text-center">
        {/* 생각 말풍선이 오른쪽에 있어 그림 전체를 가운데 두면 얼굴이 왼쪽으로 치우친다. 얼굴이 글 가운데 오도록 오른쪽으로 옮긴다. */}
        <div aria-hidden="true" className="w-48 translate-x-[14%] [@media(max-width:_760px)]:w-36">
          <EvermeMascot thinking />
        </div>
        <h1 id="not-found-title" className="m-0 mt-8 text-[34px] leading-[1.35] text-ink [@media(max-width:_760px)]:text-[26px]">
          이 화면은 기록에 없어요
        </h1>
        <p className="m-0 mt-4 text-[17px] leading-[1.8] text-muted break-keep [@media(max-width:_760px)]:text-[15px]">
          주소가 바뀌었거나 없는 화면이에요.
          <br />
          주소를 다시 확인하거나 처음 화면에서 이어가 주세요.
        </p>
        <div className="mt-9 flex flex-wrap justify-center gap-3">
          <Button href="/">처음 화면으로</Button>
          <Button variant="secondary" onClick={goBack}>이전 화면</Button>
        </div>
      </section>
    </main>
  );
}
