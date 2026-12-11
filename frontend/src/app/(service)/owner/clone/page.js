import Notice from "@/components/Notice";
import CloneDashboard from "./CloneDashboard";

export default function ClonePage() {
  return (
    <main className="p-[34px_40px_48px] max-w-400 mx-auto [@media(max-width:_1100px)]:p-[28px_24px] [@media(max-width:_760px)]:p-[24px_20px]">
      <header className="flex items-center justify-between gap-6 mb-8 [@media(max-width:_760px)]:flex-col [@media(max-width:_760px)]:items-start">
        <div>
          <h1 className="mb-3 [@media(max-width:_760px)]:text-[24px]">
            자기 분석 현황
          </h1>
          <p className="text-muted m-0">
            대화 내용을 분석해, 나와 닮은 클론을 만들어갑니다.
          </p>
        </div>
      </header>

      <CloneDashboard />

      <Notice>
        대화로 쌓인 정보가 클론의 이해도를 높여요. 새로운 대화가 쌓이면 나를
        이해하는 정보도 함께 갱신됩니다.
      </Notice>
    </main>
  );
}
