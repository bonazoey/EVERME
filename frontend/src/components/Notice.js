import Icon from "@/components/Icon";

export default function Notice({ title, children }) {
  return (
    <aside className="flex gap-3 border-t border-line pt-4 m-[28px_0] [&_>_span]:mt-0.5 [&_>_span]:text-green [&_strong]:font-semibold [&_p]:text-[14px] [&_p]:text-muted [&_p]:m-[2px_0_0] [&_strong+p]:mt-1">
      <span className="shrink-0"><Icon name="info" size={18} /></span>
      <div>
        {title && <strong>{title}</strong>}
        {children && <p>{children}</p>}
      </div>
    </aside>
  );
}
