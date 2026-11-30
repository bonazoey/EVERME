import ChatContent from "../../../owner/chat/ChatContent";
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
      key={conversationId ?? (hasTitle ? params.title : "new")}
      conversationId={conversationId}
      initialEmpty={!hasTitle}
      viewer={true}
      ownerEmail={ownerEmail}
      owner="박정호"
      level="L1 일반"
    />
  );
}
