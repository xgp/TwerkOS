import { Button } from "./Button";
import { useToast } from "./Toast";

/** Read-only JSON with line numbers and a copy button. */
export function JsonViewer({ value }: { value: unknown }) {
  const toast = useToast();
  const text = JSON.stringify(value, null, 2);
  const lines = text.split("\n");
  return (
    <div className="relative rounded-md border border-line bg-subtle">
      <Button
        size="sm"
        variant="ghost"
        className="absolute right-1 top-1"
        onClick={() => navigator.clipboard.writeText(text).then(() => toast.show("JSON copied"))}
      >
        Copy
      </Button>
      <pre className="overflow-auto p-3 font-mono text-xs leading-5" data-testid="json-viewer">
        {lines.map((l, i) => (
          <div key={i} className="flex">
            <span aria-hidden className="w-8 shrink-0 select-none pr-3 text-right text-muted">
              {i + 1}
            </span>
            <span className="whitespace-pre">{l}</span>
          </div>
        ))}
      </pre>
    </div>
  );
}
