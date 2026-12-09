import Link from "next/link";
import EvermeMascot from "../../components/EvermeMascot";

export default function AuthLayout({ children }) {
  return (
    <main className="grid bg-white [grid-template-columns:58%_42%] min-h-screen has-[.signup-page]:[grid-template-columns:48%_52%] has-[.signup-page]:[&>section:first-child]:min-h-screen has-[.signup-page]:[&>section:first-child]:p-[28px_40px] has-[.signup-page]:[&>section:last-child]:max-w-170 has-[.signup-page]:[&>section:last-child]:p-[24px_36px] [@media(max-width:_760px)]:[grid-template-columns:1fr] [@media(max-width:_760px)]:has-[.signup-page]:[grid-template-columns:1fr] [@media(max-width:_760px)]:has-[.signup-page]:[&>section:first-child]:min-h-0 [@media(max-width:_760px)]:has-[.signup-page]:[&>section:first-child]:p-7 [@media(max-width:_760px)]:has-[.signup-page]:[&>section:last-child]:p-[28px_24px]">
      <section className="relative isolate flex min-h-215 flex-col overflow-hidden bg-surface p-[44px_56px] [&_>_.ui-brand]:self-start [&_.ui-auth-layout-eyebrow]:rounded-[20px] [&_.ui-auth-layout-eyebrow]:bg-[#e3f1e8] [&_.ui-auth-layout-eyebrow]:p-[8px_16px] [&_.ui-auth-layout-eyebrow]:text-[13px] [&_.ui-auth-layout-eyebrow]:text-green [&_h1]:m-[0_0_26px] [&_h1]:text-[40px] [&_h1]:leading-[1.35] [&_p]:text-[18px] [&_p]:leading-[1.9] [&_p]:text-muted [&_footer]:mt-auto [&_footer]:text-[14px] [&_footer]:text-green [@media(max-width:_1100px)]:p-[40px_32px] [@media(max-width:_1100px)]:[&_h1]:text-[34px] [@media(max-width:_1100px)]:[&_p]:text-[16px] [@media(max-width:_760px)]:min-h-auto [@media(max-width:_760px)]:p-7 [@media(max-width:_760px)]:[&_>_div]:m-[36px_0_0] [@media(max-width:_760px)]:[&_h1]:m-[24px_0_16px] [@media(max-width:_760px)]:[&_h1]:text-[30px] [@media(max-width:_760px)]:[&_p]:text-[14px] [@media(max-width:_760px)]:[&_footer]:hidden">
        <div aria-hidden="true" className="pointer-events-none absolute -bottom-60 -left-48 z-0 w-[68%] min-w-120 max-w-170 rotate-[30deg] opacity-40 [@media(max-width:_760px)]:hidden">
          <EvermeMascot fullBody />
        </div>
        <Link
          href="/"
          className="ui-brand relative z-20 text-[32px] [font-weight:750] tracking-[-0.5px] text-green leading-[1.2]"
        >
          EVERME
        </Link>
        <div className="relative z-20 mt-14">
          <h1>
            AI 와 나눈 이야기로,
            <br />
            나를 닮은 클론을 만드세요.
          </h1>
          <p>
            편하게 이야기하다 보면 나를 닮은 AI가 만들어져요.
            <br />
            다른 사람은 나의 AI와 대화하며 나를 알아갈 수 있어요.
          </p>
        </div>
        <div aria-label="이런 이야기를 나눌 수 있어요" className="absolute inset-x-8 bottom-44 isolate h-92 [@media(min-width:_1101px)]:right-14 [@media(min-width:_1101px)]:left-14 [@media(max-width:_760px)]:hidden">
          {[
            {
              name: "김영희",
              initial: "영",
              topic: "일상의 기억",
              quote: "주말엔 애들이랑 밥 먹으면서 한 주 동안 있었던 얘기를 해.",
              position: "right-0 top-3 z-10 -translate-x-[55%]",
            },
            {
              name: "이준호",
              initial: "준",
              topic: "좋아하는 것",
              quote: "여행 가면 유명한 곳보다 동네 골목부터 걸어보는 편이야.",
              position: "right-0 top-31 z-20",
              tailRight: true,
            },
            {
              name: "박서연",
              initial: "서",
              topic: "나의 생각",
              quote: "뭘 잘하는지도 중요하지만, 오래 즐길 수 있는 일을 하고 싶어.",
              position: "right-0 top-59 z-30 -translate-x-[55%]",
            },
          ].map((story) => (
            <figure key={story.name} className={`absolute m-0 w-max rounded-[24px] border border-line bg-white p-5 shadow-[0_8px_28px_-12px_rgba(76,112,89,0.2)] after:absolute after:-bottom-[7px] after:h-3 after:w-3 after:rotate-45 after:border-r after:border-b after:border-line after:bg-white ${story.position} ${story.tailRight ? "after:right-8" : "after:left-8"}`}>
              <figcaption className="flex items-center gap-3">
                <span aria-hidden="true" className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-green-light font-semibold text-green">
                  {story.initial}
                </span>
                <div>
                  <strong className="text-[14px] font-semibold">{story.name}님</strong>
                  <small className="block text-[12px] text-muted">{story.topic}</small>
                </div>
              </figcaption>
              <blockquote className="m-0 mt-3 whitespace-nowrap text-[16px] leading-relaxed text-ink [@media(max-width:_1100px)]:text-[12px]">
                “{story.quote}”
              </blockquote>
            </figure>
          ))}
        </div>
        <footer className="relative z-20 flex flex-nowrap items-center justify-end gap-4 self-end whitespace-nowrap">
          <div className="flex items-center gap-3 text-[13px]">
            <button type="button" disabled title="준비 중입니다" className="cursor-default">이용약관</button>
            <span aria-hidden="true" className="text-muted">·</span>
            <button type="button" disabled title="준비 중입니다" className="cursor-default font-semibold">개인정보처리방침</button>
            <span aria-hidden="true" className="text-muted">·</span>
            <button type="button" disabled title="준비 중입니다" className="cursor-default">문의하기</button>
          </div>
          <small className="text-[12px] text-muted">© 2026 EVERME</small>
        </footer>
      </section>
      <section className="w-full max-w-132 p-[120px_36px_60px] m-auto [&_>_h2]:text-[28px] [&_>_h2]:mb-4 [@media(min-width:_1600px)]:max-w-140 [@media(max-width:_1100px)]:p-[70px_28px] [@media(max-width:_760px)]:p-[36px_24px_50px] [@media(max-width:_760px)]:max-w-130 [@media(max-width:_760px)]:[&_>_h2]:text-[24px]">
        {children}
      </section>
    </main>
  );
}
