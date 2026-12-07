import ChatContent from "@/components/chat/ChatContent";

// 대화 상대 클론은 ?owner=소유자 이메일(새 대화) 또는 대화 ID(기존 대화)로 정해진다.
// 클론 이름·접근 등급은 ChatContent가 이용 권한(/api/viewer/clones)에서 가져온다.
export default async function Page({ searchParams }) {
  const params = await searchParams;
  const conversationId =
    typeof params.conversation === "string" ? params.conversation : undefined;
  const ownerEmail =
    typeof params.owner === "string" ? params.owner : undefined;
  const hasTitle =
    typeof params.title === "string" && params.title.trim().length > 0;
  return (
    <ChatContent
      key={conversationId ?? ownerEmail ?? (hasTitle ? params.title : "new")}
      conversationId={conversationId}
      initialEmpty={!hasTitle}
      viewer={true}
      ownerEmail={ownerEmail}
    />
  );
}
