import MemberManagement from "./MemberManagement";
import AccessHistory from "./AccessHistory";

// 정보이용자 관리 화면: 초대·그룹·등급 관리 아래에 내 클론 접근 이력을 함께 보여 준다.
export default function MembersPage() {
  return (
    <main className="p-[34px_40px_48px] max-w-400 m-[0_auto] [&_>_p.ui-muted]:mb-8 [@media(max-width:_1100px)]:p-[28px_24px] [@media(max-width:_760px)]:p-[24px_20px] [@media(max-width:_760px)]:[&_h1]:text-[23px]">
      <MemberManagement />
      <AccessHistory />
    </main>
  );
}
