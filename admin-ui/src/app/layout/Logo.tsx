/** TwerkOS's own mark: two offset squares. Not a WorkOS asset. */
export function Logo() {
  return (
    <span className="inline-flex items-center gap-2.5 text-lg font-semibold tracking-tight">
      <svg width="22" height="22" viewBox="0 0 20 20" aria-hidden>
        <rect x="1" y="1" width="12" height="12" rx="3" className="fill-ink" />
        <rect x="7" y="7" width="12" height="12" rx="3" className="fill-muted" opacity="0.7" />
      </svg>
      TwerkOS
    </span>
  );
}
