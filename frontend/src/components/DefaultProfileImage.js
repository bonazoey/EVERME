export default function DefaultProfileImage({ name, small = false }) {
    return (
        <span
            aria-hidden="true"
            className={`flex shrink-0 items-center justify-center rounded-full bg-green-light text-[15px] font-normal leading-[1.6] text-green ${small ? "size-10" : "size-16"}`}
        >
            {name?.[0] ?? "?"}
        </span>
    );
}
