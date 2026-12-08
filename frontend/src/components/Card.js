export default function Card({ children, className = "", ...props }) {
  return (
    <section
      {...props}
      className={`ui-card border-t border-line pt-5 m-[28px_0] [&_:where(h2)]:mb-4 [@media(max-width:_760px)]:pt-4 ${className}`}
    >
      {children}
    </section>
  );
}
